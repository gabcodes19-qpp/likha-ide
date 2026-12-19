package dev.likha.core.workspace

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class SnapshotInfo(
    val bucket: String,
    val scope: String,
    val name: String,
    val reason: String,
    val timestamp: Long,
    val sizeBytes: Long,
    val file: File,
)

/**
 * Project-scoped rollback snapshots. Snapshots live in app-private storage, independent of the
 * workspace root, and are taken before destructive edits (editor saves, MCP writes, restore).
 */
class SnapshotManager(
    rootDir: File,
    private val store: WorkspaceStore,
) {
    constructor(context: Context, store: WorkspaceStore) : this(File(context.applicationContext.filesDir, "snapshots"), store)

    private val root: File = rootDir.also { if (!it.exists()) it.mkdirs() }
    private val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US)

    companion object {
        const val MAX_SNAPSHOTS = 8
        const val MAX_FILES = 2500
        const val MAX_BYTES = 80L * 1024L * 1024L
    }

    private fun bucketFor(scope: String): String {
        val normalized = scope.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.').ifEmpty { "_workspace" }
        return normalized.take(64)
    }

    private fun bucketDir(scope: String): File {
        val dir = File(root, bucketFor(scope))
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /** Snapshot of the first path segment (project folder or top-level file) before editing it. */
    fun snapshotForPath(store: WorkspaceStore, path: String, reason: String): SnapshotInfo? {
        val normalized = try {
            WorkspacePaths.normalize(path)
        } catch (e: Exception) {
            return null
        }
        if (normalized.isEmpty()) return null
        val scope = normalized.substringBefore('/')
        return snapshot(scope, reason)
    }

    @Synchronized
    fun snapshot(scope: String, reason: String): SnapshotInfo? {
        val normalizedScope = try {
            WorkspacePaths.normalize(scope)
        } catch (e: Exception) {
            return null
        }
        if (normalizedScope.isEmpty()) return null
        if (!store.exists(normalizedScope)) return null
        val entries = store.listRecursive(normalizedScope).filter { !it.isDirectory }
        if (entries.isEmpty()) return null
        val safeReason = reason.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "snapshot" }.take(24)
        val now = System.currentTimeMillis()
        val dir = bucketDir(normalizedScope)
        var file = File(dir, "${stamp.format(Date(now))}-$safeReason.zip")
        var suffix = 1
        while (file.exists()) {
            file = File(dir, "${stamp.format(Date(now))}-$safeReason-${suffix++}.zip")
        }
        var files = 0
        var bytes = 0L
        try {
            ZipOutputStream(FileOutputStream(file)).use { zos ->
                for (entry in entries) {
                    if (files >= MAX_FILES) break
                    val data = store.readBytes(entry.path)
                    bytes += data.size
                    if (bytes > MAX_BYTES) break
                    zos.putNextEntry(ZipEntry(entry.path))
                    zos.write(data)
                    zos.closeEntry()
                    files++
                }
            }
            if (files == 0) {
                file.delete()
                return null
            }
        } catch (e: Exception) {
            file.delete()
            throw WorkspaceException("Snapshot failed: ${e.message}", e)
        }
        prune(dir)
        return SnapshotInfo(
            bucket = bucketFor(normalizedScope),
            scope = normalizedScope,
            name = file.name,
            reason = safeReason,
            timestamp = now,
            sizeBytes = file.length(),
            file = file,
        )
    }

    private fun prune(dir: File) {
        val snapshots = dir.listFiles { f -> f.isFile && f.name.endsWith(".zip") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        snapshots.drop(MAX_SNAPSHOTS).forEach { runCatching { it.delete() } }
    }

    fun list(scope: String): List<SnapshotInfo> {
        val normalizedScope = try {
            WorkspacePaths.normalize(scope)
        } catch (e: Exception) {
            return emptyList()
        }
        val dir = bucketDir(normalizedScope)
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".zip") }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .map { infoFor(it, normalizedScope) }
    }

    private fun infoFor(file: File, scope: String): SnapshotInfo {
        val parts = file.name.removeSuffix(".zip").split('-')
        val reason = if (parts.size > 3) parts.drop(3).joinToString("-") else "snapshot"
        return SnapshotInfo(
            bucket = bucketFor(scope),
            scope = scope,
            name = file.name,
            reason = reason,
            timestamp = file.lastModified(),
            sizeBytes = file.length(),
            file = file,
        )
    }

    private fun resolveSnapshot(scope: String, snapshotName: String): File {
        val dir = bucketDir(scope).canonicalFile
        if (snapshotName.contains('/') || snapshotName.contains('\\') || snapshotName.contains("..")) {
            throw WorkspaceException("Invalid snapshot name")
        }
        val candidate = File(dir, snapshotName).canonicalFile
        if (candidate.parentFile != dir || !candidate.isFile) {
            throw WorkspaceException("Snapshot not found: $snapshotName")
        }
        return candidate
    }

    /**
     * Rolls the scope back to a snapshot. A safety snapshot of the current state is taken first,
     * so a restore can itself be undone while still inside the retention window.
     */
    @Synchronized
    fun restore(scope: String, snapshotName: String): SnapshotInfo {
        val normalizedScope = WorkspacePaths.normalize(scope)
        if (normalizedScope.isEmpty()) throw WorkspaceException("Refusing to restore the workspace root")
        val snapshot = resolveSnapshot(normalizedScope, snapshotName)
        val safety = snapshot(normalizedScope, "pre-restore")
        val files = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(FileInputStream(snapshot)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val entryPath = WorkspacePaths.normalize(entry.name)
                    if (entryPath.isEmpty() || !WorkspacePaths.isUnder(entryPath, normalizedScope)) {
                        throw WorkspaceException("Snapshot entry escapes its scope: ${entry.name}")
                    }
                    val data = zis.readBytes()
                    total += data.size
                    if (files.size >= MAX_FILES || total > MAX_BYTES) throw WorkspaceException("Snapshot is too large to restore")
                    files[entryPath] = data
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        if (store.exists(normalizedScope)) store.delete(normalizedScope, recursive = true)
        store.mkdirs(normalizedScope)
        for ((path, data) in files) {
            val parent = WorkspacePaths.parent(path)
            if (parent.isNotEmpty()) store.mkdirs(parent)
            store.writeBytes(path, data)
        }
        return safety ?: infoFor(snapshot, normalizedScope)
    }

    fun deleteSnapshot(scope: String, snapshotName: String): Boolean {
        return try {
            resolveSnapshot(scope, snapshotName).delete()
        } catch (e: Exception) {
            false
        }
    }
}

/** Utility to export the raw bytes of a workspace file for sharing. */
fun WorkspaceStore.readAllBytesOrNull(path: String): ByteArray? = runCatching { readBytes(path) }.getOrNull()

/** In-memory zip helper kept separate from store access for easier testing and reuse. */
object ZipBytes {
    fun zipFiles(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((path, data) in files) {
                val safe = WorkspacePaths.normalize(path)
                if (safe.isEmpty()) continue
                zos.putNextEntry(ZipEntry(safe))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }
}

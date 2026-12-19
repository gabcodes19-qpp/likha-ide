package dev.likha.core.workspace

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Zip import/export for projects and `.alp` (Likha project archive, a zip with `project.json`).
 * Imports reject zip-slip paths, oversized archives and unsafe file counts.
 */
object WorkspaceZip {

    data class ImportResult(val projectId: String, val files: Int, val project: Project)

    const val MAX_ARCHIVE_BYTES = 64L * 1024L * 1024L
    const val MAX_UNCOMPRESSED_BYTES = 96L * 1024L * 1024L
    const val MAX_ENTRIES = 3000

    fun exportProject(store: WorkspaceStore, projectId: String): ByteArray {
        val scope = WorkspacePaths.normalize(projectId)
        if (scope.isEmpty() || scope.contains('/')) throw WorkspaceException("Invalid project id: $projectId")
        val files = store.listRecursive(scope).filter { !it.isDirectory }
        if (files.isEmpty()) throw WorkspaceException("Project is empty: $projectId")
        if (files.size > MAX_ENTRIES) throw WorkspaceException("Project has too many files to export")
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for (entry in files) {
                if (entry.size > MAX_UNCOMPRESSED_BYTES) continue
                val data = store.readBytes(entry.path)
                zos.putNextEntry(ZipEntry(entry.path))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    fun exportWorkspace(store: WorkspaceStore): ByteArray {
        val entries = store.listRecursive("").filter { !it.isDirectory && !it.path.startsWith("build/") && it.path != "build" }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for (entry in entries) {
                val data = store.readBytes(entry.path)
                zos.putNextEntry(ZipEntry(entry.path))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    fun importZip(store: WorkspaceStore, archiveBytes: ByteArray, preferredName: String): ImportResult {
        if (archiveBytes.size > MAX_ARCHIVE_BYTES) throw WorkspaceException("Archive is larger than 64 MB")
        val files = LinkedHashMap<String, ByteArray>()
        var total = 0L
        var seen = 0
        ZipInputStream(ByteArrayInputStream(archiveBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    seen++
                    if (seen > MAX_ENTRIES) throw WorkspaceException("Archive has too many entries")
                    val raw = entry.name.replace('\\', '/').trim()
                    val skip = raw.startsWith("__MACOSX/") ||
                        raw == ".DS_Store" || raw.endsWith("/.DS_Store") ||
                        raw == "Thumbs.db" || raw.endsWith("/Thumbs.db")
                    if (!skip) {
                        // Reject traversal, absolute or malformed entry names as a workspace error.
                        val norm = try {
                            WorkspacePaths.normalize(raw)
                        } catch (e: WorkspacePaths.InvalidPathException) {
                            throw WorkspaceException("Unsafe archive entry: ${e.message}", e)
                        }
                        if (norm.isNotEmpty()) {
                            val data = readLimited(zis)
                            total += data.size
                            if (total > MAX_UNCOMPRESSED_BYTES) throw WorkspaceException("Archive expands beyond 96 MB")
                            files[norm] = data
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        if (files.isEmpty()) throw WorkspaceException("The archive is empty")

        // Strip a single wrapping folder when it contains project.json at its root.
        val tops = files.keys.map { it.substringBefore('/') }.toSet()
        var wrapper: String? = null
        if (tops.size == 1) {
            val top = tops.first()
            if (files.containsKey("$top/${ProjectRepository.META_FILE}")) wrapper = top
        }
        val relative = LinkedHashMap<String, ByteArray>()
        for ((path, data) in files) {
            val rel = if (wrapper != null) path.removePrefix("$wrapper/") else path
            if (rel.isNotEmpty()) relative[rel] = data
        }

        val meta = relative[ProjectRepository.META_FILE]?.let {
            runCatching { JSONObject(String(it, Charsets.UTF_8)) }.getOrNull()
        }
        val archiveBase = preferredName.substringAfterLast('/').substringBeforeLast('.').trim()
        val name = meta?.optString("name")?.takeIf { it.isNotBlank() }
            ?: wrapper?.takeIf { it.isNotBlank() }
            ?: archiveBase.ifBlank { "Imported project" }
        val repo = ProjectRepository(store)
        val id = repo.nextId(WorkspacePaths.slug(name, "imported"))
        val knownText = relative.keys.filter { WorkspacePaths.isEditableText(it) }
        val result = try {
            for ((path, data) in relative) {
                val target = "$id/$path"
                val parent = WorkspacePaths.parent(target)
                if (parent.isNotEmpty()) store.mkdirs(parent)
                store.writeBytes(target, data)
            }
            val project = repo.read(id) ?: Project(
                id = id,
                name = name.take(64),
                packageName = "dev.likha.project.${id.replace('-', '_')}",
                version = "1.0.0",
                entry = relative.keys.firstOrNull { it == "main.lua" }
                    ?: relative.keys.firstOrNull { it.endsWith(".lua") }
                    ?: knownText.firstOrNull()
                    ?: "main.lua",
                template = ProjectTemplate.BLANK.key,
                createdAt = System.currentTimeMillis(),
            )
            if (!store.exists(ProjectRepository.projectFilePath(id))) repo.save(project)
            val finalProject = repo.read(id) ?: project
            // Ensure the entry exists on disk (empty starter if the archive did not contain it).
            if (!store.exists("$id/${finalProject.entry}")) {
                repo.save(finalProject.copy(entry = "main.lua"))
                if (!store.exists("$id/main.lua")) store.writeText("$id/main.lua", "-- Imported project\nprint(\"Hello from Likha\")\n")
            }
            ImportResult(id, relative.size, repo.read(id) ?: finalProject)
        } catch (e: Exception) {
            runCatching { store.delete(id, recursive = true) }
            throw if (e is WorkspaceException) e else WorkspaceException("Import failed: ${e.message}", e)
        }
        return result
    }

    private fun readLimited(zis: ZipInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var read: Int
        var count = 0L
        while (true) {
            read = zis.read(buffer)
            if (read <= 0) break
            count += read
            if (count > MAX_UNCOMPRESSED_BYTES) throw WorkspaceException("Archive entry is too large")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}

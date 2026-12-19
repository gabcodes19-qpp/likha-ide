package dev.likha.core.workspace

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException

data class FileEntry(
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
)

class WorkspaceException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Storage boundary for all IDE features. The default implementation works on app-private files
 * (no legacy storage permissions); a second implementation maps the same API onto a SAF tree so
 * users can pick a workspace anywhere the system document picker allows.
 */
interface WorkspaceStore {
    val displayName: String
    val isLocal: Boolean
    val localRoot: File?

    fun list(path: String = ""): List<FileEntry>
    fun listRecursive(path: String = ""): List<FileEntry>
    fun exists(path: String): Boolean
    fun isDirectory(path: String): Boolean
    fun readBytes(path: String): ByteArray
    fun readText(path: String): String = String(readBytes(path), Charsets.UTF_8)
    fun writeBytes(path: String, bytes: ByteArray)
    fun writeText(path: String, text: String) = writeBytes(path, text.toByteArray(Charsets.UTF_8))
    fun delete(path: String, recursive: Boolean = true)
    fun move(from: String, to: String)
    fun mkdirs(path: String)
    fun resolveFile(path: String): File?

    fun readText(path: String, startLine: Int?, endLine: Int?): String {
        val text = readText(path)
        if (startLine == null && endLine == null) return text
        val lines = text.split('\n')
        val from = ((startLine ?: 1) - 1).coerceIn(0, lines.size)
        val to = (endLine ?: lines.size).coerceIn(from, lines.size)
        return lines.subList(from, to).joinToString("\n")
    }
}

class LocalWorkspaceStore(rootDir: File) : WorkspaceStore {

    private val root: File = rootDir.let {
        if (!it.exists()) it.mkdirs()
        it.canonicalFile
    }
    private val rootPath: String = root.path

    override val displayName: String get() = root.path
    override val isLocal: Boolean get() = true
    override val localRoot: File get() = root

    private fun resolve(path: String): File {
        val rel = WorkspacePaths.normalize(path)
        val candidate = if (rel.isEmpty()) root else File(root, rel)
        val canonical = try {
            candidate.canonicalFile
        } catch (e: IOException) {
            throw WorkspaceException("Invalid path: $path", e)
        }
        if (canonical.path != rootPath && !canonical.path.startsWith(rootPath + File.separator)) {
            throw WorkspaceException("Path escapes the workspace root: $path")
        }
        return canonical
    }

    @Synchronized
    override fun list(path: String): List<FileEntry> {
        val dir = resolve(path)
        if (!dir.exists()) throw WorkspaceException("Not found: $path")
        val base = WorkspacePaths.normalize(path)
        if (!dir.isDirectory) return listOf(entryFor(dir, base))
        val children = dir.listFiles() ?: return emptyList()
        return children.map { child ->
            val childRel = if (base.isEmpty()) child.name else "$base/${child.name}"
            entryFor(child, childRel)
        }.sortedWith(compareBy<FileEntry> { !it.isDirectory }.thenBy { it.path.lowercase() })
    }

    override fun listRecursive(path: String): List<FileEntry> {
        val out = ArrayList<FileEntry>()
        collectRecursive(WorkspacePaths.normalize(path), out)
        return out.sortedWith(compareBy<FileEntry> { it.path.lowercase() })
    }

    private fun collectRecursive(path: String, out: MutableList<FileEntry>) {
        for (entry in list(path)) {
            out.add(entry)
            if (entry.isDirectory) collectRecursive(entry.path, out)
        }
    }

    private fun entryFor(file: File, rel: String): FileEntry = FileEntry(
        path = rel,
        isDirectory = file.isDirectory,
        size = if (file.isFile) file.length() else 0L,
        lastModified = file.lastModified(),
    )

    @Synchronized
    override fun exists(path: String): Boolean = resolve(path).exists()

    @Synchronized
    override fun isDirectory(path: String): Boolean = resolve(path).isDirectory

    @Synchronized
    override fun readBytes(path: String): ByteArray {
        val rel = WorkspacePaths.normalize(path)
        if (rel.isEmpty()) throw WorkspaceException("Cannot read the workspace root as a file")
        val file = resolve(rel)
        if (!file.isFile) throw WorkspaceException("File not found: $path")
        return try {
            file.readBytes()
        } catch (e: IOException) {
            throw WorkspaceException("Could not read $path: ${e.message}", e)
        }
    }

    @Synchronized
    override fun writeBytes(path: String, bytes: ByteArray) {
        val rel = WorkspacePaths.normalize(path)
        if (rel.isEmpty()) throw WorkspaceException("Cannot write to the workspace root")
        val file = resolve(rel)
        if (file.isDirectory) throw WorkspaceException("Target is a directory: $path")
        try {
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        } catch (e: IOException) {
            throw WorkspaceException("Could not write $path: ${e.message}", e)
        }
    }

    @Synchronized
    override fun delete(path: String, recursive: Boolean) {
        val rel = WorkspacePaths.normalize(path)
        if (rel.isEmpty()) throw WorkspaceException("Refusing to delete the workspace root")
        val file = resolve(rel)
        if (!file.exists()) throw WorkspaceException("Not found: $path")
        if (file.isDirectory && !recursive && (file.list()?.isNotEmpty() == true)) {
            throw WorkspaceException("Directory is not empty: $path")
        }
        val deleted = if (file.isDirectory) file.deleteRecursively() else file.delete()
        if (!deleted) throw WorkspaceException("Could not delete $path")
    }

    @Synchronized
    override fun move(from: String, to: String) {
        val srcRel = WorkspacePaths.normalize(from)
        val dstRel = WorkspacePaths.normalize(to)
        if (srcRel.isEmpty() || dstRel.isEmpty()) throw WorkspaceException("Source and destination must be files or folders inside the workspace")
        if (dstRel == srcRel) return
        if (dstRel.startsWith("$srcRel/")) throw WorkspaceException("Cannot move a folder into itself")
        val src = resolve(srcRel)
        val dst = resolve(dstRel)
        if (!src.exists()) throw WorkspaceException("Not found: $from")
        try {
            dst.parentFile?.mkdirs()
            if (dst.exists()) {
                val ok = if (dst.isDirectory) dst.deleteRecursively() else dst.delete()
                if (!ok) throw WorkspaceException("Could not replace destination: $to")
            }
            if (!src.renameTo(dst)) {
                if (src.isDirectory) {
                    if (!src.copyRecursively(dst, overwrite = true)) throw WorkspaceException("Could not move $from")
                    if (!src.deleteRecursively()) throw WorkspaceException("Moved, but could not remove source $from")
                } else {
                    src.copyTo(dst, overwrite = true)
                    if (!src.delete()) throw WorkspaceException("Copied, but could not remove source $from")
                }
            }
        } catch (e: WorkspaceException) {
            throw e
        } catch (e: IOException) {
            throw WorkspaceException("Could not move $from to $to: ${e.message}", e)
        }
    }

    @Synchronized
    override fun mkdirs(path: String) {
        val rel = WorkspacePaths.normalize(path)
        if (rel.isEmpty()) return
        val dir = resolve(rel)
        if (dir.exists() && !dir.isDirectory) throw WorkspaceException("A file already exists at $path")
        if (!dir.exists() && !dir.mkdirs()) throw WorkspaceException("Could not create folder $path")
    }

    override fun resolveFile(path: String): File? = try {
        resolve(path)
    } catch (e: WorkspaceException) {
        null
    }
}

/**
 * SAF-backed workspace. Tree URIs are persisted by [WorkspaceManager]; all operations are scoped
 * under the selected document tree and never fall back to raw external-storage paths.
 */
class SafWorkspaceStore(
    private val context: Context,
    treeUri: Uri,
) : WorkspaceStore {

    private val tree: DocumentFile = DocumentFile.fromTreeUri(context, treeUri)
        ?: throw WorkspaceException("The selected folder is not available")
    private val resolver = context.contentResolver

    override val displayName: String
        get() = tree.name?.let { "SAF · $it" } ?: tree.uri.toString()
    override val isLocal: Boolean get() = false
    override val localRoot: File? get() = null

    private fun childOf(parent: DocumentFile, name: String): DocumentFile? =
        parent.listFiles().firstOrNull { it.name == name }

    private fun resolve(path: String, createDirs: Boolean = false): DocumentFile? {
        val rel = WorkspacePaths.normalize(path)
        if (rel.isEmpty()) return tree
        var current: DocumentFile = tree
        val parts = rel.split('/')
        for ((index, part) in parts.withIndex()) {
            val isLast = index == parts.lastIndex
            val existing = childOf(current, part)
            if (existing != null) {
                if (!isLast && !existing.isDirectory) throw WorkspaceException("Not a folder: $part")
                current = existing
            } else if (createDirs) {
                current = current.createDirectory(part)
                    ?: throw WorkspaceException("Could not create folder $part")
            } else {
                return null
            }
        }
        return current
    }

    private fun require(path: String): DocumentFile {
        val rel = WorkspacePaths.normalize(path)
        if (rel.isEmpty()) return tree
        return resolve(rel) ?: throw WorkspaceException("Not found: $path")
    }

    @Synchronized
    override fun list(path: String): List<FileEntry> {
        val base = WorkspacePaths.normalize(path)
        val doc = require(base)
        if (!doc.exists()) throw WorkspaceException("Not found: $path")
        if (!doc.isDirectory) return listOf(entryFor(doc, base))
        return doc.listFiles().map { child ->
            val childRel = if (base.isEmpty()) child.name.orEmpty() else "$base/${child.name.orEmpty()}"
            entryFor(child, childRel)
        }.sortedWith(compareBy<FileEntry> { !it.isDirectory }.thenBy { it.path.lowercase() })
    }

    override fun listRecursive(path: String): List<FileEntry> {
        val out = ArrayList<FileEntry>()
        collectRecursive(WorkspacePaths.normalize(path), out)
        return out.sortedBy { it.path.lowercase() }
    }

    private fun collectRecursive(path: String, out: MutableList<FileEntry>) {
        for (entry in list(path)) {
            out.add(entry)
            if (entry.isDirectory) collectRecursive(entry.path, out)
        }
    }

    private fun entryFor(doc: DocumentFile, path: String): FileEntry = FileEntry(
        path = path,
        isDirectory = doc.isDirectory,
        size = if (doc.isFile) doc.length() else 0L,
        lastModified = doc.lastModified(),
    )

    @Synchronized
    override fun exists(path: String): Boolean = resolve(WorkspacePaths.normalize(path))?.exists() == true

    @Synchronized
    override fun isDirectory(path: String): Boolean = resolve(WorkspacePaths.normalize(path))?.isDirectory == true

    @Synchronized
    override fun readBytes(path: String): ByteArray {
        val rel = WorkspacePaths.normalize(path)
        if (rel.isEmpty()) throw WorkspaceException("Cannot read the workspace root as a file")
        val doc = require(rel)
        if (!doc.isFile) throw WorkspaceException("File not found: $path")
        return try {
            resolver.openInputStream(doc.uri)?.use { it.readBytes() }
                ?: throw WorkspaceException("Could not open $path")
        } catch (e: IOException) {
            throw WorkspaceException("Could not read $path: ${e.message}", e)
        }
    }

    @Synchronized
    override fun writeBytes(path: String, bytes: ByteArray) {
        val rel = WorkspacePaths.normalize(path)
        if (rel.isEmpty()) throw WorkspaceException("Cannot write to the workspace root")
        val parentPath = WorkspacePaths.parent(rel)
        val name = WorkspacePaths.fileName(rel)
        val parent = resolve(parentPath, createDirs = true) ?: throw WorkspaceException("Could not open folder $parentPath")
        val existing = childOf(parent, name)
        val target = when {
            existing != null && existing.isDirectory -> throw WorkspaceException("Target is a folder: $path")
            existing != null -> existing
            else -> parent.createFile(mimeFor(name), name) ?: throw WorkspaceException("Could not create $path")
        }
        try {
            val stream = try {
                resolver.openOutputStream(target.uri, "wt")
            } catch (e: Exception) {
                resolver.openOutputStream(target.uri, "w")
            } ?: throw WorkspaceException("Could not open $path for writing")
            stream.use { it.write(bytes) }
        } catch (e: IOException) {
            throw WorkspaceException("Could not write $path: ${e.message}", e)
        }
    }

    private fun mimeFor(name: String): String {
        val ext = WorkspacePaths.extension(name)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: if (WorkspacePaths.isEditableText(name)) "text/plain" else "application/octet-stream"
    }

    @Synchronized
    override fun delete(path: String, recursive: Boolean) {
        val rel = WorkspacePaths.normalize(path)
        if (rel.isEmpty()) throw WorkspaceException("Refusing to delete the workspace root")
        val doc = require(rel)
        if (doc.isDirectory && !recursive && doc.listFiles().isNotEmpty()) {
            throw WorkspaceException("Directory is not empty: $path")
        }
        if (!doc.delete()) throw WorkspaceException("Could not delete $path")
    }

    @Synchronized
    override fun move(from: String, to: String) {
        val srcRel = WorkspacePaths.normalize(from)
        val dstRel = WorkspacePaths.normalize(to)
        if (srcRel.isEmpty() || dstRel.isEmpty()) throw WorkspaceException("Source and destination must be inside the workspace")
        if (srcRel == dstRel) return
        if (dstRel.startsWith("$srcRel/")) throw WorkspaceException("Cannot move a folder into itself")
        val src = require(srcRel)
        val dstParent = resolve(WorkspacePaths.parent(dstRel), createDirs = true)
            ?: throw WorkspaceException("Could not open destination folder")
        val dstName = WorkspacePaths.fileName(dstRel)
        childOf(dstParent, dstName)?.delete()
        if (src.isDirectory) {
            copyDirectory(src, dstParent, dstName)
        } else {
            val out = dstParent.createFile(mimeFor(dstName), dstName)
                ?: throw WorkspaceException("Could not create $to")
            resolver.openOutputStream(out.uri, "wt")?.use { output ->
                resolver.openInputStream(src.uri)?.use { input -> input.copyTo(output) }
                    ?: throw WorkspaceException("Could not read $from")
            } ?: throw WorkspaceException("Could not write $to")
        }
        if (!src.delete()) throw WorkspaceException("Copied, but could not remove $from")
    }

    private fun copyDirectory(src: DocumentFile, dstParent: DocumentFile, dstName: String) {
        val newDir = dstParent.createDirectory(dstName) ?: throw WorkspaceException("Could not create $dstName")
        for (child in src.listFiles()) {
            val name = child.name ?: continue
            if (child.isDirectory) {
                copyDirectory(child, newDir, name)
            } else {
                val out = newDir.createFile(mimeFor(name), name) ?: throw WorkspaceException("Could not create $name")
                resolver.openOutputStream(out.uri, "wt")?.use { output ->
                    resolver.openInputStream(child.uri)?.use { input -> input.copyTo(output) }
                }
            }
        }
    }

    @Synchronized
    override fun mkdirs(path: String) {
        val rel = WorkspacePaths.normalize(path)
        if (rel.isEmpty()) return
        val existing = resolve(rel)
        if (existing != null) {
            if (!existing.isDirectory) throw WorkspaceException("A file already exists at $path")
            return
        }
        resolve(rel, createDirs = true)
    }

    override fun resolveFile(path: String): File? = null
}

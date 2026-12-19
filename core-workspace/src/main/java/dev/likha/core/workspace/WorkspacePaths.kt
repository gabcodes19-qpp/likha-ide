package dev.likha.core.workspace

/** Pure path rules shared by the workspace, snapshots, MCP tools and unit tests. */
object WorkspacePaths {

    class InvalidPathException(message: String) : IllegalArgumentException(message)

    /**
     * Normalizes a workspace-relative path. Absolute paths, drive prefixes, NUL/control characters
     * and any `..` segment are rejected outright so callers can never escape the workspace root.
     */
    fun normalize(raw: String): String {
        if (raw.indexOf('\u0000') >= 0) throw InvalidPathException("Path contains a NUL byte")
        val replaced = raw.replace('\\', '/').trim()
        if (replaced.isEmpty()) return ""
        if (replaced.startsWith("/")) throw InvalidPathException("Absolute paths are not allowed: $raw")
        if (Regex("^[A-Za-z]:").containsMatchIn(replaced)) {
            throw InvalidPathException("Drive-qualified paths are not allowed: $raw")
        }
        val parts = ArrayList<String>()
        for (segment in replaced.split('/')) {
            if (segment.isEmpty() || segment == ".") continue
            if (segment == "..") throw InvalidPathException("Path traversal is not allowed: $raw")
            if (segment.any { it.code < 0x20 || it.code == 0x7f }) {
                throw InvalidPathException("Path contains control characters")
            }
            parts.add(segment)
        }
        return parts.joinToString("/")
    }

    fun join(base: String, child: String): String {
        val b = normalize(base)
        val c = normalize(child)
        return when {
            b.isEmpty() -> c
            c.isEmpty() -> b
            else -> "$b/$c"
        }
    }

    /** True when [path] is [root] itself or lives underneath it. Both paths are normalized first. */
    fun isUnder(path: String, root: String): Boolean {
        val p = normalize(path)
        val r = normalize(root)
        return r.isEmpty() || p == r || p.startsWith("$r/")
    }

    fun slug(raw: String, fallback: String = "untitled"): String {
        val cleaned = raw.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(48)
        return cleaned.ifEmpty { fallback }
    }

    fun extension(path: String): String = path.substringAfterLast('.', "").lowercase()

    fun fileName(path: String): String = path.substringAfterLast('/')

    fun parent(path: String): String {
        val normalized = normalize(path)
        val index = normalized.lastIndexOf('/')
        return if (index <= 0) "" else normalized.substring(0, index)
    }

    fun isEditableText(path: String): Boolean = extension(path) in setOf(
        "lua", "aly", "xml", "json", "txt", "md", "properties", "gradle", "kts", "java", "kt",
        "js", "html", "htm", "css", "csv", "ini", "cfg", "conf", "sh", "yml", "yaml", "project",
    )
}

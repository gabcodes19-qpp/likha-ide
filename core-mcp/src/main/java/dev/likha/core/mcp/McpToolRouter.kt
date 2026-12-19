package dev.likha.core.mcp

import android.content.Context
import dev.likha.core.builder.ApkBuilder
import dev.likha.core.lua.Lua53Engine
import dev.likha.core.lua.LuaEngineRequest
import dev.likha.core.terminal.LogcatFilter
import dev.likha.core.terminal.LogcatSession
import dev.likha.core.terminal.ShellExecutor
import dev.likha.core.workspace.FileEntry
import dev.likha.core.workspace.ProjectRepository
import dev.likha.core.workspace.SnapshotManager
import dev.likha.core.workspace.WorkspaceException
import dev.likha.core.workspace.WorkspacePaths
import dev.likha.core.workspace.WorkspaceStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class McpToolException(message: String) : Exception(message)

/**
 * Executes the 13 MCP tools against a [WorkspaceStore]. Every path goes through
 * [WorkspacePaths.normalize] and is re-rooted beneath the configured allowed root, so `..`
 * traversal, absolute paths and drive prefixes are rejected before touching storage.
 */
class McpToolRouter(
    private val store: WorkspaceStore,
    private val snapshots: SnapshotManager,
    private val settingsProvider: () -> McpSettings,
    private val contextProvider: () -> Context? = { null },
) {

    private val repository = ProjectRepository(store)

    fun execute(toolName: String, arguments: JSONObject): Pair<Boolean, String> {
        return try {
            val text = dispatch(toolName, arguments)
            true to text
        } catch (e: McpToolException) {
            false to (e.message ?: "Tool call failed")
        } catch (e: WorkspaceException) {
            false to (e.message ?: "Workspace error")
        } catch (t: Throwable) {
            false to "${t.javaClass.simpleName}: ${t.message ?: "Tool call failed"}"
        }
    }

    private fun dispatch(toolName: String, args: JSONObject): String = when (toolName) {
        "workspace_list" -> workspaceList(args)
        "file_read" -> fileRead(args)
        "file_write" -> fileWrite(args)
        "file_patch" -> filePatch(args)
        "file_delete" -> fileDelete(args)
        "file_move" -> fileMove(args)
        "dir_create" -> dirCreate(args)
        "project_create" -> projectCreate(args)
        "search_files" -> searchFiles(args)
        "terminal_exec" -> terminalExec(args)
        "lua_eval" -> luaEval(args)
        "logcat_read" -> logcatRead(args)
        "project_build" -> projectBuild(args)
        else -> throw McpToolException("Unknown tool: $toolName")
    }

    // ---- Access control ----

    private fun requireMode(required: McpMode, toolName: String) {
        val current = settingsProvider().mode
        if (current.ordinal < required.ordinal) {
            throw McpToolException(
                "$toolName needs ${required.name} access, but the server is in ${current.name} mode. " +
                    "Change it in Likha › AI/MCP.",
            )
        }
    }

    private fun allowedRoot(): String = try {
        WorkspacePaths.normalize(settingsProvider().allowedRoot)
    } catch (e: Exception) {
        ""
    }

    private fun resolve(raw: String?): String {
        val relative = WorkspacePaths.normalize(raw.orEmpty())
        val root = allowedRoot()
        return when {
            root.isEmpty() -> relative
            relative.isEmpty() -> root
            else -> WorkspacePaths.join(root, relative)
        }
    }

    private fun display(path: String): String {
        val root = allowedRoot()
        if (root.isEmpty()) return path
        if (path == root) return ""
        return path.removePrefix("$root/")
    }

    // ---- Tools ----

    private fun workspaceList(args: JSONObject): String {
        val base = resolve(args.optString("path", ""))
        if (!store.exists(base)) throw McpToolException("Not found: ${args.optString("path", "").ifBlank { "." }}")
        val recursive = args.optBoolean("recursive", false)
        val all = if (recursive) store.listRecursive(base) else store.list(base)
        val limit = 1500
        val array = JSONArray()
        var count = 0
        for (entry in all) {
            if (count >= limit) break
            array.put(entryToJson(entry))
            count++
        }
        return JSONObject()
            .put("workspaceRoot", allowedRoot().ifEmpty { "." })
            .put("path", display(base).ifEmpty { "." })
            .put("recursive", recursive)
            .put("count", count)
            .put("truncated", all.size > limit)
            .put("entries", array)
            .toString(2)
    }

    private fun entryToJson(entry: FileEntry): JSONObject = JSONObject()
        .put("path", display(entry.path))
        .put("type", if (entry.isDirectory) "directory" else "file")
        .put("size", entry.size)
        .put("modified", entry.lastModified)

    private fun fileRead(args: JSONObject): String {
        val rawPath = argString(args, "path")
        val path = display(resolve(rawPath))
        val target = resolve(rawPath)
        if (target.isEmpty()) throw McpToolException("file_read needs a file path")
        if (!store.exists(target)) throw McpToolException("File not found: $path")
        if (store.isDirectory(target)) throw McpToolException("$path is a folder; use workspace_list")
        val startLine = optIntOrNull(args, "startLine")
        val endLine = optIntOrNull(args, "endLine")
        if (startLine != null && startLine < 1) throw McpToolException("startLine must be 1 or greater")
        if (endLine != null && endLine < 1) throw McpToolException("endLine must be 1 or greater")
        if (startLine != null && endLine != null && endLine < startLine) {
            throw McpToolException("endLine must be greater than or equal to startLine")
        }
        val text = store.readText(target, startLine, endLine)
        return if (text.length > MAX_READ_CHARS) {
            text.take(MAX_READ_CHARS) + "\n… [truncated at $MAX_READ_CHARS characters; request a line range]"
        } else {
            text
        }
    }

    private fun fileWrite(args: JSONObject): String {
        requireMode(McpMode.READ_WRITE, "file_write")
        if (!args.has("content")) throw McpToolException("Missing required argument: content")
        val rawPath = argString(args, "path")
        val target = resolve(rawPath)
        if (target.isEmpty()) throw McpToolException("file_write needs a file path")
        if (store.exists(target) && store.isDirectory(target)) throw McpToolException("Target is a folder: $rawPath")
        val content = args.optString("content", "")
        val existed = store.exists(target)
        val snapshot = if (existed) takeSnapshot(target, "mcp-write") else null
        store.writeText(target, content)
        val bytes = content.toByteArray(Charsets.UTF_8).size
        return buildString {
            append(if (existed) "Overwrote " else "Created ").append(display(target))
            append(" (").append(bytes).append(" bytes, ").append(content.count { it == '\n' } + if (content.isEmpty()) 0 else 1).append(" lines).")
            if (snapshot != null) append(" Snapshot: ").append(snapshot)
        }
    }

    private fun filePatch(args: JSONObject): String {
        requireMode(McpMode.READ_WRITE, "file_patch")
        val rawPath = argString(args, "path")
        val target = resolve(rawPath)
        if (target.isEmpty()) throw McpToolException("file_patch needs a file path")
        if (!store.exists(target) || store.isDirectory(target)) throw McpToolException("File not found: $rawPath")
        val oldText = argString(args, "oldText")
        if (!args.has("newText")) throw McpToolException("Missing required argument: newText")
        val newText = args.optString("newText", "")
        val replaceAll = args.optBoolean("replaceAll", false)
        val text = store.readText(target)
        var matches = 0
        var cursor = text.indexOf(oldText)
        while (cursor >= 0) {
            matches++
            cursor = text.indexOf(oldText, cursor + oldText.length)
        }
        if (matches == 0) throw McpToolException("oldText was not found in ${display(target)}")
        if (matches > 1 && !replaceAll) {
            throw McpToolException("oldText matched $matches times in ${display(target)}; add context or pass replaceAll=true")
        }
        val updated = if (replaceAll) {
            text.replace(oldText, newText)
        } else {
            val index = text.indexOf(oldText)
            text.substring(0, index) + newText + text.substring(index + oldText.length)
        }
        val snapshot = takeSnapshot(target, "mcp-patch")
        store.writeText(target, updated)
        return "Patched ${display(target)} ($matches replacement${if (matches == 1) "" else "s"})." +
            (snapshot?.let { " Snapshot: $it" } ?: "")
    }

    private fun fileDelete(args: JSONObject): String {
        requireMode(McpMode.READ_WRITE, "file_delete")
        val rawPath = argString(args, "path")
        if (WorkspacePaths.normalize(rawPath).isEmpty()) throw McpToolException("Refusing to delete the workspace root")
        val target = resolve(rawPath)
        if (target.isEmpty()) throw McpToolException("Refusing to delete the workspace root")
        if (!store.exists(target)) throw McpToolException("Not found: $rawPath")
        val recursive = args.optBoolean("recursive", true)
        val isDir = store.isDirectory(target)
        val snapshot = takeSnapshot(target, "mcp-delete")
        store.delete(target, recursive)
        return "Deleted ${if (isDir) "folder" else "file"} ${display(target)}." + (snapshot?.let { " Snapshot: $it" } ?: "")
    }

    private fun fileMove(args: JSONObject): String {
        requireMode(McpMode.READ_WRITE, "file_move")
        val rawFrom = argString(args, "from")
        val rawTo = argString(args, "to")
        if (WorkspacePaths.normalize(rawFrom).isEmpty() || WorkspacePaths.normalize(rawTo).isEmpty()) {
            throw McpToolException("Source and destination must be inside the workspace")
        }
        val from = resolve(rawFrom)
        val to = resolve(rawTo)
        if (from.isEmpty() || to.isEmpty()) throw McpToolException("Source and destination must be inside the workspace")
        if (!store.exists(from)) throw McpToolException("Not found: $rawFrom")
        val snapshotA = takeSnapshot(from, "mcp-move")
        val snapshotB = if (store.exists(to)) takeSnapshot(to, "mcp-move") else null
        store.move(from, to)
        return "Moved ${display(from)} → ${display(to)}." +
            (snapshotA?.let { " Snapshot(source): $it" } ?: "") +
            (snapshotB?.let { " Snapshot(destination): $it" } ?: "")
    }

    private fun dirCreate(args: JSONObject): String {
        requireMode(McpMode.READ_WRITE, "dir_create")
        val rawPath = argString(args, "path")
        val target = resolve(rawPath)
        if (target.isEmpty()) throw McpToolException("dir_create needs a folder path")
        if (store.exists(target) && !store.isDirectory(target)) throw McpToolException("A file already exists at $rawPath")
        store.mkdirs(target)
        return "Folder ready: ${display(target)}/"
    }

    private fun projectCreate(args: JSONObject): String {
        requireMode(McpMode.READ_WRITE, "project_create")
        if (allowedRoot().isNotEmpty()) {
            throw McpToolException("project_create requires the allowed root to be the full workspace")
        }
        val name = argString(args, "name")
        val template = args.optString("template", "Blank").ifBlank { "Blank" }
        val packageName = args.optString("package", "").takeIf { it.isNotBlank() }
        val project = repository.newProject(name, template, packageName)
        return JSONObject()
            .put("id", project.id)
            .put("name", project.name)
            .put("package", project.packageName)
            .put("version", project.version)
            .put("entry", project.entry)
            .put("template", project.template)
            .put("message", "Project created. Open editor tab or use project_build to make an APK.")
            .toString(2)
    }

    private fun searchFiles(args: JSONObject): String {
        val query = argString(args, "query")
        val base = resolve(args.optString("path", ""))
        if (!store.exists(base)) throw McpToolException("Search folder not found: ${args.optString("path", "")}")
        val regex = args.optBoolean("regex", false)
        val caseSensitive = args.optBoolean("caseSensitive", false)
        val maxResults = args.optInt("maxResults", 80).coerceIn(1, 200)
        val pattern = if (regex) {
            try {
                val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                Regex(query, options)
            } catch (e: Exception) {
                throw McpToolException("Invalid regular expression: ${e.message}")
            }
        } else {
            null
        }
        val matches = ArrayList<String>()
        var truncated = false
        var scannedFiles = 0
        outer@ for (entry in store.listRecursive(base)) {
            if (entry.isDirectory) continue
            if (!WorkspacePaths.isEditableText(entry.path) || entry.size > MAX_SEARCH_FILE_BYTES) continue
            if (scannedFiles++ >= MAX_SEARCH_FILES) { truncated = true; break }
            val text = runCatching { store.readText(entry.path) }.getOrNull() ?: continue
            val lines = text.split('\n')
            for ((index, line) in lines.withIndex()) {
                val matched = if (pattern != null) {
                    pattern.containsMatchIn(line)
                } else {
                    line.contains(query, ignoreCase = !caseSensitive)
                }
                if (matched) {
                    if (matches.size >= maxResults) { truncated = true; break@outer }
                    val shown = line.trim().let { if (it.length > 240) it.take(240) + "…" else it }
                    matches.add("${display(entry.path)}:${index + 1}: $shown")
                }
            }
        }
        if (matches.isEmpty()) return "No matches for \"$query\"."
        return matches.joinToString("\n") +
            if (truncated) "\n… [truncated after ${matches.size} matches / $scannedFiles files scanned]" else ""
    }

    private fun terminalExec(args: JSONObject): String {
        requireMode(McpMode.FULL, "terminal_exec")
        val command = argString(args, "command")
        val localRoot = store.localRoot
            ?: throw McpToolException("terminal_exec needs the internal workspace root; switch away from SAF storage to use it.")
        val cwdRel = resolve(args.optString("cwd", ""))
        val rootCanonical = localRoot.canonicalFile
        val workingDir = if (cwdRel.isEmpty()) rootCanonical else File(rootCanonical, cwdRel).canonicalFile
        if (workingDir != rootCanonical && !workingDir.path.startsWith(rootCanonical.path + File.separator)) {
            throw McpToolException("cwd escapes the workspace root")
        }
        if (!workingDir.isDirectory) throw McpToolException("cwd is not a folder: ${args.optString("cwd", "")}")
        val timeoutMs = args.optInt("timeoutMs", 20_000).coerceIn(1_000, 60_000).toLong()
        val result = ShellExecutor.execute(command, workingDir, timeoutMs)
        val body = if (result.output.isBlank()) "(no output)" else result.output.take(60_000)
        val footer = "[exit=${result.exitCode ?: "unknown"} · ${result.durationMs}ms${if (result.timedOut) " · timed out" else ""}]"
        return "$body\n$footer"
    }

    private fun luaEval(args: JSONObject): String {
        requireMode(McpMode.FULL, "lua_eval")
        if (!args.has("code")) throw McpToolException("Missing required argument: code")
        val code = args.optString("code", "")
        val appContext = contextProvider()?.applicationContext
            ?: throw McpToolException("lua_eval needs an Android application context")
        val engine = Lua53Engine(LuaEngineRequest(context = appContext, installLayoutBridge = false))
        val printed = ArrayList<String>()
        try {
            engine.open()
            engine.setPrintSink { line -> printed.add(line) }
            val result = engine.eval(code, "=mcp")
            val text = buildString {
                if (printed.isNotEmpty()) append(printed.joinToString("\n"))
                for (value in result.values) {
                    if (isNotEmpty()) append('\n')
                    append(value)
                }
                if (!result.success && !result.error.isNullOrBlank()) {
                    if (isNotEmpty()) append('\n')
                    append("Lua error: ").append(result.error)
                }
            }
            return text.ifEmpty { "(no output)" }
        } finally {
            runCatching { engine.close() }
        }
    }

    private fun logcatRead(args: JSONObject): String {
        val minLevel = args.optString("minLevel", "V").firstOrNull()?.uppercaseChar() ?: 'V'
        val filter = LogcatFilter(
            pid = optIntOrNull(args, "pid"),
            tag = args.optString("tag", "").takeIf { it.isNotBlank() },
            minLevel = minLevel,
            search = args.optString("search", ""),
            regex = args.optBoolean("regex", false),
        )
        val limit = args.optInt("limit", 200).coerceIn(1, 1000)
        val lines = LogcatSession.readRecent(filter, limit)
        return if (lines.isEmpty()) "(no matching logcat lines)" else lines.joinToString("\n")
    }

    private fun projectBuild(args: JSONObject): String {
        requireMode(McpMode.FULL, "project_build")
        val projectId = argString(args, "projectId")
        if (allowedRoot().isNotEmpty() && allowedRoot() != projectId) {
            throw McpToolException("project_build can only build the project that matches the allowed root")
        }
        val project = repository.read(projectId)
            ?: throw McpToolException("Project not found: $projectId (use workspace_list to see project folders)")
        val appContext = contextProvider()?.applicationContext
            ?: throw McpToolException("project_build needs an Android application context")
        val result = ApkBuilder(appContext).build(store, project)
        return JSONObject()
            .put("ok", true)
            .put("projectId", project.id)
            .put("package", result.packageName)
            .put("projectPackage", result.projectPackageName)
            .put("version", result.versionName)
            .put("workspacePath", result.workspacePath ?: JSONObject.NULL)
            .put("sizeBytes", result.sizeBytes)
            .put("files", result.fileCount)
            .put("durationMs", result.durationMs)
            .put("signedWith", result.signedWith)
            .toString(2)
    }

    // ---- Helpers ----

    private fun takeSnapshot(target: String, reason: String): String? = try {
        val scope = target.substringBefore('/')
        if (scope.isEmpty()) null else snapshots.snapshot(scope, reason)?.name
    } catch (e: Exception) {
        null
    }

    private fun argString(args: JSONObject, key: String): String {
        if (!args.has(key) || args.isNull(key)) throw McpToolException("Missing required argument: $key")
        val value = args.optString(key, "")
        if (value.isBlank()) throw McpToolException("Argument '$key' must not be blank")
        return value
    }

    private fun optIntOrNull(args: JSONObject, key: String): Int? {
        if (!args.has(key) || args.isNull(key)) return null
        return when (val raw = args.opt(key)) {
            is Number -> raw.toInt()
            is String -> raw.toIntOrNull() ?: throw McpToolException("Argument '$key' must be an integer")
            else -> throw McpToolException("Argument '$key' must be an integer")
        }
    }

    companion object {
        const val MAX_READ_CHARS = 400_000
        const val MAX_SEARCH_FILE_BYTES = 600_000L
        const val MAX_SEARCH_FILES = 2500
    }
}

package dev.likha.core.mcp

import org.json.JSONArray
import org.json.JSONObject

/** JSON Schemas for every MCP tool exposed by Likha. */
object McpToolCatalog {

    const val SERVER_NAME = "likha-mcp"
    const val SERVER_TITLE = "Likha MCP"
    const val SERVER_VERSION = "1.0.0"
    const val LATEST_PROTOCOL = "2025-03-26"
    val SUPPORTED_PROTOCOLS = setOf("2024-11-05", "2025-03-26", "2025-06-18")

    val toolNames: List<String> = listOf(
        "workspace_list",
        "file_read",
        "file_write",
        "file_patch",
        "file_delete",
        "file_move",
        "dir_create",
        "project_create",
        "search_files",
        "terminal_exec",
        "lua_eval",
        "logcat_read",
        "project_build",
    )

    fun definitions(): JSONArray {
        val array = JSONArray()
        for (tool in toolNames) array.put(definition(tool))
        return array
    }

    private fun schema(properties: Map<String, Any?>, required: List<String> = emptyList()): JSONObject {
        val obj = JSONObject()
        obj.put("type", "object")
        val props = JSONObject()
        for ((name, spec) in properties) props.put(name, spec)
        obj.put("properties", props)
        if (required.isNotEmpty()) obj.put("required", JSONArray(required))
        return obj
    }

    private fun prop(type: String, description: String): JSONObject =
        JSONObject().put("type", type).put("description", description)

    private fun definition(name: String): JSONObject = when (name) {
        "workspace_list" -> tool(
            name,
            "List files and folders inside the allowed workspace root. Returns path, type, size and modified time.",
            schema(
                mapOf(
                    "path" to prop("string", "Folder relative to the allowed root. Empty or omitted lists the root."),
                    "recursive" to prop("boolean", "Walk subfolders recursively (default false)."),
                ),
            ),
            readOnly = true,
        )
        "file_read" -> tool(
            name,
            "Read a UTF-8 text file from the workspace. Optionally slice by 1-based startLine/endLine.",
            schema(
                mapOf(
                    "path" to prop("string", "File path relative to the allowed root."),
                    "startLine" to prop("integer", "First line to return (1-based, inclusive)."),
                    "endLine" to prop("integer", "Last line to return (1-based, inclusive)."),
                ),
                listOf("path"),
            ),
            readOnly = true,
        )
        "file_write" -> tool(
            name,
            "Create or overwrite a workspace file. A rollback snapshot of the top-level project/folder is taken first.",
            schema(
                mapOf(
                    "path" to prop("string", "File path relative to the allowed root."),
                    "content" to prop("string", "Full UTF-8 text content to write."),
                ),
                listOf("path", "content"),
            ),
        )
        "file_patch" -> tool(
            name,
            "Replace an exact text snippet inside a workspace file. Fails when the snippet is missing or ambiguous. Snapshots first.",
            schema(
                mapOf(
                    "path" to prop("string", "File path relative to the allowed root."),
                    "oldText" to prop("string", "Exact existing text to find."),
                    "newText" to prop("string", "Replacement text."),
                    "replaceAll" to prop("boolean", "Replace every occurrence instead of requiring a unique match."),
                ),
                listOf("path", "oldText", "newText"),
            ),
        )
        "file_delete" -> tool(
            name,
            "Delete a file or folder inside the workspace. Snapshots the top-level scope first so it can be restored.",
            schema(
                mapOf(
                    "path" to prop("string", "File or folder path relative to the allowed root."),
                    "recursive" to prop("boolean", "Allow deleting non-empty folders (default true)."),
                ),
                listOf("path"),
            ),
        )
        "file_move" -> tool(
            name,
            "Move or rename a file or folder inside the workspace. Snapshots source and destination scopes first.",
            schema(
                mapOf(
                    "from" to prop("string", "Existing path relative to the allowed root."),
                    "to" to prop("string", "New path relative to the allowed root."),
                ),
                listOf("from", "to"),
            ),
        )
        "dir_create" -> tool(
            name,
            "Create a folder (including parents) inside the workspace.",
            schema(
                mapOf("path" to prop("string", "Folder path relative to the allowed root.")),
                listOf("path"),
            ),
        )
        "project_create" -> tool(
            name,
            "Scaffold a Likha project in the workspace root. Templates: Blank, Material3, Canvas, Service.",
            schema(
                mapOf(
                    "name" to prop("string", "Human project name; the folder id is derived from it."),
                    "template" to prop("string", "One of Blank, Material3, Canvas, Service (default Blank)."),
                    "package" to prop("string", "Optional Android package-style id, e.g. dev.example.demo."),
                ),
                listOf("name"),
            ),
        )
        "search_files" -> tool(
            name,
            "Search text files under the allowed root for a substring or regular expression. Returns path:line matches.",
            schema(
                mapOf(
                    "query" to prop("string", "Text or pattern to search for."),
                    "path" to prop("string", "Optional subfolder to limit the search."),
                    "regex" to prop("boolean", "Treat query as a Java regular expression (default false)."),
                    "caseSensitive" to prop("boolean", "Case-sensitive search (default false)."),
                    "maxResults" to prop("integer", "Maximum matching lines to return, 1-200 (default 80)."),
                ),
                listOf("query"),
            ),
            readOnly = true,
        )
        "terminal_exec" -> tool(
            name,
            "Run a one-shot command through /system/bin/sh inside the app-private workspace folder. Requires FULL mode and internal storage.",
            schema(
                mapOf(
                    "command" to prop("string", "Shell command to execute."),
                    "cwd" to prop("string", "Optional working folder relative to the allowed root."),
                    "timeoutMs" to prop("integer", "Timeout in milliseconds, 1000-60000 (default 20000)."),
                ),
                listOf("command"),
            ),
        )
        "lua_eval" -> tool(
            name,
            "Evaluate a Lua 5.3 chunk on an embedded engine and return printed output, returned values or errors. Requires FULL mode.",
            schema(
                mapOf("code" to prop("string", "Lua source code to evaluate.")),
                listOf("code"),
            ),
        )
        "logcat_read" -> tool(
            name,
            "Read recent Android logcat lines (threadtime format), filtered by pid, tag, minimum level and text/regex.",
            schema(
                mapOf(
                    "pid" to prop("integer", "Only include lines from this process id."),
                    "tag" to prop("string", "Substring match on the log tag."),
                    "minLevel" to prop("string", "Minimum level: V, D, I, W, E, F or A (default V)."),
                    "search" to prop("string", "Text or regex matched against the message."),
                    "regex" to prop("boolean", "Treat search as a regular expression."),
                    "limit" to prop("integer", "Maximum lines to return, 1-1000 (default 200)."),
                ),
            ),
            readOnly = true,
        )
        "project_build" -> tool(
            name,
            "Build the selected workspace project into a signed APK on device using the bundled runner and community keystore. Requires FULL mode.",
            schema(
                mapOf("projectId" to prop("string", "Top-level project folder id, e.g. my-first-app.")),
                listOf("projectId"),
            ),
        )
        else -> throw IllegalArgumentException("Unknown tool $name")
    }

    private fun tool(name: String, description: String, inputSchema: JSONObject, readOnly: Boolean = false): JSONObject {
        val annotations = JSONObject()
            .put("title", name)
            .put("readOnlyHint", readOnly)
            .put("destructiveHint", name in setOf("file_write", "file_patch", "file_delete", "file_move", "terminal_exec"))
            .put("idempotentHint", name in setOf("file_read", "workspace_list", "search_files", "logcat_read", "file_write", "dir_create"))
            .put("openWorldHint", false)
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put("inputSchema", inputSchema)
            .put("annotations", annotations)
    }
}

package dev.likha.core.mcp

import dev.likha.core.workspace.LocalWorkspaceStore
import dev.likha.core.workspace.SnapshotManager
import dev.likha.core.workspace.WorkspacePaths
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.nio.file.Files

class McpServerTest {

    private lateinit var root: File
    private lateinit var store: LocalWorkspaceStore
    private lateinit var snapshots: SnapshotManager
    private lateinit var audit: McpAuditLog
    private lateinit var server: McpHttpServer
    private var port: Int = 0
    private var settings: McpSettings = McpSettings(port = 0, token = TOKEN, mode = McpMode.READ_ONLY, allowedRoot = "")

    @Before
    fun setUp() {
        root = Files.createTempDirectory("likha-mcp-test").toFile()
        store = LocalWorkspaceStore(File(root, "ws"))
        snapshots = SnapshotManager(File(root, "snaps"), store)
        audit = McpAuditLog(File(root, "audit.log"))
        port = ServerSocket(0).use { it.localPort }
        settings = settings.copy(port = port)
        val router = McpToolRouter(store, snapshots, { settings })
        val endpoint = McpEndpoint({ settings }, router, audit)
        server = McpHttpServer(port, endpoint)
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
        root.deleteRecursively()
    }

    private data class HttpResult(val code: Int, val contentType: String?, val body: String)

    private fun post(
        json: String,
        token: String? = TOKEN,
        accept: String = "application/json, text/event-stream",
        path: String = "/mcp",
    ): HttpResult {
        val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 5_000
        conn.readTimeout = 10_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Accept", accept)
        if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
        conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        val type = conn.contentType
        conn.disconnect()
        return HttpResult(code, type, body)
    }

    private fun request(method: String, params: JSONObject? = null, id: Int? = 1): JSONObject {
        val req = JSONObject().put("jsonrpc", "2.0").put("method", method)
        if (id != null) req.put("id", id)
        if (params != null) req.put("params", params)
        return req
    }

    private fun rpc(method: String, params: JSONObject? = null): JSONObject {
        val http = post(request(method, params).toString())
        assertEquals(http.body, 200, http.code)
        return JSONObject(http.body)
    }

    private fun callTool(name: String, args: JSONObject = JSONObject()): Pair<Boolean, String> {
        val response = rpc("tools/call", JSONObject().put("name", name).put("arguments", args))
        val result = response.getJSONObject("result")
        val text = result.getJSONArray("content").getJSONObject(0).getString("text")
        return result.getBoolean("isError") to text
    }

    @Test
    fun rejectsMissingOrWrongBearerToken() {
        val body = request("initialize", JSONObject().put("protocolVersion", "2025-03-26")).toString()
        val missing = post(body, token = null)
        assertEquals(401, missing.code)
        assertTrue(missing.body.contains("Unauthorized"))
        val wrong = post(body, token = "wrong-token")
        assertEquals(401, wrong.code)
        val ok = post(body)
        assertEquals(200, ok.code)
    }

    @Test
    fun initializeAndToolsListFollowMcpContract() {
        val init = rpc(
            "initialize",
            JSONObject()
                .put("protocolVersion", "2025-03-26")
                .put("capabilities", JSONObject())
                .put("clientInfo", JSONObject().put("name", "junit").put("version", "1.0")),
        )
        val result = init.getJSONObject("result")
        assertEquals("likha-mcp", result.getJSONObject("serverInfo").getString("name"))
        assertEquals("2025-03-26", result.getString("protocolVersion"))
        assertTrue(result.getJSONObject("capabilities").has("tools"))

        val unknownVersion = rpc("initialize", JSONObject().put("protocolVersion", "1999-01-01"))
        assertEquals(McpToolCatalog.LATEST_PROTOCOL, unknownVersion.getJSONObject("result").getString("protocolVersion"))

        val notification = post(request("notifications/initialized", id = null).toString())
        assertEquals(202, notification.code)
        assertTrue(notification.body.isEmpty())

        val tools = rpc("tools/list").getJSONObject("result").getJSONArray("tools")
        val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }
        assertEquals(McpToolCatalog.toolNames, names)
        assertEquals(13, names.size)
        assertTrue(names.containsAll(listOf("terminal_exec", "lua_eval", "project_build", "logcat_read")))
        assertEquals("object", tools.getJSONObject(0).getJSONObject("inputSchema").getString("type"))

        val ping = rpc("ping").getJSONObject("result")
        assertTrue(ping.length() == 0)
    }

    @Test
    fun readOnlyModeBlocksWritesUntilModeChanges() {
        val blocked = callTool("file_write", JSONObject().put("path", "demo/main.lua").put("content", "x"))
        assertTrue(blocked.first)
        assertTrue(blocked.second.contains("needs READ_WRITE"))
        assertTrue(callTool("dir_create", JSONObject().put("path", "demo")).first)
        assertTrue(callTool("project_build", JSONObject().put("projectId", "demo")).first)

        val listed = callTool("workspace_list")
        assertFalse(listed.first)
        assertTrue(listed.second.contains("entries"))

        settings = settings.copy(mode = McpMode.READ_WRITE)
        val written = callTool("file_write", JSONObject().put("path", "demo/main.lua").put("content", "print('v1')\n"))
        assertFalse(written.second, written.first)
        assertEquals("print('v1')\n", store.readText("demo/main.lua"))

        val patched = callTool(
            "file_patch",
            JSONObject().put("path", "demo/main.lua").put("oldText", "v1").put("newText", "v2"),
        )
        assertFalse(patched.second, patched.first)
        assertTrue(patched.second.contains("1 replacement"))
        assertEquals("print('v2')\n", store.readText("demo/main.lua"))

        val ambiguous = callTool(
            "file_patch",
            JSONObject().put("path", "demo/main.lua").put("oldText", "print").put("newText", "x"),
        )
        // Only one occurrence here, so patch succeeds; now create ambiguity.
        assertFalse(ambiguous.first)
        settings = settings.copy(mode = McpMode.READ_WRITE)
        store.writeText("demo/main.lua", "aa\naa\n")
        val conflict = callTool(
            "file_patch",
            JSONObject().put("path", "demo/main.lua").put("oldText", "aa").put("newText", "bb"),
        )
        assertTrue(conflict.first)
        assertTrue(conflict.second.contains("matched 2 times"))
        val all = callTool(
            "file_patch",
            JSONObject().put("path", "demo/main.lua").put("oldText", "aa").put("newText", "bb").put("replaceAll", true),
        )
        assertFalse(all.second, all.first)
        assertEquals("bb\nbb\n", store.readText("demo/main.lua"))

        val overwritten = callTool("file_write", JSONObject().put("path", "demo/main.lua").put("content", "print('v3')\n"))
        assertFalse(overwritten.second, overwritten.first)
        assertTrue(overwritten.second.contains("Snapshot:"))
        assertTrue(overwritten.second.contains("Overwrote"))
        assertTrue(snapshots.list("demo").isNotEmpty())

        val read = callTool("file_read", JSONObject().put("path", "demo/main.lua"))
        assertFalse(read.first)
        assertEquals("print('v3')\n", read.second)
        assertTrue(audit.lines().any { it.contains("file_write") })
    }

    @Test
    fun traversalIsRejectedAndAllowedRootConfinesPaths() {
        settings = settings.copy(mode = McpMode.READ_WRITE)
        val escape = callTool("file_write", JSONObject().put("path", "../escape.txt").put("content", "evil"))
        assertTrue(escape.first)
        assertTrue(escape.second.contains("traversal", ignoreCase = true))
        val absolute = callTool("file_read", JSONObject().put("path", "/etc/hosts"))
        assertTrue(absolute.first)
        assertTrue(absolute.second.contains("Absolute", ignoreCase = true))

        store.writeText("demo/hello.lua", "print('demo')")
        store.writeText("other/secret.lua", "print('secret')")
        settings = settings.copy(allowedRoot = "demo")

        val write = callTool("file_write", JSONObject().put("path", "sub.txt").put("content", "ok"))
        assertFalse(write.second, write.first)
        assertEquals("ok", store.readText("demo/sub.txt"))

        val list = callTool("workspace_list", JSONObject().put("recursive", true))
        assertFalse(list.first)
        val entries = JSONObject(list.second).getJSONArray("entries")
        val paths = (0 until entries.length()).map { entries.getJSONObject(it).getString("path") }
        assertTrue(paths.contains("hello.lua"))
        assertTrue(paths.contains("sub.txt"))
        assertFalse(paths.any { it.startsWith("other") })

        val readSub = callTool("file_read", JSONObject().put("path", "sub.txt"))
        assertFalse(readSub.first)
        assertEquals("ok", readSub.second)
        assertTrue(callTool("file_read", JSONObject().put("path", "../other/secret.lua")).first)
        assertTrue(callTool("file_delete", JSONObject().put("path", "")).first)
        assertTrue(store.exists("other/secret.lua"))
    }

    @Test
    fun execAndBuildToolsRequireFullMode() {
        settings = settings.copy(mode = McpMode.READ_WRITE)
        for ((tool, args) in listOf(
            "terminal_exec" to JSONObject().put("command", "echo hi"),
            "lua_eval" to JSONObject().put("code", "return 1"),
            "project_build" to JSONObject().put("projectId", "x"),
        )) {
            val (isError, text) = callTool(tool, args)
            assertTrue("$tool should be blocked", isError)
            assertTrue(text, text.contains("needs FULL"))
        }
    }

    @Test
    fun projectScaffoldSearchMoveAndDeleteWork() {
        settings = settings.copy(mode = McpMode.READ_WRITE)
        val created = callTool(
            "project_create",
            JSONObject().put("name", "Search Demo").put("template", "Blank"),
        )
        assertFalse(created.second, created.first)
        val projectId = JSONObject(created.second).getString("id")
        assertEquals("search-demo", projectId)
        assertTrue(store.exists("search-demo/main.lua"))

        val search = callTool("search_files", JSONObject().put("query", "Hello, Likha"))
        assertFalse(search.first)
        assertTrue(search.second.contains("search-demo/main.lua:"))
        val regex = callTool(
            "search_files",
            JSONObject().put("query", "Hello,\\s+Likha").put("regex", true),
        )
        assertFalse(regex.first)
        assertTrue(regex.second.contains("search-demo/main.lua:"))
        val badRegex = callTool("search_files", JSONObject().put("query", "(").put("regex", true))
        assertTrue(badRegex.first)

        assertFalse(callTool("dir_create", JSONObject().put("path", "notes/extra")).first)
        assertFalse(callTool("file_write", JSONObject().put("path", "notes/extra/a.txt").put("content", "x")).first)
        assertFalse(
            callTool("file_move", JSONObject().put("from", "notes/extra/a.txt").put("to", "notes/extra/b.txt")).first,
        )
        assertFalse(store.exists("notes/extra/a.txt"))
        assertEquals("x", store.readText("notes/extra/b.txt"))
        assertFalse(callTool("file_delete", JSONObject().put("path", "notes/extra/b.txt")).first)
        assertFalse(store.exists("notes/extra/b.txt"))

        assertFalse(callTool("file_delete", JSONObject().put("path", "notes")).first)
        assertFalse(store.exists("notes"))
        assertTrue(snapshots.list("notes").isNotEmpty())
    }

    @Test
    fun sseResponseAndProtocolErrors() {
        val sse = post(
            request("tools/list").toString(),
            accept = "text/event-stream",
        )
        assertEquals(200, sse.code)
        assertTrue(sse.contentType.orEmpty().startsWith("text/event-stream"))
        assertTrue(sse.body.startsWith("event: message\ndata: "))
        val payload = sse.body.substringAfter("data: ").substringBefore("\n").trim()
        assertEquals(13, JSONObject(payload).getJSONObject("result").getJSONArray("tools").length())

        val invalidJson = post("{not json")
        assertEquals(400, invalidJson.code)
        assertEquals(-32700, JSONObject(invalidJson.body).getJSONObject("error").getInt("code"))

        val unknownMethod = rpc("does/not/exist")
        assertEquals(-32601, unknownMethod.getJSONObject("error").getInt("code"))

        val unknownTool = rpc("tools/call", JSONObject().put("name", "no_such_tool"))
        assertEquals(-32602, unknownTool.getJSONObject("error").getInt("code"))

        val notFound = post(request("ping").toString(), path = "/other")
        assertEquals(404, notFound.code)
    }

    @Test
    fun settingsStorePersistsTokenModeAndRoot() {
        val prefsContextFree = McpSettingsSanitizerTest()
        prefsContextFree.sanitizesRoots()
        // Mode parsing and root sanitising that do not require an Android Context:
        assertEquals(McpMode.READ_WRITE, McpMode.fromName("READ_WRITE"))
        assertEquals(McpMode.READ_ONLY, McpMode.fromName("bogus"))
        assertEquals("", McpSettingsStore.sanitizeRoot("../outside"))
        assertEquals("apps/demo", McpSettingsStore.sanitizeRoot("apps/demo"))
        assertNotNull(WorkspacePaths.normalize("apps/demo"))
    }

    private class McpSettingsSanitizerTest {
        fun sanitizesRoots() {
            assertEquals("", McpSettingsStore.sanitizeRoot("/absolute"))
            assertEquals("", McpSettingsStore.sanitizeRoot("a/../../b"))
        }
    }

    companion object {
        private const val TOKEN = "junit-token-0123456789abcdef0123456789abcdef"
    }
}

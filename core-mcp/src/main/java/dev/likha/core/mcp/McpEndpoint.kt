package dev.likha.core.mcp

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * JSON-RPC 2.0 dispatcher for MCP over Streamable HTTP. Transport concerns (auth header parsing,
 * HTTP status codes, SSE framing) live in [McpHttpServer]; this class only validates bearer tokens
 * and maps JSON-RPC messages to MCP results.
 */
class McpEndpoint(
    private val settingsProvider: () -> McpSettings,
    private val router: McpToolRouter,
    private val audit: McpAuditLog,
) {

    data class Reply(val httpStatus: Int, val body: String?)

    fun isAuthorized(authorizationHeader: String?): Boolean {
        if (authorizationHeader == null) return false
        val trimmed = authorizationHeader.trim()
        if (!trimmed.startsWith("Bearer ", ignoreCase = true)) return false
        val supplied = trimmed.substring(7).trim()
        val expected = settingsProvider().token
        if (expected.isEmpty() || supplied.isEmpty()) return false
        return MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), supplied.toByteArray(Charsets.UTF_8))
    }

    /** Handles a POST body. Returns null body for 202 Accepted (notifications). */
    fun handleBody(body: String): Reply {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return Reply(400, McpJson.errorResponse(null, -32700, "Parse error: empty body").toString())
        if (trimmed.startsWith("[")) {
            val array = try {
                JSONArray(trimmed)
            } catch (e: Exception) {
                return Reply(400, McpJson.errorResponse(null, -32700, "Parse error: ${e.message}").toString())
            }
            if (array.length() == 0) {
                return Reply(400, McpJson.errorResponse(null, -32600, "Invalid Request: empty batch").toString())
            }
            val responses = JSONArray()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i)
                if (item == null) {
                    responses.put(McpJson.errorResponse(null, -32600, "Invalid Request"))
                } else {
                    handleSingle(item)?.let { responses.put(it) }
                }
            }
            return if (responses.length() == 0) Reply(202, null) else Reply(200, responses.toString())
        }
        val request = try {
            JSONObject(trimmed)
        } catch (e: Exception) {
            return Reply(400, McpJson.errorResponse(null, -32700, "Parse error: ${e.message}").toString())
        }
        val response = handleSingle(request)
        return if (response == null) Reply(202, null) else Reply(200, response.toString())
    }

    private fun handleSingle(request: JSONObject): JSONObject? {
        val id = if (request.has("id")) request.opt("id") else null
        val hasId = request.has("id")
        val method = request.optString("method", "")
        val isNotification = !hasId || method.startsWith("notifications/")
        val jsonrpc = request.optString("jsonrpc", "")

        if (jsonrpc != "2.0" || method.isBlank()) {
            if (isNotification) return null
            return McpJson.errorResponse(id, -32600, "Invalid Request: expected JSON-RPC 2.0 with a method")
        }
        if (isNotification) {
            if (method == "notifications/initialized") audit.record("initialize", settingsProvider().mode, true, "client initialized", 0L)
            return null
        }

        return when (method) {
            "initialize" -> {
                val params = request.optJSONObject("params")
                val requested = params?.optString("protocolVersion", "") ?: ""
                val negotiated = if (requested in McpToolCatalog.SUPPORTED_PROTOCOLS) requested else McpToolCatalog.LATEST_PROTOCOL
                val clientName = params?.optJSONObject("clientInfo")?.optString("name", "client") ?: "client"
                audit.record("initialize", settingsProvider().mode, true, "client=$clientName protocol=$negotiated", 0L)
                val result = JSONObject()
                    .put("protocolVersion", negotiated)
                    .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                    .put("serverInfo", JSONObject()
                        .put("name", McpToolCatalog.SERVER_NAME)
                        .put("title", McpToolCatalog.SERVER_TITLE)
                        .put("version", McpToolCatalog.SERVER_VERSION))
                    .put(
                        "instructions",
                        "Likha is an on-device Lua IDE. Paths are relative to the allowed workspace root. " +
                            "Read tools work in every mode; write tools need Read+write; terminal_exec, lua_eval and project_build need Full access. " +
                            "Destructive calls snapshot the top-level project first.",
                    )
                McpJson.resultResponse(id, result)
            }
            "ping" -> McpJson.resultResponse(id, JSONObject())
            "tools/list" -> McpJson.resultResponse(id, JSONObject().put("tools", McpToolCatalog.definitions()))
            "tools/call" -> {
                val params = request.optJSONObject("params")
                val name = params?.optString("name", "") ?: ""
                if (name.isBlank()) {
                    McpJson.errorResponse(id, -32602, "Invalid params: tools/call needs a tool name")
                } else if (name !in McpToolCatalog.toolNames) {
                    McpJson.errorResponse(id, -32602, "Unknown tool: $name")
                } else {
                    val arguments = params.optJSONObject("arguments") ?: JSONObject()
                    val started = System.currentTimeMillis()
                    val (ok, text) = router.execute(name, arguments)
                    val duration = System.currentTimeMillis() - started
                    audit.record(name, settingsProvider().mode, ok, summarize(text), duration)
                    McpJson.resultResponse(id, McpJson.toolResult(text, !ok))
                }
            }
            else -> McpJson.errorResponse(id, -32601, "Method not found: $method")
        }
    }

    private fun summarize(text: String): String = text.replace('\n', ' ').trim().take(96)
}

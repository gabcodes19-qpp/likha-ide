package dev.likha.core.mcp

import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ring-buffer audit trail of MCP tool calls with optional append-only persistence. Shown in the
 * MCP tab and reused by tests.
 */
class McpAuditLog(private val file: File? = null, private val maxEntries: Int = 300) {

    private val entries = ArrayDeque<String>()
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)

    init {
        loadFromDisk()
    }

    @Synchronized
    fun record(tool: String, mode: McpMode, ok: Boolean, detail: String, durationMs: Long) {
        val safeDetail = detail.replace(Regex("\\s+"), " ").trim().take(120)
        val line = "${stamp.format(Date())}  ${if (ok) "OK " else "ERR"}  $tool  [$mode]  ${durationMs}ms" +
            if (safeDetail.isEmpty()) "" else "  · $safeDetail"
        entries.addLast(line)
        while (entries.size > maxEntries) entries.removeFirst()
        val target = file
        if (target != null) {
            runCatching {
                target.parentFile?.mkdirs()
                if (target.exists() && target.length() > 256 * 1024) {
                    target.writeText(entries.joinToString("\n") + "\n")
                } else {
                    target.appendText(line + "\n")
                }
            }
        }
    }

    @Synchronized
    fun lines(): List<String> = entries.toList()

    @Synchronized
    fun recentText(maxLines: Int = 80): String {
        if (entries.isEmpty()) return ""
        return entries.toList().takeLast(maxLines.coerceAtLeast(1)).joinToString("\n")
    }

    @Synchronized
    fun clear() {
        entries.clear()
        runCatching { file?.delete() }
    }

    /** Audit helper for initialize handshakes and rejected requests. */
    fun recordEvent(event: String, detail: String) {
        record(event, McpMode.READ_ONLY, false, detail, 0L)
    }

    private fun loadFromDisk() {
        val target = file ?: return
        runCatching {
            if (target.isFile) {
                target.readLines().filter { it.isNotBlank() }.takeLast(maxEntries).forEach { entries.addLast(it) }
            }
        }
    }
}

/** Shared JSON helpers for the MCP layer. */
internal object McpJson {
    fun errorResponse(id: Any?, code: Int, message: String): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id ?: JSONObject.NULL)
        .put("error", JSONObject().put("code", code).put("message", message))

    fun resultResponse(id: Any?, result: JSONObject): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id ?: JSONObject.NULL)
        .put("result", result)

    fun toolResult(text: String, isError: Boolean): JSONObject = JSONObject()
        .put("content", org.json.JSONArray().put(JSONObject().put("type", "text").put("text", text)))
        .put("isError", isError)
}

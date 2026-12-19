package dev.likha.core.mcp

import android.content.Context
import dev.likha.core.workspace.WorkspacePaths
import java.security.SecureRandom

/** Three access levels for the LAN MCP endpoint. Higher levels include every lower-level tool. */
enum class McpMode(val labelKey: String) {
    READ_ONLY("read_only"),
    READ_WRITE("read_write"),
    FULL("full");

    companion object {
        fun fromName(raw: String?): McpMode = entries.firstOrNull { it.name == raw } ?: READ_ONLY
    }
}

data class McpSettings(
    val port: Int = DEFAULT_PORT,
    val token: String = "",
    val mode: McpMode = McpMode.READ_ONLY,
    val allowedRoot: String = "",
) {
    companion object {
        const val DEFAULT_PORT = 8765
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
    }
}

/** SharedPreferences-backed configuration for the MCP server. */
class McpSettingsStore(context: Context) {

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("likha_mcp_prefs", Context.MODE_PRIVATE)

    @Synchronized
    fun load(): McpSettings {
        val port = prefs.getInt(KEY_PORT, McpSettings.DEFAULT_PORT).coerceIn(McpSettings.MIN_PORT, McpSettings.MAX_PORT)
        var token = prefs.getString(KEY_TOKEN, null).orEmpty()
        if (token.length < 24) {
            token = generateToken()
            prefs.edit().putString(KEY_TOKEN, token).apply()
        }
        val mode = McpMode.fromName(prefs.getString(KEY_MODE, McpMode.READ_ONLY.name))
        val root = sanitizeRoot(prefs.getString(KEY_ROOT, "").orEmpty())
        return McpSettings(port = port, token = token, mode = mode, allowedRoot = root)
    }

    @Synchronized
    fun save(settings: McpSettings) {
        prefs.edit()
            .putInt(KEY_PORT, settings.port.coerceIn(McpSettings.MIN_PORT, McpSettings.MAX_PORT))
            .putString(KEY_TOKEN, settings.token.ifBlank { generateToken() })
            .putString(KEY_MODE, settings.mode.name)
            .putString(KEY_ROOT, sanitizeRoot(settings.allowedRoot))
            .apply()
    }

    fun generateToken(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val KEY_PORT = "port"
        private const val KEY_TOKEN = "token"
        private const val KEY_MODE = "mode"
        private const val KEY_ROOT = "allowed_root"

        fun sanitizeRoot(raw: String): String = try {
            WorkspacePaths.normalize(raw.trim())
        } catch (e: Exception) {
            ""
        }
    }
}

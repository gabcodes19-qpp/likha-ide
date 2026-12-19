package dev.likha.core.mcp

import android.content.Context
import dev.likha.core.workspace.SnapshotManager
import dev.likha.core.workspace.WorkspaceManager
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

/**
 * Process-wide owner of the running MCP server. The foreground [McpService] starts and stops it;
 * the UI reads [state], settings and the audit log through this object.
 */
object McpRuntime {

    data class State(
        val running: Boolean = false,
        val port: Int = McpSettings.DEFAULT_PORT,
        val host: String = "0.0.0.0",
        val error: String? = null,
    )

    private val lock = Any()

    @Volatile
    private var state = State()

    @Volatile
    private var server: McpHttpServer? = null

    @Volatile
    private var auditLog: McpAuditLog? = null

    private fun ensureAuditLocked(app: Context): McpAuditLog {
        auditLog?.let { return it }
        val created = McpAuditLog(File(app.filesDir, "mcp/audit.log"))
        auditLog = created
        return created
    }

    private fun appOf(context: Context): Context = context.applicationContext

    fun audit(context: Context): McpAuditLog = synchronized(lock) { ensureAuditLocked(appOf(context)) }

    fun settings(context: Context): McpSettings = McpSettingsStore(appOf(context)).load()

    fun saveSettings(context: Context, settings: McpSettings) {
        McpSettingsStore(appOf(context)).save(settings)
    }

    fun state(): State = state

    /** Starts (or restarts) the server synchronously. Call from a worker thread. */
    fun start(context: Context): State = synchronized(lock) {
        val app = appOf(context)
        stopLocked()
        val store = McpSettingsStore(app)
        val loaded = store.load()
        val workspaceStore = WorkspaceManager.get(app).store()
        val snapshots = SnapshotManager(app, workspaceStore)
        val router = McpToolRouter(workspaceStore, snapshots, { store.load() }) { app }
        val endpoint = McpEndpoint({ store.load() }, router, ensureAuditLocked(app))
        val candidate = McpHttpServer(loaded.port, endpoint)
        try {
            candidate.start()
            server = candidate
            state = State(running = true, port = loaded.port, host = "0.0.0.0", error = null)
        } catch (t: Throwable) {
            server = null
            state = State(
                running = false,
                port = loaded.port,
                host = "0.0.0.0",
                error = t.message ?: t.javaClass.simpleName,
            )
        }
        state
    }

    fun stop() {
        synchronized(lock) { stopLocked() }
    }

    private fun stopLocked() {
        val current = server
        server = null
        runCatching { current?.stop() }
        if (state.running) state = state.copy(running = false)
    }

    /** Saves settings and restarts the server if it is currently running. */
    fun applySettings(context: Context, settings: McpSettings): State {
        saveSettings(context, settings)
        val wasRunning = state.running
        return if (wasRunning) start(context) else state.copy(port = settings.port)
    }

    fun localIpv4Addresses(): List<String> {
        val siteLocal = ArrayList<String>()
        val other = ArrayList<String>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (iface in Collections.list(interfaces)) {
                if (!iface.isUp || iface.isLoopback) continue
                for (address in Collections.list(iface.inetAddresses)) {
                    if (address is Inet4Address && !address.isLoopbackAddress && !address.isLinkLocalAddress) {
                        val host = address.hostAddress ?: continue
                        if (address.isSiteLocalAddress) siteLocal.add(host) else other.add(host)
                    }
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return (siteLocal + other).distinct()
    }

    /** Best local URL for clients on the same LAN. */
    fun url(context: Context): String {
        val settings = settings(context)
        val port = if (state.running) state.port else settings.port
        val host = localIpv4Addresses().firstOrNull() ?: "127.0.0.1"
        return "http://$host:$port/mcp"
    }
}

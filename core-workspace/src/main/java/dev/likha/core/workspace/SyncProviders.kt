package dev.likha.core.workspace

/**
 * Future-facing sync boundaries. Likha's workspace is already expressed as a [WorkspaceStore] with
 * revisionable snapshots, so Git and WebDAV can be layered on without touching editor or MCP code.
 * These interfaces are contracts only; implementations are tracked on the public roadmap.
 */
interface RemoteSyncProvider {
    val providerName: String
    fun isConfigured(): Boolean
    suspend fun status(): SyncStatus
    suspend fun pull(scope: String = ""): SyncOutcome
    suspend fun push(scope: String = "", message: String? = null): SyncOutcome
}

data class SyncStatus(
    val connected: Boolean,
    val summary: String,
    val pendingChanges: Int = 0,
)

data class SyncOutcome(
    val success: Boolean,
    val message: String,
    val changedPaths: List<String> = emptyList(),
)

/** Git provider boundary (clone/pull/commit/push) for a future release. */
interface GitSyncProvider : RemoteSyncProvider {
    suspend fun branches(): List<String>
    suspend fun createBranch(name: String)
}

/** WebDAV provider boundary (PROPFIND/GET/PUT) for a future release. */
interface WebDavProvider : RemoteSyncProvider {
    val baseUrl: String
}

object SyncProviders {
    /** Registered providers; intentionally empty until implementations land. */
    val available: List<RemoteSyncProvider> = emptyList()
}

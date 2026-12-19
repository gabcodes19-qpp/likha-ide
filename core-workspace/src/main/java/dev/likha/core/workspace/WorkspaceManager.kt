package dev.likha.core.workspace

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File

/**
 * Single entry point for the configured workspace root: app-private storage by default, or a
 * user-picked Storage Access Framework tree persisted across launches.
 */
class WorkspaceManager private constructor(private val app: Context) {

    companion object {
        const val PREFS = "likha_prefs"
        const val KEY_ROOT_URI = "workspace_tree_uri"

        @Volatile
        private var instance: WorkspaceManager? = null

        fun get(context: Context): WorkspaceManager {
            val ctx = context.applicationContext
            return instance?.takeIf { it.app === ctx } ?: synchronized(this) {
                instance ?: WorkspaceManager(ctx).also { instance = it }
            }
        }
    }

    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val defaultDir: File = File(app.filesDir, "workspace").also { if (!it.exists()) it.mkdirs() }

    @Volatile
    private var cachedKey: String? = null

    @Volatile
    private var cachedStore: WorkspaceStore? = null

    val baseWorkspaceDir: File get() = defaultDir

    @Synchronized
    fun store(): WorkspaceStore {
        val savedUri = prefs.getString(KEY_ROOT_URI, null)
        val key = savedUri ?: "internal"
        cachedStore?.let { if (cachedKey == key) return it }
        val resolved: WorkspaceStore = if (savedUri == null) {
            LocalWorkspaceStore(defaultDir)
        } else {
            try {
                SafWorkspaceStore(app, Uri.parse(savedUri))
            } catch (e: Exception) {
                // The tree grant may have been revoked; fall back to internal storage.
                prefs.edit().remove(KEY_ROOT_URI).apply()
                LocalWorkspaceStore(defaultDir)
            }
        }
        cachedKey = if (prefs.getString(KEY_ROOT_URI, null) == null) "internal" else savedUri
        cachedStore = resolved
        return resolved
    }

    fun isUsingSaf(): Boolean = prefs.getString(KEY_ROOT_URI, null) != null

    fun useInternalRoot() {
        prefs.edit().remove(KEY_ROOT_URI).apply()
        cachedKey = null
        cachedStore = null
    }

    fun useSafRoot(treeUri: Uri) {
        // Persist read/write access when the picker granted it; best-effort because some providers
        // only grant read access.
        runCatching {
            app.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val testStore = SafWorkspaceStore(app, treeUri)
        testStore.list("") // verifies the grant is usable before persisting it
        prefs.edit().putString(KEY_ROOT_URI, treeUri.toString()).apply()
        cachedKey = null
        cachedStore = null
    }

    fun snapshots(): SnapshotManager = SnapshotManager(app, store())

    fun rootDisplayName(): String = store().displayName
}

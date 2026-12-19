package dev.likha.ide

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import dev.likha.core.workspace.WorkspaceManager
import dev.likha.core.workspace.WorkspacePaths

/** IDE shell: toolbar + four persistent tabs (Workspace, Editor, Terminal, AI/MCP). */
class MainActivity : BaseActivity() {

    private lateinit var bottomNav: BottomNavigationView
    private var currentTag: String = TAG_WORKSPACE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && CrashHandler.hasPending(this) && !intent.hasExtra(EXTRA_JUMP_FILE)) {
            startActivity(Intent(this, CrashActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        setupEdgeToEdge(findViewById(R.id.root))

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_settings) {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            } else {
                false
            }
        }

        bottomNav = findViewById(R.id.bottom_nav)
        bottomNav.setOnItemSelectedListener { item ->
            val tag = tagFor(item.itemId)
            if (tag != null) {
                showTab(tag)
                true
            } else {
                false
            }
        }

        if (savedInstanceState == null) {
            val workspace = WorkspaceFragment()
            val editor = EditorFragment()
            val terminal = TerminalFragment()
            val mcp = McpFragment()
            supportFragmentManager.beginTransaction()
                .add(R.id.fragment_container, workspace, TAG_WORKSPACE)
                .add(R.id.fragment_container, editor, TAG_EDITOR)
                .hide(editor)
                .add(R.id.fragment_container, terminal, TAG_TERMINAL)
                .hide(terminal)
                .add(R.id.fragment_container, mcp, TAG_MCP)
                .hide(mcp)
                .commitNow()
            currentTag = TAG_WORKSPACE
        } else {
            currentTag = savedInstanceState.getString(KEY_TAB, TAG_WORKSPACE)
        }
        bottomNav.selectedItemId = itemFor(currentTag)
        showTab(currentTag)
        handleJumpIntent(intent)
        if (savedInstanceState == null) {
            window.decorView.postDelayed({
                if (!isFinishing && !isDestroyed) UpdatePrompt.autoCheck(this)
            }, 1_600L)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_TAB, currentTag)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleJumpIntent(intent)
    }

    private fun tagFor(itemId: Int): String? = when (itemId) {
        R.id.nav_workspace -> TAG_WORKSPACE
        R.id.nav_editor -> TAG_EDITOR
        R.id.nav_terminal -> TAG_TERMINAL
        R.id.nav_mcp -> TAG_MCP
        else -> null
    }

    private fun itemFor(tag: String): Int = when (tag) {
        TAG_EDITOR -> R.id.nav_editor
        TAG_TERMINAL -> R.id.nav_terminal
        TAG_MCP -> R.id.nav_mcp
        else -> R.id.nav_workspace
    }

    private fun showTab(tag: String) {
        val fm = supportFragmentManager
        val tx = fm.beginTransaction()
        var changed = false
        for (candidate in ALL_TAGS) {
            val fragment = fm.findFragmentByTag(candidate) ?: continue
            if (candidate == tag) {
                if (fragment.isHidden) {
                    tx.show(fragment)
                    changed = true
                }
            } else if (!fragment.isHidden) {
                tx.hide(fragment)
                changed = true
            }
        }
        if (changed) tx.commitAllowingStateLoss()
        currentTag = tag
    }

    /** Switches to the editor tab and opens a workspace-relative file, optionally at a line. */
    fun openInEditor(workspacePath: String, line: Int? = null) {
        bottomNav.selectedItemId = R.id.nav_editor
        showTab(TAG_EDITOR)
        val editor = supportFragmentManager.findFragmentByTag(TAG_EDITOR) as? EditorFragment ?: return
        editor.openFile(workspacePath, line)
    }

    private fun handleJumpIntent(intent: Intent?) {
        val file = intent?.getStringExtra(EXTRA_JUMP_FILE) ?: return
        val line = intent.getIntExtra(EXTRA_JUMP_LINE, 1).coerceAtLeast(1)
        intent.removeExtra(EXTRA_JUMP_FILE)
        intent.removeExtra(EXTRA_JUMP_LINE)
        window.decorView.post {
            Thread({
                val store = WorkspaceManager.get(applicationContext).store()
                val match = runCatching {
                    val files = store.listRecursive("").filter { !it.isDirectory }
                    files.firstOrNull { it.path == file }
                        ?: files.firstOrNull { WorkspacePaths.isEditableText(it.path) && WorkspacePaths.fileName(it.path).equals(file, ignoreCase = true) }
                        ?: files.firstOrNull { WorkspacePaths.fileName(it.path).equals(file, ignoreCase = true) }
                }.getOrNull()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (match != null) {
                        openInEditor(match.path, line)
                    } else {
                        Toast.makeText(this, getString(R.string.crash_jump_failed, file), Toast.LENGTH_LONG).show()
                    }
                }
            }, "likha-jump").start()
        }
    }

    companion object {
        const val TAG_WORKSPACE = "tab_workspace"
        const val TAG_EDITOR = "tab_editor"
        const val TAG_TERMINAL = "tab_terminal"
        const val TAG_MCP = "tab_mcp"
        private val ALL_TAGS = listOf(TAG_WORKSPACE, TAG_EDITOR, TAG_TERMINAL, TAG_MCP)
        private const val KEY_TAB = "current_tab"
        const val EXTRA_JUMP_FILE = "likha.jump.file"
        const val EXTRA_JUMP_LINE = "likha.jump.line"
    }
}

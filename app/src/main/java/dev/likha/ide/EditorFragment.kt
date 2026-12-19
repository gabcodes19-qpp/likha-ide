package dev.likha.ide

import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.TextInputEditText
import dev.likha.core.editor.CodeEditorView
import dev.likha.core.editor.Snippets
import dev.likha.core.editor.SyntaxHighlighter
import dev.likha.core.lua.LayoutRenderer
import dev.likha.core.lua.Lua53Engine
import dev.likha.core.lua.LuaEngineRequest
import dev.likha.core.workspace.Project
import dev.likha.core.workspace.ProjectRepository
import dev.likha.core.workspace.WorkspaceException
import dev.likha.core.workspace.WorkspaceManager
import dev.likha.core.workspace.WorkspacePaths
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Multi-tab code editor for Lua, .aly layouts, XML and JSON: syntax colouring, line numbers,
 * undo/redo, find/replace, snippets, inline lint, live preview and one-tap project build.
 */
class EditorFragment : Fragment() {

    private data class Doc(val path: String, var content: String, var dirty: Boolean)
    private data class Match(val start: Int, val end: Int)
    private data class IssueState(val line: Int?, val text: String)
    private data class PreviewOutcome(val view: View?, val output: String)
    private data class SymbolKey(val label: String, val insert: String, val cursorBack: Int = 0)

    private val docs = ArrayList<Doc>()
    private val tabTitles = ArrayList<TextView>()
    private var currentIndex = -1
    private var rebuildingTabs = false
    private var findMatches: List<Match> = emptyList()
    private var findMatchIndex = -1
    private var previewVisible = false
    private var previewGeneration = 0
    private var lintGeneration = 0
    private var lintIssue: IssueState? = null
    private var previewError: IssueState? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lintRunnable: Runnable? = null
    private var previewRunnable: Runnable? = null
    private var io: ExecutorService? = null
    private var previewExecutor: ExecutorService? = null

    /** Set when a file is requested while this fragment has no view yet (after recreation). */
    private var pendingOpen: Pair<String, Int?>? = null

    @Volatile
    private var previewEngine: Lua53Engine? = null

    private lateinit var editor: CodeEditorView
    private lateinit var editorTabs: TabLayout
    private lateinit var editorStatus: TextView
    private lateinit var banner: TextView
    private lateinit var previewPanel: LinearLayout
    private lateinit var previewContainer: LinearLayout
    private lateinit var findPanel: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var replaceInput: EditText
    private lateinit var findCount: TextView

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        io = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "likha-editor-io").apply { isDaemon = true } }
        previewExecutor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "likha-preview").apply { isDaemon = true } }

        editor = view.findViewById(R.id.code_editor)
        editorTabs = view.findViewById(R.id.editor_tabs)
        editorStatus = view.findViewById(R.id.editor_status)
        banner = view.findViewById(R.id.editor_error_banner)
        previewPanel = view.findViewById(R.id.preview_panel)
        previewContainer = view.findViewById(R.id.preview_container)
        findPanel = view.findViewById(R.id.find_panel)
        findInput = view.findViewById(R.id.find_input)
        replaceInput = view.findViewById(R.id.replace_input)
        findCount = view.findViewById(R.id.find_count)

        wireActions(view)
        buildSymbolRow(view.findViewById(R.id.symbol_row))
        wireEditor()
        wireFind()

        editorTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                if (rebuildingTabs) return
                val position = tab.position
                if (position != currentIndex && position in docs.indices) {
                    currentIndex = position
                    loadCurrentDoc()
                }
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit

            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })

        if (docs.isEmpty()) {
            showEmptyEditor()
        } else {
            currentIndex = currentIndex.coerceIn(0, docs.size - 1)
            rebuildTabs()
            loadCurrentDoc()
        }
        applyFontSize()
        pendingOpen?.let { (path, line) ->
            pendingOpen = null
            openFile(path, line)
        }
    }

    override fun onResume() {
        super.onResume()
        if (view != null) applyFontSize()
    }

    override fun onDestroyView() {
        previewGeneration++
        lintGeneration++
        mainHandler.removeCallbacksAndMessages(null)
        lintRunnable = null
        previewRunnable = null
        // FragmentStateManager calls onDestroyView() even for hidden fragments whose view was
        // never created (for example during an activity relaunch), so guard every lateinit here.
        if (::editor.isInitialized) {
            editor.onTextChangedListener = null
            editor.onSelectionChangedListener = null
        }
        if (::editorTabs.isInitialized) {
            editorTabs.clearOnTabSelectedListeners()
        }
        previewEngine?.let { runCatching { it.close() } }
        previewEngine = null
        previewExecutor?.shutdownNow()
        previewExecutor = null
        io?.shutdownNow()
        io = null
        super.onDestroyView()
    }

    // ---- Wiring ----

    private fun wireActions(view: View) {
        view.findViewById<View>(R.id.btn_files).setOnClickListener { showFilesSheet() }
        view.findViewById<View>(R.id.btn_save).setOnClickListener { saveCurrent() }
        view.findViewById<View>(R.id.btn_undo).setOnClickListener {
            editor.undo()
            editor.requestFocus()
        }
        view.findViewById<View>(R.id.btn_redo).setOnClickListener {
            editor.redo()
            editor.requestFocus()
        }
        view.findViewById<View>(R.id.btn_find).setOnClickListener {
            if (findPanel.visibility == View.VISIBLE) {
                findPanel.visibility = View.GONE
                editor.requestFocus()
            } else {
                findPanel.visibility = View.VISIBLE
                computeMatches(resetIndex = true)
                findInput.requestFocus()
            }
        }
        view.findViewById<View>(R.id.btn_snippets).setOnClickListener { showSnippetsSheet() }
        view.findViewById<View>(R.id.btn_preview).setOnClickListener { togglePreview() }
        view.findViewById<View>(R.id.btn_project).setOnClickListener { showProjectSettings() }
        view.findViewById<View>(R.id.btn_preview_hide).setOnClickListener { hidePreview() }
        view.findViewById<View>(R.id.btn_preview_restart).setOnClickListener {
            if (!previewVisible) return@setOnClickListener
            previewContainer.removeAllViews()
            previewError = null
            refreshBanner()
            runPreview()
        }
        view.findViewById<View>(R.id.btn_find_prev).setOnClickListener { findNext(false) }
        view.findViewById<View>(R.id.btn_find_next).setOnClickListener { findNext(true) }
        view.findViewById<View>(R.id.btn_find_close).setOnClickListener {
            findPanel.visibility = View.GONE
            editor.requestFocus()
        }
        view.findViewById<View>(R.id.btn_replace).setOnClickListener { replaceCurrent() }
        view.findViewById<View>(R.id.btn_replace_all).setOnClickListener { replaceAll() }
    }

    private fun wireEditor() {
        editor.onTextChangedListener = { text ->
            if (currentIndex in docs.indices) {
                val doc = docs[currentIndex]
                doc.content = text
                if (!doc.dirty) {
                    doc.dirty = true
                    updateTabLabel(currentIndex)
                }
                updateStatus()
                if (findPanel.visibility == View.VISIBLE) computeMatches(resetIndex = true)
                scheduleLint()
                schedulePreview()
            }
        }
        editor.onSelectionChangedListener = { _, _ -> updateStatus() }
    }

    private fun wireFind() {
        findInput.doAfterTextChanged { computeMatches(resetIndex = true) }
        findInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                findNext(true)
                true
            } else {
                false
            }
        }
    }

    private fun buildSymbolRow(row: LinearLayout) {
        val ctx = context ?: return
        val keys = listOf(
            SymbolKey("  ", "  "),
            SymbolKey("(", "("),
            SymbolKey(")", ")"),
            SymbolKey("{", "{"),
            SymbolKey("}", "}"),
            SymbolKey("[", "["),
            SymbolKey("]", "]"),
            SymbolKey("\"\"", "\"\"", 1),
            SymbolKey("''", "''", 1),
            SymbolKey("=", "="),
            SymbolKey(",", ","),
            SymbolKey(".", "."),
            SymbolKey(":", ":"),
            SymbolKey(";", ";"),
            SymbolKey("+", "+"),
            SymbolKey("-", "-"),
            SymbolKey("*", "*"),
            SymbolKey("/", "/"),
            SymbolKey("%", "%"),
            SymbolKey("#", "#"),
            SymbolKey("~=", "~="),
            SymbolKey("==", "=="),
            SymbolKey("..", ".."),
            SymbolKey("and", "and "),
            SymbolKey("or", "or "),
            SymbolKey("not", "not "),
            SymbolKey("then", "then "),
            SymbolKey("end", "end"),
        )
        row.removeAllViews()
        for (key in keys) {
            val button = UiUtils.textButton(ctx)
            button.text = key.label
            button.isAllCaps = false
            button.textSize = 13f
            button.minWidth = 0
            button.minimumWidth = 0
            button.setInsetTop(0)
            button.setInsetBottom(0)
            button.setPadding(UiUtils.dp(ctx, 8), 0, UiUtils.dp(ctx, 8), 0)
            button.setOnClickListener {
                if (currentIndex !in docs.indices) return@setOnClickListener
                editor.requestFocus()
                editor.insertSnippet(key.insert, key.cursorBack)
            }
            row.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun applyFontSize() {
        if (view == null || !::editor.isInitialized) return
        editor.setFontSizeSp(AppPrefs(requireContext()).fontSp)
    }

    private fun themeColor(attr: Int, fallback: Int): Int =
        MaterialColors.getColor(requireContext(), attr, fallback)

    // ---- Opening and tabs ----

    /** Opens (or focuses) a workspace-relative file, optionally jumping to a 1-based line. */
    fun openFile(path: String, line: Int? = null) {
        val normalized = runCatching { WorkspacePaths.normalize(path) }.getOrNull() ?: return
        if (view == null || io == null) {
            pendingOpen = normalized to line
            return
        }
        val existing = docs.indexOfFirst { it.path == normalized }
        if (existing >= 0) {
            if (currentIndex != existing) {
                currentIndex = existing
                rebuildTabs()
                loadCurrentDoc(line)
            } else if (line != null && line > 0) {
                editor.jumpToLine(line)
            }
            return
        }
        val exec = io ?: return
        val anchor = view ?: return
        val appContext = requireContext().applicationContext
        exec.execute {
            val result = runCatching {
                if (!WorkspacePaths.isEditableText(normalized)) {
                    throw WorkspaceException("Unsupported file type")
                }
                WorkspaceManager.get(appContext).store().readText(normalized)
            }
            mainHandler.post {
                if (!isAdded || view !== anchor) return@post
                val text = result.getOrNull()
                if (text == null) {
                    val error = result.exceptionOrNull()
                    val reason = error?.message ?: error?.javaClass?.simpleName ?: "not found"
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.editor_open_failed, normalized, reason),
                        Toast.LENGTH_LONG,
                    ).show()
                    return@post
                }
                val again = docs.indexOfFirst { it.path == normalized }
                if (again >= 0) {
                    currentIndex = again
                } else {
                    docs.add(Doc(normalized, text, dirty = false))
                    currentIndex = docs.size - 1
                }
                rebuildTabs()
                loadCurrentDoc(line)
            }
        }
    }

    private fun loadCurrentDoc(line: Int? = null) {
        if (currentIndex !in docs.indices) {
            showEmptyEditor()
            return
        }
        val doc = docs[currentIndex]
        editor.isEnabled = true
        editor.hint = null
        editor.setTextSilently(doc.content, 0, 0)
        editor.resetHistory()
        editor.setLanguage(SyntaxHighlighter.Language.fromFileName(doc.path).id)
        lintIssue = null
        previewError = null
        findMatches = emptyList()
        if (findPanel.visibility == View.VISIBLE) computeMatches(resetIndex = true)
        if (line != null && line > 0) {
            editor.jumpToLine(line)
        } else {
            editor.setSelection(0)
        }
        updateStatus()
        scheduleLint()
        if (previewVisible) {
            val ext = WorkspacePaths.extension(doc.path)
            if (ext == "lua" || ext == "aly") {
                refreshBanner()
                schedulePreview(immediate = true)
            } else {
                hidePreview()
            }
        } else {
            refreshBanner()
        }
    }

    private fun showEmptyEditor() {
        currentIndex = -1
        editor.hint = getString(R.string.editor_open_file)
        editor.setTextSilently("", 0, 0)
        editor.resetHistory()
        editor.isEnabled = false
        lintIssue = null
        previewError = null
        if (previewVisible) hidePreview()
        refreshBanner()
        editorStatus.text = getString(R.string.editor_open_file)
        rebuildTabs()
    }

    private fun tabTitle(doc: Doc): String {
        val name = WorkspacePaths.fileName(doc.path)
        return if (doc.dirty) getString(R.string.editor_tab_dirty, name) else name
    }

    private fun rebuildTabs() {
        val ctx = context ?: return
        rebuildingTabs = true
        editorTabs.removeAllViews()
        tabTitles.clear()
        editorTabs.visibility = if (docs.isEmpty()) View.GONE else View.VISIBLE
        val titleColor = themeColor(com.google.android.material.R.attr.colorOnSurface, 0xFF171D1B.toInt())
        val iconColor = themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF3F4945.toInt())
        for ((index, doc) in docs.withIndex()) {
            val tab = editorTabs.newTab()
            val container = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(UiUtils.dp(ctx, 6), 0, UiUtils.dp(ctx, 2), 0)
            }
            val title = TextView(ctx).apply {
                text = tabTitle(doc)
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                maxWidth = UiUtils.dp(ctx, 150)
                setTextColor(titleColor)
            }
            val close = ImageView(ctx).apply {
                setImageResource(R.drawable.ic_close)
                imageTintList = ColorStateList.valueOf(iconColor)
                contentDescription = getString(R.string.editor_tab_close)
                setPadding(UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 6), UiUtils.dp(ctx, 6))
                setOnClickListener { closeDoc(index) }
            }
            container.addView(title)
            container.addView(close, LinearLayout.LayoutParams(UiUtils.dp(ctx, 28), UiUtils.dp(ctx, 28)))
            tab.customView = container
            editorTabs.addTab(tab, index == currentIndex)
            tabTitles.add(title)
        }
        if (currentIndex in 0 until editorTabs.tabCount) {
            editorTabs.getTabAt(currentIndex)?.select()
        }
        rebuildingTabs = false
    }

    private fun updateTabLabel(index: Int) {
        val doc = docs.getOrNull(index) ?: return
        tabTitles.getOrNull(index)?.text = tabTitle(doc)
    }

    private fun closeDoc(index: Int) {
        if (index !in docs.indices) return
        val doc = docs[index]
        if (!doc.dirty) {
            removeDoc(index)
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.editor_unsaved_title)
            .setMessage(getString(R.string.editor_unsaved_body, WorkspacePaths.fileName(doc.path)))
            .setPositiveButton(R.string.editor_discard) { _, _ -> removeDoc(index) }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun removeDoc(index: Int) {
        if (index !in docs.indices) return
        docs.removeAt(index)
        if (docs.isEmpty()) {
            currentIndex = -1
            rebuildTabs()
            showEmptyEditor()
            return
        }
        currentIndex = index.coerceAtMost(docs.size - 1)
        rebuildTabs()
        loadCurrentDoc()
    }

    // ---- Status, save ----

    private fun updateStatus() {
        if (view == null || !::editorStatus.isInitialized) return
        val doc = docs.getOrNull(currentIndex)
        if (doc == null) {
            editorStatus.text = getString(R.string.editor_open_file)
            return
        }
        val stateText = getString(if (doc.dirty) R.string.editor_unsaved else R.string.editor_saved_indicator)
        val content = editor.text?.length ?: 0
        val pos = editor.selectionStart.coerceIn(0, content)
        val layout = editor.layout
        val line: Int
        val column: Int
        if (layout != null && layout.lineCount > 0) {
            val lineIndex = layout.getLineForOffset(pos).coerceIn(0, layout.lineCount - 1)
            line = lineIndex + 1
            column = (pos - layout.getLineStart(lineIndex)).coerceAtLeast(0) + 1
        } else {
            line = 1
            column = pos + 1
        }
        editorStatus.text = getString(R.string.editor_status_line, doc.path, stateText, line, column)
    }

    private fun saveCurrent(showToast: Boolean = true, onSaved: (() -> Unit)? = null) {
        if (currentIndex !in docs.indices) return
        val doc = docs[currentIndex]
        val content = editor.text?.toString() ?: doc.content
        doc.content = content
        val exec = io ?: return
        val anchor = view ?: return
        val appContext = requireContext().applicationContext
        exec.execute {
            val result = runCatching {
                val manager = WorkspaceManager.get(appContext)
                val store = manager.store()
                val path = WorkspacePaths.normalize(doc.path)
                if (store.exists(path)) {
                    runCatching { manager.snapshots().snapshotForPath(store, path, "editor-save") }
                }
                store.writeText(path, content)
            }
            mainHandler.post {
                if (!isAdded || view !== anchor) return@post
                val error = result.exceptionOrNull()
                if (error != null) {
                    val reason = error.message ?: error.javaClass.simpleName
                    Toast.makeText(requireContext(), getString(R.string.editor_save_failed, reason), Toast.LENGTH_LONG).show()
                    return@post
                }
                val latest = if (docs.getOrNull(currentIndex) === doc) editor.text?.toString() ?: content else doc.content
                if (latest == content) {
                    doc.dirty = false
                    doc.content = content
                }
                val index = docs.indexOf(doc)
                if (index >= 0) updateTabLabel(index)
                updateStatus()
                if (showToast) {
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.editor_saved, WorkspacePaths.fileName(doc.path)),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                onSaved?.invoke()
            }
        }
    }

    // ---- Lint and preview banner ----

    private fun scheduleLint() {
        lintRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            lintRunnable = null
            runLint()
        }
        lintRunnable = runnable
        mainHandler.postDelayed(runnable, 450L)
    }

    private fun runLint() {
        val index = currentIndex
        val doc = docs.getOrNull(index) ?: return
        val exec = io ?: return
        val anchor = view ?: return
        val appContext = requireContext().applicationContext
        val generation = ++lintGeneration
        val content = doc.content
        exec.execute {
            val issues = runCatching { CodeLint.check(appContext, content, doc.path) }.getOrDefault(emptyList())
            mainHandler.post {
                if (!isAdded || view !== anchor || generation != lintGeneration) return@post
                if (docs.getOrNull(currentIndex) !== doc) return@post
                val first = issues.firstOrNull()
                lintIssue = first?.let { IssueState(it.line, it.message) }
                refreshBanner()
            }
        }
    }

    private fun refreshBanner() {
        if (view == null || !::banner.isInitialized) return
        val state = lintIssue ?: previewError
        if (state == null) {
            editor.setErrorLine(null)
            banner.visibility = View.GONE
            return
        }
        val text = if (state.line != null) {
            getString(R.string.editor_lint_error_line, state.line, state.text)
        } else {
            state.text
        }
        banner.text = text
        banner.visibility = View.VISIBLE
        editor.setErrorLine(state.line)
    }

    // ---- Live preview ----

    private fun togglePreview() {
        if (previewVisible) {
            hidePreview()
            return
        }
        val doc = docs.getOrNull(currentIndex)
        if (doc == null) {
            Toast.makeText(requireContext(), R.string.editor_open_file, Toast.LENGTH_SHORT).show()
            return
        }
        val ext = WorkspacePaths.extension(doc.path)
        if (ext != "lua" && ext != "aly") {
            Toast.makeText(requireContext(), R.string.editor_preview_unsupported, Toast.LENGTH_SHORT).show()
            return
        }
        previewVisible = true
        previewPanel.visibility = View.VISIBLE
        previewError = null
        previewContainer.removeAllViews()
        refreshBanner()
        runPreview()
    }

    private fun hidePreview() {
        previewVisible = false
        previewGeneration++
        previewRunnable?.let { mainHandler.removeCallbacks(it) }
        previewRunnable = null
        if (::previewPanel.isInitialized) {
            previewPanel.visibility = View.GONE
            previewContainer.removeAllViews()
        }
        previewError = null
        refreshBanner()
    }

    private fun schedulePreview(immediate: Boolean = false) {
        if (!previewVisible) return
        previewRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            previewRunnable = null
            runPreview()
        }
        previewRunnable = runnable
        mainHandler.postDelayed(runnable, if (immediate) 60L else 1200L)
    }

    private fun runPreview() {
        if (!previewVisible) return
        val index = currentIndex
        if (index !in docs.indices) return
        val doc = docs[index]
        val ext = WorkspacePaths.extension(doc.path)
        if (ext != "lua" && ext != "aly") {
            hidePreview()
            return
        }
        val exec = previewExecutor ?: return
        val anchor = view ?: return
        val hostActivity = activity ?: return
        val code = editor.text?.toString() ?: doc.content
        val generation = ++previewGeneration
        exec.execute {
            val result = runCatching {
                previewEngine?.let { runCatching { it.close() } }
                previewEngine = null
                if (ext == "aly") {
                    PreviewOutcome(LayoutRenderer.renderAly(hostActivity, code), "")
                } else {
                    val engine = Lua53Engine(LuaEngineRequest(context = hostActivity, installLayoutBridge = true))
                    previewEngine = engine
                    try {
                        engine.open()
                        val luaResult = engine.evalScript(code, "@" + WorkspacePaths.fileName(doc.path))
                        if (!luaResult.success) throw WorkspaceException(luaResult.error ?: "Lua error")
                        PreviewOutcome(engine.takeCapturedView(), luaResult.output)
                    } finally {
                        runCatching { engine.close() }
                        if (previewEngine === engine) previewEngine = null
                    }
                }
            }
            mainHandler.post {
                if (!isAdded || view !== anchor || generation != previewGeneration) return@post
                val outcome = result.getOrNull()
                if (outcome != null) {
                    showPreviewOutcome(outcome)
                } else {
                    val error = result.exceptionOrNull()
                    showPreviewError(error?.message ?: error?.javaClass?.simpleName ?: "error")
                }
            }
        }
    }

    private fun showPreviewOutcome(outcome: PreviewOutcome) {
        previewError = null
        refreshBanner()
        previewContainer.removeAllViews()
        val ctx = requireContext()
        val hasOutput = outcome.output.isNotBlank()
        val rendered = outcome.view
        if (rendered == null) {
            val message = TextView(ctx).apply {
                text = getString(R.string.editor_preview_no_ui)
                textSize = 13f
                setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF3F4945.toInt()))
                setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 8))
            }
            previewContainer.addView(message, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        } else {
            (rendered.parent as? ViewGroup)?.removeView(rendered)
            val params = if (hasOutput) {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            } else {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            previewContainer.addView(rendered, params)
        }
        if (hasOutput) {
            val outputView = TextView(ctx).apply {
                text = getString(R.string.editor_preview_output_value, getString(R.string.editor_preview_output), outcome.output.trim())
                textSize = 11f
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF3F4945.toInt()))
                setPadding(UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 8), UiUtils.dp(ctx, 4))
            }
            previewContainer.addView(outputView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun showPreviewError(raw: String) {
        val first = raw.lineSequence().firstOrNull()?.trim().orEmpty().ifEmpty { "error" }
        val match = Regex(""":(\d+):""").find(raw)
        val line = match?.groupValues?.get(1)?.toIntOrNull()
        previewError = if (line != null) {
            IssueState(line, getString(R.string.editor_preview_error, line, first))
        } else {
            IssueState(null, getString(R.string.editor_preview_error_noline, first))
        }
        refreshBanner()
    }

    // ---- Find and replace ----

    private fun computeMatches(resetIndex: Boolean) {
        val query = findInput.text?.toString().orEmpty()
        val content = editor.text?.toString().orEmpty()
        val matches = ArrayList<Match>()
        if (query.isNotEmpty() && currentIndex in docs.indices) {
            var from = 0
            while (from <= content.length - query.length) {
                val at = content.indexOf(query, from, ignoreCase = true)
                if (at < 0) break
                matches.add(Match(at, at + query.length))
                from = at + query.length.coerceAtLeast(1)
            }
        }
        findMatches = matches
        findMatchIndex = when {
            matches.isEmpty() -> -1
            resetIndex || findMatchIndex !in matches.indices -> 0
            else -> findMatchIndex.coerceIn(0, matches.size - 1)
        }
        updateFindCount()
    }

    private fun updateFindCount() {
        val query = findInput.text?.toString().orEmpty()
        findCount.text = when {
            query.isEmpty() -> ""
            findMatches.isEmpty() -> getString(R.string.editor_find_none)
            else -> getString(R.string.editor_find_count, findMatchIndex + 1, findMatches.size)
        }
    }

    private fun findNext(forward: Boolean) {
        if (findInput.text?.toString().orEmpty().isEmpty()) return
        if (findMatches.isEmpty()) {
            computeMatches(resetIndex = true)
            if (findMatches.isEmpty()) {
                updateFindCount()
                return
            }
        } else if (findMatchIndex !in findMatches.indices) {
            computeMatches(resetIndex = true)
        }
        val size = findMatches.size
        if (size == 0) return
        val next = if (forward) (findMatchIndex + 1) % size else (findMatchIndex - 1 + size) % size
        findMatchIndex = next
        updateFindCount()
        val match = findMatches[next]
        editor.requestFocus()
        val length = editor.text?.length ?: 0
        editor.setSelection(match.start.coerceIn(0, length), match.end.coerceIn(0, length))
        editor.bringPointIntoView(match.start.coerceIn(0, length))
    }

    private fun replaceCurrent() {
        val query = findInput.text?.toString().orEmpty()
        if (query.isEmpty() || currentIndex !in docs.indices) return
        val replacement = replaceInput.text?.toString().orEmpty()
        val editable = editor.text ?: return
        val content = editable.toString()
        val length = content.length
        val start = minOf(editor.selectionStart, editor.selectionEnd).coerceIn(0, length)
        val end = maxOf(editor.selectionStart, editor.selectionEnd).coerceIn(0, length)
        if (end - start == query.length && content.regionMatches(start, query, 0, query.length, ignoreCase = true)) {
            editable.replace(start, end, replacement)
        }
        computeMatches(resetIndex = true)
        findNext(true)
    }

    private fun replaceAll() {
        val query = findInput.text?.toString().orEmpty()
        if (query.isEmpty() || currentIndex !in docs.indices) return
        val replacement = replaceInput.text?.toString().orEmpty()
        val editable = editor.text ?: return
        val content = editable.toString()
        val builder = StringBuilder(content.length)
        var from = 0
        var count = 0
        while (from <= content.length - query.length) {
            val at = content.indexOf(query, from, ignoreCase = true)
            if (at < 0) break
            builder.append(content, from, at)
            builder.append(replacement)
            from = at + query.length
            count++
        }
        builder.append(content, from, content.length)
        if (count > 0) {
            editable.replace(0, editable.length, builder.toString())
        }
        computeMatches(resetIndex = true)
        val message = if (count > 0) {
            getString(R.string.editor_replaced, count)
        } else {
            getString(R.string.editor_replace_none)
        }
        Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
    }

    // ---- Files sheet ----

    private fun showFilesSheet() {
        val ctx = context ?: return
        val sheet = BottomSheetDialog(ctx)
        val content = LayoutInflater.from(ctx).inflate(R.layout.sheet_files, null)
        sheet.setContentView(content)
        val list = content.findViewById<LinearLayout>(R.id.sheet_list)
        val loading = TextView(ctx).apply {
            text = getString(R.string.loading)
            textSize = 13f
            setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF3F4945.toInt()))
            setPadding(0, UiUtils.dp(ctx, 8), 0, UiUtils.dp(ctx, 8))
        }
        list.addView(loading)
        sheet.show()

        val exec = io ?: return
        val anchor = view ?: return
        val appContext = ctx.applicationContext
        exec.execute {
            val result = runCatching {
                WorkspaceManager.get(appContext).store().listRecursive("")
                    .filter { !it.isDirectory && WorkspacePaths.isEditableText(it.path) }
                    .map { it.path }
                    .sorted()
            }
            mainHandler.post {
                if (!isAdded || view !== anchor) return@post
                list.removeAllViews()
                val files = result.getOrDefault(emptyList())
                if (files.isEmpty()) {
                    val empty = TextView(ctx).apply {
                        text = getString(R.string.editor_no_files)
                        textSize = 13f
                        setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF3F4945.toInt()))
                        setPadding(0, UiUtils.dp(ctx, 8), 0, UiUtils.dp(ctx, 8))
                    }
                    list.addView(empty)
                    return@post
                }
                for (path in files) {
                    val button = UiUtils.textButton(ctx)
                    button.text = path
                    button.isAllCaps = false
                    button.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    button.textSize = 13f
                    button.minWidth = 0
                    button.minimumWidth = 0
                    button.setInsetTop(0)
                    button.setInsetBottom(0)
                    button.setOnClickListener {
                        sheet.dismiss()
                        openFile(path)
                    }
                    list.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            }
        }
    }

    // ---- Snippets sheet ----

    private fun snippetTitleRes(key: String): Int = when (key) {
        "snippet_card" -> R.string.snippet_card
        "snippet_bottom_sheet" -> R.string.snippet_bottom_sheet
        "snippet_top_app_bar" -> R.string.snippet_top_app_bar
        "snippet_recycler_view" -> R.string.snippet_recycler_view
        "snippet_http_client" -> R.string.snippet_http_client
        "snippet_shared_prefs" -> R.string.snippet_shared_prefs
        else -> R.string.editor_action_snippets
    }

    private fun snippetDescRes(key: String): Int = when (key) {
        "snippet_card_desc" -> R.string.snippet_card_desc
        "snippet_bottom_sheet_desc" -> R.string.snippet_bottom_sheet_desc
        "snippet_top_app_bar_desc" -> R.string.snippet_top_app_bar_desc
        "snippet_recycler_view_desc" -> R.string.snippet_recycler_view_desc
        "snippet_http_client_desc" -> R.string.snippet_http_client_desc
        "snippet_shared_prefs_desc" -> R.string.snippet_shared_prefs_desc
        else -> R.string.editor_action_snippets
    }

    private fun showSnippetsSheet() {
        val ctx = context ?: return
        if (currentIndex !in docs.indices) {
            Toast.makeText(ctx, R.string.editor_open_file, Toast.LENGTH_SHORT).show()
            return
        }
        val sheet = BottomSheetDialog(ctx)
        val scroll = ScrollView(ctx)
        val list = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiUtils.dp(ctx, 16), UiUtils.dp(ctx, 16), UiUtils.dp(ctx, 16), UiUtils.dp(ctx, 16))
        }
        scroll.addView(list)
        sheet.setContentView(scroll)

        val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface, 0xFF171D1B.toInt())
        val onSurfaceVariant = themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF3F4945.toInt())
        val heading = TextView(ctx).apply {
            text = getString(R.string.editor_snippets_title)
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(onSurface)
            setPadding(0, 0, 0, UiUtils.dp(ctx, 8))
        }
        list.addView(heading)

        val rippleAttr = TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, rippleAttr, true)

        for (snippet in Snippets.all) {
            val titleRes = snippetTitleRes(snippet.titleKey)
            val descRes = snippetDescRes(snippet.descriptionKey)
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 10), UiUtils.dp(ctx, 4), UiUtils.dp(ctx, 10))
                isClickable = true
                isFocusable = true
                if (rippleAttr.resourceId != 0) setBackgroundResource(rippleAttr.resourceId)
                setOnClickListener {
                    editor.requestFocus()
                    editor.insertSnippet(snippet.code)
                    sheet.dismiss()
                    Toast.makeText(
                        ctx,
                        getString(R.string.editor_snippet_inserted, ctx.getString(titleRes)),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            val title = TextView(ctx).apply {
                text = ctx.getString(titleRes)
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(onSurface)
            }
            val desc = TextView(ctx).apply {
                text = ctx.getString(descRes)
                textSize = 12f
                setTextColor(onSurfaceVariant)
            }
            row.addView(title)
            row.addView(desc)
            list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        sheet.show()
    }

    // ---- Project settings and build ----

    private fun showProjectSettings() {
        val doc = docs.getOrNull(currentIndex)
        if (doc == null) {
            Toast.makeText(requireContext(), R.string.editor_project_missing, Toast.LENGTH_SHORT).show()
            return
        }
        val projectId = doc.path.substringBefore('/')
        val exec = io ?: return
        val anchor = view ?: return
        val appContext = requireContext().applicationContext
        exec.execute {
            val project = runCatching { ProjectRepository(WorkspaceManager.get(appContext).store()).read(projectId) }.getOrNull()
            mainHandler.post {
                if (!isAdded || view !== anchor) return@post
                if (project == null) {
                    Toast.makeText(requireContext(), R.string.editor_project_missing, Toast.LENGTH_SHORT).show()
                } else {
                    showProjectDialog(project)
                }
            }
        }
    }

    private fun showProjectDialog(project: Project) {
        val ctx = context ?: return
        val content = LayoutInflater.from(ctx).inflate(R.layout.dialog_project_settings, null)
        val nameInput = content.findViewById<TextInputEditText>(R.id.ps_name)
        val packageInput = content.findViewById<TextInputEditText>(R.id.ps_package)
        val versionInput = content.findViewById<TextInputEditText>(R.id.ps_version)
        val entryInput = content.findViewById<TextInputEditText>(R.id.ps_entry)
        nameInput.setText(project.name)
        packageInput.setText(project.packageName)
        versionInput.setText(project.version)
        entryInput.setText(project.entry)

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.editor_project_settings)
            .setView(content)
            .setPositiveButton(R.string.action_save, null)
            .setNeutralButton(R.string.editor_project_build, null)
            .setNegativeButton(R.string.action_cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val updated = validateProject(project, nameInput, packageInput, versionInput, entryInput) ?: return@setOnClickListener
                saveProject(updated) { dialog.dismiss() }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val updated = validateProject(project, nameInput, packageInput, versionInput, entryInput) ?: return@setOnClickListener
                if (docs.getOrNull(currentIndex)?.dirty == true) {
                    Toast.makeText(ctx, R.string.editor_save_first, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                saveProject(updated, showToast = false) {
                    BuildController.show(ctx, updated.id)
                }
            }
        }
        dialog.show()
    }

    private fun validateProject(
        project: Project,
        nameInput: TextInputEditText,
        packageInput: TextInputEditText,
        versionInput: TextInputEditText,
        entryInput: TextInputEditText,
    ): Project? {
        val name = nameInput.text?.toString()?.trim().orEmpty()
        val packageName = packageInput.text?.toString()?.trim().orEmpty()
        val version = versionInput.text?.toString()?.trim().orEmpty().ifEmpty { "1.0.0" }
        val entry = runCatching { WorkspacePaths.normalize(entryInput.text?.toString()?.trim().orEmpty()) }.getOrDefault("")
        var valid = true
        if (name.isEmpty()) {
            nameInput.error = getString(R.string.editor_project_name_required)
            valid = false
        }
        if (!PACKAGE_PATTERN.matches(packageName)) {
            packageInput.error = getString(R.string.editor_project_invalid_package)
            valid = false
        }
        if (entry.isEmpty() || !WorkspacePaths.isEditableText(entry)) {
            entryInput.error = getString(R.string.editor_project_invalid_entry)
            valid = false
        }
        if (!valid) return null
        return project.copy(name = name, packageName = packageName, version = version, entry = entry)
    }

    private fun saveProject(project: Project, showToast: Boolean = true, onDone: (() -> Unit)? = null) {
        val exec = io ?: return
        val anchor = view ?: return
        val appContext = requireContext().applicationContext
        exec.execute {
            val result = runCatching { ProjectRepository(WorkspaceManager.get(appContext).store()).save(project) }
            mainHandler.post {
                if (!isAdded || view !== anchor) return@post
                val error = result.exceptionOrNull()
                if (error != null) {
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.generic_error, error.message ?: error.javaClass.simpleName),
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    if (showToast) Toast.makeText(requireContext(), R.string.editor_project_saved, Toast.LENGTH_SHORT).show()
                    onDone?.invoke()
                }
            }
        }
    }

    companion object {
        private val PACKAGE_PATTERN = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
    }
}

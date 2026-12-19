package dev.likha.ide

import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.tabs.TabLayout
import dev.likha.core.terminal.AnsiParser
import dev.likha.core.terminal.LogcatEntry
import dev.likha.core.terminal.LogcatFilter
import dev.likha.core.terminal.LogcatSession
import dev.likha.core.terminal.LuaReplSession
import dev.likha.core.terminal.ShellSession
import dev.likha.core.workspace.WorkspaceManager
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Terminal tab with three modes: a persistent Lua 5.3 REPL, an embedded `/system/bin/sh`
 * session (ANSI colours, cwd tracking, raw Ctrl-C/ESC/TAB/arrow keys) and a live logcat viewer
 * with PID, tag, minimum-level and text filters.
 */
class TerminalFragment : Fragment() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var worker: ExecutorService? = null
    private var appContext: Context? = null

    private var mode = MODE_LUA
    private var pendingFlush = false
    private var historyIndex = -1
    private var logcatGeneration = 0
    private var logcatStarted = false

    @Volatile
    private var luaSession: LuaReplSession? = null

    @Volatile
    private var shellSession: ShellSession? = null

    @Volatile
    private var logcatSession: LogcatSession? = null

    private val luaLines = ArrayList<String>()
    private val shellLines = ArrayList<String>()
    private val logcatLines = ArrayList<LogcatEntry>()
    private val luaHistory = ArrayList<String>()
    private val shellHistory = ArrayList<String>()

    private val flushRunnable = Runnable {
        pendingFlush = false
        flushOutput()
    }

    private lateinit var tabs: TabLayout
    private lateinit var output: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var shellCwd: TextView
    private lateinit var logcatFilterPanel: LinearLayout
    private lateinit var logcatPid: EditText
    private lateinit var logcatTag: EditText
    private lateinit var logcatLevel: EditText
    private lateinit var logcatSearch: EditText
    private lateinit var btnLogcatToggle: MaterialButton
    private lateinit var btnLogcatApply: MaterialButton
    private lateinit var btnReset: ImageButton
    private lateinit var btnSend: ImageButton

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        appContext = requireContext().applicationContext
        worker = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "likha-terminal").apply { isDaemon = true } }

        tabs = view.findViewById(R.id.terminal_tabs)
        output = view.findViewById(R.id.terminal_output)
        scroll = view.findViewById(R.id.terminal_scroll)
        input = view.findViewById(R.id.terminal_input)
        shellCwd = view.findViewById(R.id.shell_cwd)
        logcatFilterPanel = view.findViewById(R.id.logcat_filter)
        logcatPid = view.findViewById(R.id.logcat_pid)
        logcatTag = view.findViewById(R.id.logcat_tag)
        logcatLevel = view.findViewById(R.id.logcat_level)
        logcatSearch = view.findViewById(R.id.logcat_search)
        btnLogcatToggle = view.findViewById(R.id.btn_logcat_toggle)
        btnLogcatApply = view.findViewById(R.id.btn_logcat_apply)
        btnReset = view.findViewById(R.id.btn_terminal_reset)
        btnSend = view.findViewById(R.id.btn_terminal_send)

        btnSend.setOnClickListener { sendCurrent() }
        btnReset.setOnClickListener { resetSession() }
        btnLogcatToggle.setOnClickListener { toggleLogcat() }
        btnLogcatApply.setOnClickListener { applyLogcatFilter() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                sendCurrent()
                true
            } else {
                false
            }
        }

        buildShellKeys(view.findViewById(R.id.shell_keys_row))

        tabs.addTab(tabs.newTab().setText(R.string.terminal_mode_lua))
        tabs.addTab(tabs.newTab().setText(R.string.terminal_mode_shell))
        tabs.addTab(tabs.newTab().setText(R.string.terminal_mode_logcat))
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                switchMode(tab.position)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit

            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })

        luaLines.add(getString(R.string.terminal_history_hint))
        tabs.getTabAt(MODE_LUA)?.select()
        mode = MODE_LUA
        updateModeUi()
        flushOutput()
    }

    override fun onDestroyView() {
        mainHandler.removeCallbacksAndMessages(null)
        pendingFlush = false
        logcatGeneration++
        val executor = worker
        worker = null
        if (executor != null) {
            runCatching {
                executor.execute {
                    runCatching { luaSession?.close() }
                    luaSession = null
                    runCatching { shellSession?.stop() }
                    shellSession = null
                    runCatching { logcatSession?.stop() }
                    logcatSession = null
                }
            }
            executor.shutdown()
        }
        logcatStarted = false
        super.onDestroyView()
    }

    // ---- Mode handling ----

    private fun switchMode(newMode: Int) {
        if (newMode == mode) return
        val previous = mode
        mode = newMode
        historyIndex = -1
        if (previous == MODE_LOGCAT && newMode != MODE_LOGCAT) {
            stopLogcat(announce = false)
        }
        updateModeUi()
        flushOutput()
    }

    private fun updateModeUi() {
        if (view == null || !::input.isInitialized) return
        logcatFilterPanel.visibility = if (mode == MODE_LOGCAT) View.VISIBLE else View.GONE
        shellCwd.visibility = if (mode == MODE_SHELL) View.VISIBLE else View.GONE
        val showInput = mode != MODE_LOGCAT
        input.visibility = if (showInput) View.VISIBLE else View.GONE
        btnSend.visibility = if (showInput) View.VISIBLE else View.GONE
        btnReset.visibility = if (showInput) View.VISIBLE else View.GONE
        when (mode) {
            MODE_LUA -> {
                input.hint = getString(R.string.terminal_input_hint_lua)
                shellCwd.text = ""
            }
            MODE_SHELL -> {
                input.hint = getString(R.string.terminal_input_hint_shell)
                val runningCwd = shellSession?.cwd ?: appContext?.let { WorkspaceManager.get(it).baseWorkspaceDir.absolutePath }.orEmpty()
                shellCwd.text = getString(R.string.terminal_shell_cwd, runningCwd)
            }
        }
    }

    private fun buildShellKeys(row: LinearLayout) {
        val ctx = context ?: return
        val labels = listOf("TAB", "CTRL", "ESC", "↑", "↓", "←", "→", "|", "/", "-", "CLEAR")
        row.removeAllViews()
        for (label in labels) {
            val button = UiUtils.textButton(ctx)
            button.text = label
            button.isAllCaps = false
            button.textSize = 12f
            button.minWidth = 0
            button.minimumWidth = 0
            button.setInsetTop(0)
            button.setInsetBottom(0)
            button.setPadding(UiUtils.dp(ctx, 9), 0, UiUtils.dp(ctx, 9), 0)
            button.setOnClickListener { handleKey(label) }
            row.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun handleKey(label: String) {
        when (label) {
            "CLEAR" -> clearCurrentOutput()
            "TAB" -> if (mode == MODE_SHELL) sendRawKey("\t") else if (mode == MODE_LUA) insertIntoInput("  ")
            "CTRL" -> if (mode == MODE_SHELL) {
                sendRawKey("\u0003\n")
                Toast.makeText(requireContext(), R.string.terminal_ctrl_sent, Toast.LENGTH_SHORT).show()
            }
            "ESC" -> if (mode == MODE_SHELL) sendRawKey("\u001b")
            "↑" -> if (mode == MODE_SHELL) sendRawKey("\u001b[A") else historyMove(-1)
            "↓" -> if (mode == MODE_SHELL) sendRawKey("\u001b[B") else historyMove(1)
            "←" -> if (mode == MODE_SHELL) sendRawKey("\u001b[D")
            "→" -> if (mode == MODE_SHELL) sendRawKey("\u001b[C")
            "|", "/", "-" -> insertIntoInput(label)
        }
    }

    private fun insertIntoInput(text: String) {
        if (mode == MODE_LOGCAT) return
        val editable = input.text ?: return
        val length = editable.length
        val start = minOf(input.selectionStart, input.selectionEnd).coerceIn(0, length)
        val end = maxOf(input.selectionStart, input.selectionEnd).coerceIn(0, length)
        editable.replace(start, end, text)
        input.setSelection((start + text.length).coerceIn(0, editable.length))
        input.requestFocus()
    }

    private fun sendRawKey(raw: String) {
        val executor = worker ?: return
        executor.execute {
            val session = ensureShellSession()
            if (!session.isRunning) session.start()
            session.sendInput(raw)
        }
    }

    private fun addHistory(list: ArrayList<String>, command: String) {
        if (list.lastOrNull() != command) list.add(command)
        while (list.size > 120) list.removeAt(0)
        historyIndex = -1
    }

    private fun historyMove(direction: Int) {
        val list = when (mode) {
            MODE_LUA -> luaHistory
            MODE_SHELL -> shellHistory
            else -> return
        }
        if (list.isEmpty()) return
        if (historyIndex == -1 || historyIndex > list.size) historyIndex = list.size
        val next = (historyIndex + direction).coerceIn(0, list.size)
        historyIndex = if (next == list.size) -1 else next
        input.setText(if (historyIndex == -1) "" else list[historyIndex])
        input.setSelection(input.length())
    }

    private fun clearCurrentOutput() {
        when (mode) {
            MODE_LUA -> luaLines.clear()
            MODE_SHELL -> shellLines.clear()
            MODE_LOGCAT -> logcatLines.clear()
        }
        flushOutput()
    }

    // ---- Input dispatch ----

    private fun sendCurrent() {
        val command = input.text?.toString()?.trim().orEmpty()
        if (command.isEmpty()) return
        val executor = worker ?: return
        val anchor = view ?: return
        when (mode) {
            MODE_LUA -> {
                addHistory(luaHistory, command)
                input.setText("")
                appendLine(MODE_LUA, "> $command")
                executor.execute {
                    val result = try {
                        ensureLuaSession().eval(command)
                    } catch (t: Throwable) {
                        appendLine(MODE_LUA, getString(R.string.terminal_lua_error, t.message ?: t.javaClass.simpleName))
                        return@execute
                    }
                    if (result.success) {
                        if (result.values.isNotEmpty()) {
                            appendLine(MODE_LUA, getString(R.string.terminal_lua_value, result.values.joinToString("\t")))
                        }
                    } else {
                        appendLine(MODE_LUA, getString(R.string.terminal_lua_error, result.error ?: "error"))
                    }
                }
            }
            MODE_SHELL -> {
                addHistory(shellHistory, command)
                input.setText("")
                appendLine(MODE_SHELL, "$ $command")
                executor.execute {
                    val session = ensureShellSession()
                    if (!session.isRunning) session.start()
                    session.run(command)
                }
            }
        }
    }

    private fun resetSession() {
        val executor = worker ?: return
        when (mode) {
            MODE_LUA -> {
                executor.execute {
                    val session = ensureLuaSession()
                    session.reset()
                    appendLine(MODE_LUA, getString(R.string.terminal_lua_reset_hint))
                }
            }
            MODE_SHELL -> {
                shellLines.clear()
                flushOutput()
                executor.execute {
                    shellSession?.stop()
                    shellSession = null
                    val session = ensureShellSession()
                    session.start()
                }
                Toast.makeText(requireContext(), R.string.terminal_reset_done, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---- Sessions ----

    private fun ensureLuaSession(): LuaReplSession {
        luaSession?.let { return it }
        val context = appContext ?: throw IllegalStateException("Terminal is not attached")
        val created = LuaReplSession(context) { line -> appendLine(MODE_LUA, line) }
        luaSession = created
        return created
    }

    private fun ensureShellSession(): ShellSession {
        shellSession?.let { return it }
        val context = appContext ?: throw IllegalStateException("Terminal is not attached")
        val manager = WorkspaceManager.get(context)
        val saf = manager.isUsingSaf()
        val created = ShellSession(
            workDir = manager.baseWorkspaceDir,
            onOutput = { line -> appendLine(MODE_SHELL, line) },
            onCwd = { path ->
                mainHandler.post {
                    if (isAdded && mode == MODE_SHELL) shellCwd.text = getString(R.string.terminal_shell_cwd, path)
                }
            },
            onExit = { code -> appendLine(MODE_SHELL, getString(R.string.terminal_shell_exit, code)) },
        )
        shellSession = created
        if (saf) appendLine(MODE_SHELL, getString(R.string.terminal_shell_saf_note))
        return created
    }

    // ---- Logcat ----

    private fun currentLogcatFilter(): LogcatFilter {
        val pid = logcatPid.text?.toString()?.trim().orEmpty().toIntOrNull()
        val tag = logcatTag.text?.toString()?.trim().orEmpty().ifEmpty { null }
        val levelRaw = logcatLevel.text?.toString()?.trim().orEmpty().uppercase(Locale.US)
        val level = if (levelRaw.isEmpty() || "VDIWEFAS".indexOf(levelRaw[0]) < 0) 'V' else levelRaw[0]
        val search = logcatSearch.text?.toString()?.trim().orEmpty()
        return LogcatFilter(pid = pid, tag = tag, minLevel = level, search = search, regex = false)
    }

    private fun applyLogcatFilter() {
        logcatSession?.updateFilter(currentLogcatFilter())
    }

    private fun toggleLogcat() {
        if (logcatStarted) {
            stopLogcat(announce = true)
        } else {
            startLogcat()
        }
    }

    private fun startLogcat() {
        val executor = worker ?: return
        val filter = currentLogcatFilter()
        val anchor = view ?: return
        val generation = ++logcatGeneration
        logcatStarted = true
        btnLogcatToggle.text = getString(R.string.terminal_logcat_stop)
        executor.execute {
            runCatching { logcatSession?.stop() }
            val session = LogcatSession(
                onEntry = { entry -> appendLogcatEntry(entry, anchor) },
                onStopped = { error ->
                    mainHandler.post {
                        if (!isAdded || generation != logcatGeneration) return@post
                        logcatStarted = false
                        if (::btnLogcatToggle.isInitialized) btnLogcatToggle.text = getString(R.string.terminal_logcat_start)
                        if (error != null) appendLine(MODE_LOGCAT, getString(R.string.terminal_logcat_failed, error))
                    }
                },
            )
            session.updateFilter(filter)
            logcatSession = session
            session.start()
        }
    }

    private fun stopLogcat(announce: Boolean) {
        logcatGeneration++
        logcatStarted = false
        if (::btnLogcatToggle.isInitialized) btnLogcatToggle.text = getString(R.string.terminal_logcat_start)
        val executor = worker ?: return
        executor.execute {
            runCatching { logcatSession?.stop() }
            logcatSession = null
        }
        if (announce) appendLine(MODE_LOGCAT, getString(R.string.terminal_logcat_stopped))
    }

    private fun appendLogcatEntry(entry: LogcatEntry, anchor: View) {
        mainHandler.post {
            if (!isAdded || view !== anchor) return@post
            logcatLines.add(entry)
            while (logcatLines.size > MAX_LOGCAT_LINES) logcatLines.removeAt(0)
            if (mode == MODE_LOGCAT) scheduleFlush()
        }
    }

    // ---- Output rendering ----

    private fun appendLine(targetMode: Int, line: String) {
        mainHandler.post {
            if (!isAdded || view == null) return@post
            val list = when (targetMode) {
                MODE_LUA -> luaLines
                MODE_SHELL -> shellLines
                else -> null
            }
            if (list == null) {
                val entry = LogcatEntry(raw = line, timestamp = "", pid = null, tid = null, level = null, tag = null, message = line)
                logcatLines.add(entry)
                while (logcatLines.size > MAX_LOGCAT_LINES) logcatLines.removeAt(0)
            } else {
                for (part in line.split('\n')) {
                    list.add(part)
                }
                while (list.size > MAX_LINES) list.removeAt(0)
            }
            if (mode == targetMode) scheduleFlush()
        }
    }

    private fun scheduleFlush() {
        if (pendingFlush) return
        pendingFlush = true
        mainHandler.postDelayed(flushRunnable, 70L)
    }

    private fun flushOutput() {
        if (view == null || !::output.isInitialized) return
        val builder = SpannableStringBuilder()
        when (mode) {
            MODE_LUA -> for (line in luaLines) appendAnsi(builder, line)
            MODE_SHELL -> for (line in shellLines) appendAnsi(builder, line)
            MODE_LOGCAT -> for (entry in logcatLines) appendLogcat(builder, entry)
        }
        output.text = builder
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun appendAnsi(builder: SpannableStringBuilder, raw: String) {
        val parsed = AnsiParser.parse(raw, dark = true)
        for (segment in parsed.segments) {
            val start = builder.length
            builder.append(segment.text)
            val end = builder.length
            if (end > start) {
                val foreground = segment.foreground
                if (foreground != null) builder.setSpan(ForegroundColorSpan(foreground), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (segment.bold) builder.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (segment.italic) builder.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (segment.underline) builder.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        builder.append('\n')
    }

    private fun appendLogcat(builder: SpannableStringBuilder, entry: LogcatEntry) {
        val line = entry.raw.trimEnd('\r')
        val start = builder.length
        builder.append(line)
        val end = builder.length
        if (end > start) {
            val color = when (entry.level) {
                'V' -> 0xFF95A5A3.toInt()
                'D' -> 0xFF6BE38A.toInt()
                'I' -> 0xFF5CE1E6.toInt()
                'W' -> 0xFFFFD166.toInt()
                'E' -> 0xFFFF6B6B.toInt()
                'F', 'A' -> 0xFFD58BFF.toInt()
                else -> 0xFFE6EDEB.toInt()
            }
            builder.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (entry.level == 'E' || entry.level == 'F' || entry.level == 'A') {
                builder.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        builder.append('\n')
    }

    companion object {
        private const val MODE_LUA = 0
        private const val MODE_SHELL = 1
        private const val MODE_LOGCAT = 2
        private const val MAX_LINES = 1500
        private const val MAX_LOGCAT_LINES = 800
    }
}

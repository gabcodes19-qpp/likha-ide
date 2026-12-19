package dev.likha.core.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.Layout
import android.text.TextWatcher
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.MultiAutoCompleteTextView
import androidx.appcompat.widget.AppCompatMultiAutoCompleteTextView
import androidx.core.content.ContextCompat
import kotlin.math.max
import kotlin.math.min

/**
 * Multi-line code editor built on AppCompatMultiAutoCompleteTextView:
 * line-number gutter, bracket matching, regex syntax colouring, basic undo/redo history,
 * Lua/Android autocomplete, error-line markers and cursor helpers for the mobile symbol keys.
 */
class CodeEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.editTextStyle,
) : AppCompatMultiAutoCompleteTextView(context, attrs, defStyleAttr) {

    private data class HistoryEntry(val text: String, val selectionStart: Int, val selectionEnd: Int)

    var onTextChangedListener: ((String) -> Unit)? = null
    var onSelectionChangedListener: ((Int, Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val gutterWidth = 48f * density
    private val basePaddingLeft = paddingLeft

    private var language = SyntaxHighlighter.Language.LUA
    private var restoring = false
    private var errorLine: Int? = null

    private val undoStack = ArrayDeque<HistoryEntry>()
    private val redoStack = ArrayDeque<HistoryEntry>()
    private var lastHistoryPush = 0L

    private val gutterBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gutterLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1f * density
    }
    private val lineNumberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
    }
    private val bracketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }
    private val errorMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val errorRect = RectF()
    private val bracketRect = RectF()

    private val surfaceContainer = themeColor(com.google.android.material.R.attr.colorSurfaceContainer, 0xFFF0F5F2.toInt())
    private val onSurfaceVariant = themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF5E6B66.toInt())
    private val primaryColor = themeColor(com.google.android.material.R.attr.colorPrimary, 0xFF006B57.toInt())
    private val errorColor = themeColor(com.google.android.material.R.attr.colorError, 0xFFBA1A1A.toInt())

    init {
        gutterBackgroundPaint.color = surfaceContainer
        gutterLinePaint.color = withAlpha(onSurfaceVariant, 40)
        lineNumberPaint.color = withAlpha(onSurfaceVariant, 190)
        bracketPaint.color = withAlpha(primaryColor, 170)
        errorMarkerPaint.color = errorColor

        setPadding(basePaddingLeft + gutterWidth.toInt(), paddingTop, paddingRight, paddingBottom)
        setTypeface(Typeface.MONOSPACE)
        includeFontPadding = false
        gravity = Gravity.TOP or Gravity.START
        setHorizontallyScrolling(true)
        setLineSpacing(0f, 1.08f)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_ACTION_NONE
        setSingleLine(false)
        threshold = 2
        setTokenizer(WordTokenizer())
        dropDownVerticalOffset = (2 * density).toInt()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        }
        updateLineNumberSize()

        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
                if (!restoring) recordBeforeChange(s)
            }

            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
                if (!restoring) {
                    redoStack.clear()
                    onTextChangedListener?.invoke(s.toString())
                }
            }

            override fun afterTextChanged(s: Editable) {
                if (!restoring) {
                    SyntaxHighlighter.highlight(s, language, isNight())
                }
            }
        })
        setLanguage("lua")
    }

    fun setLanguage(languageId: String) {
        language = SyntaxHighlighter.Language.fromId(languageId)
        dropDownAdapterFor(language)
        if (!restoring) SyntaxHighlighter.highlight(text ?: return, language, isNight())
    }

    fun setLanguage(language: SyntaxHighlighter.Language) {
        setLanguage(language.id)
    }

    private fun dropDownAdapterFor(language: SyntaxHighlighter.Language) {
        val items = when (language) {
            SyntaxHighlighter.Language.LUA -> LUA_SUGGESTIONS
            SyntaxHighlighter.Language.XML -> XML_SUGGESTIONS
            SyntaxHighlighter.Language.JSON -> JSON_SUGGESTIONS
            SyntaxHighlighter.Language.PLAIN -> emptyList()
        }
        setAdapter(ArrayAdapter(context, android.R.layout.simple_dropdown_item_1line, items))
    }

    /** Replaces the buffer without marking it as a user edit (tab switch / initial load). */
    fun setTextSilently(value: String, selectionStart: Int = value.length, selectionEnd: Int = selectionStart) {
        restoring = true
        try {
            setText(value)
        } finally {
            restoring = false
        }
        val length = text?.length ?: 0
        setSelection(selectionStart.coerceIn(0, length), selectionEnd.coerceIn(0, length))
        SyntaxHighlighter.highlight(text ?: return, language, isNight())
        scrollTo(0, 0)
    }

    fun setFontSizeSp(sizeSp: Float) {
        val clamped = sizeSp.coerceIn(10f, 26f)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, clamped)
        lineNumberPaint.textSize = (clamped - 2f).coerceAtLeast(8f) * scaledDensity
        updateLineNumberSize()
        requestLayout()
        invalidate()
    }

    private fun updateLineNumberSize() {
        lineNumberPaint.textSize = (textSize / scaledDensity - 2f).coerceAtLeast(8f) * scaledDensity
    }

    fun setErrorLine(line: Int?) {
        errorLine = line
        invalidate()
    }

    fun undo() {
        val entry = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(currentHistoryEntry())
        restoreHistory(entry)
    }

    fun redo() {
        val entry = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(currentHistoryEntry())
        restoreHistory(entry)
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun resetHistory() {
        undoStack.clear()
        redoStack.clear()
        lastHistoryPush = 0L
    }

    private fun currentHistoryEntry(): HistoryEntry =
        HistoryEntry(text?.toString().orEmpty(), selectionStart.coerceAtLeast(0), selectionEnd.coerceAtLeast(0))

    private fun recordBeforeChange(oldText: CharSequence) {
        val now = SystemClock.uptimeMillis()
        if (now - lastHistoryPush > 850 || undoStack.isEmpty()) {
            undoStack.addLast(HistoryEntry(oldText.toString(), selectionStart.coerceAtLeast(0), selectionEnd.coerceAtLeast(0)))
            while (undoStack.size > 80) undoStack.removeFirst()
            lastHistoryPush = now
        }
    }

    private fun restoreHistory(entry: HistoryEntry) {
        restoring = true
        try {
            setText(entry.text)
            val len = text?.length ?: 0
            setSelection(entry.selectionStart.coerceIn(0, len), entry.selectionEnd.coerceIn(0, len))
        } finally {
            restoring = false
        }
        lastHistoryPush = 0L
        SyntaxHighlighter.highlight(text ?: return, language, isNight())
        onTextChangedListener?.invoke(text?.toString().orEmpty())
    }

    // ---- Cursor and editing helpers for the mobile symbol / extra keys bars ----

    fun insertSnippet(snippet: String, cursorBack: Int = 0) {
        val editable = text ?: return
        val start = min(selectionStart, selectionEnd).coerceAtLeast(0)
        val end = max(selectionStart, selectionEnd).coerceAtLeast(0).coerceAtMost(editable.length)
        editable.replace(start, end, snippet)
        val position = (start + snippet.length - cursorBack).coerceIn(0, editable.length)
        setSelection(position)
    }

    fun insertTab() {
        insertSnippet("  ")
    }

    fun moveCursor(direction: Int) {
        val editable = text ?: return
        if (editable.isEmpty()) return
        val cursor = selectionStart.coerceIn(0, editable.length)
        when (direction) {
            -1, 1 -> setSelection((cursor + direction).coerceIn(0, editable.length))
            -2, 2 -> {
                val layout = layout ?: return
                val line = layout.getLineForOffset(cursor)
                val targetLine = (line + if (direction < 0) -1 else 1).coerceIn(0, layout.lineCount - 1)
                val x = layout.getPrimaryHorizontal(cursor)
                val target = layout.getOffsetForHorizontal(targetLine, x)
                setSelection(target.coerceIn(0, editable.length))
            }
        }
    }

    fun selectAllText() {
        requestFocus()
        setSelection(0, text?.length ?: 0)
    }

    fun copySelection() {
        val editable = text ?: return
        val start = min(selectionStart, selectionEnd).coerceAtLeast(0)
        val end = max(selectionStart, selectionEnd).coerceAtLeast(0).coerceAtMost(editable.length)
        if (end <= start) return
        clipboard().setPrimaryClip(ClipData.newPlainText("Likha", editable.subSequence(start, end)))
    }

    fun cutSelection() {
        val editable = text ?: return
        val start = min(selectionStart, selectionEnd).coerceAtLeast(0)
        val end = max(selectionStart, selectionEnd).coerceAtLeast(0).coerceAtMost(editable.length)
        if (end <= start) return
        clipboard().setPrimaryClip(ClipData.newPlainText("Likha", editable.subSequence(start, end)))
        editable.delete(start, end)
    }

    fun pasteClipboard() {
        val editable = text ?: return
        val clip = clipboard().primaryClip
        val pasted = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(context)?.toString().orEmpty() else ""
        if (pasted.isEmpty()) return
        val start = min(selectionStart, selectionEnd).coerceAtLeast(0)
        val end = max(selectionStart, selectionEnd).coerceAtLeast(0).coerceAtMost(editable.length)
        editable.replace(start, end, pasted)
        setSelection((start + pasted.length).coerceIn(0, editable.length))
    }

    private fun clipboard(): ClipboardManager =
        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    fun clearCurrentLine() {
        val editable = text ?: return
        val length = editable.length
        if (length == 0) return
        val cursor = selectionStart.coerceIn(0, length)
        val start = if (cursor == 0) 0 else editable.lastIndexOf('\n', cursor - 1).let { if (it < 0) 0 else it + 1 }
        var end = editable.indexOf('\n', cursor).let { if (it < 0) length else it }
        if (start == end && end < length && editable[end] == '\n') end += 1
        if (end > start) editable.delete(start, end)
        setSelection(start.coerceIn(0, editable.length))
    }

    fun jumpToLine(line: Int) {
        val layout = layout ?: run {
            post { jumpToLine(line) }
            return
        }
        if (layout.lineCount == 0) return
        val index = (line - 1).coerceIn(0, layout.lineCount - 1)
        val offset = layout.getLineStart(index)
        setSelection(offset.coerceIn(0, text?.length ?: 0))
        bringPointIntoView(offset)
        requestFocus()
    }

    // ---- Drawing ----

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val layout = layout ?: return

        // Fixed gutter painted over horizontally scrolling text.
        canvas.drawRect(0f, 0f, gutterWidth, height.toFloat(), gutterBackgroundPaint)
        canvas.drawLine(gutterWidth, 0f, gutterWidth, height.toFloat(), gutterLinePaint)

        val topOffset = extendedPaddingTop - scrollY
        val firstLine = layout.getLineForVertical((scrollY - extendedPaddingTop).coerceAtLeast(0))
        val lastLine = layout.getLineForVertical((scrollY - extendedPaddingTop + height).coerceAtLeast(0))
            .coerceAtMost(layout.lineCount - 1)

        for (line in firstLine..lastLine) {
            if (line < 0 || line >= layout.lineCount) continue
            val baseline = layout.getLineBaseline(line).toFloat() + topOffset
            if (baseline < -lineNumberPaint.textSize * 2 || baseline > height + lineNumberPaint.textSize * 2) continue
            val isError = errorLine == line + 1
            lineNumberPaint.color = if (isError) errorColor else withAlpha(onSurfaceVariant, 190)
            val number = (line + 1).toString()
            canvas.drawText(number, gutterWidth - 9f * density, baseline, lineNumberPaint)
            if (isError) {
                val top = layout.getLineTop(line).toFloat() + topOffset
                val bottom = layout.getLineBottom(line).toFloat() + topOffset
                errorRect.set(2f * density, top + 2f * density, 5.5f * density, bottom - 2f * density)
                canvas.drawRoundRect(errorRect, 2f * density, 2f * density, errorMarkerPaint)
            }
        }

        // Bracket match highlight clipped to the text area.
        val editable = text ?: return
        val cursor = selectionStart
        if (cursor == selectionEnd) {
            val pair = findBracketPair(editable, cursor)
            if (pair != null) {
                canvas.save()
                canvas.clipRect(gutterWidth, 0f, width.toFloat(), height.toFloat())
                val contentLeft = totalPaddingLeft - scrollX
                val contentTop = extendedPaddingTop - scrollY
                for (offset in listOf(pair.first, pair.second)) {
                    if (offset !in editable.indices) continue
                    val line = layout.getLineForOffset(offset)
                    val x = contentLeft + layout.getPrimaryHorizontal(offset)
                    val charWidth = layout.getPrimaryHorizontal(offset + 1).coerceAtLeast(x + 1f) - layout.getPrimaryHorizontal(offset).coerceAtLeast(0f)
                    val width = (if (layout.isRtlCharAt(offset)) -charWidth else charWidth).let { if (it < 4f * density) 6f * density else it }
                    bracketRect.set(
                        x - 1f * density,
                        contentTop + layout.getLineTop(line) + 1f * density,
                        x + width + 1f * density,
                        contentTop + layout.getLineBottom(line) - 1f * density,
                    )
                    canvas.drawRoundRect(bracketRect, 2f * density, 2f * density, bracketPaint)
                }
                canvas.restore()
            }
        }
    }

    private fun findBracketPair(text: CharSequence, cursor: Int): Pair<Int, Int>? {
        val length = text.length
        if (length == 0) return null
        val candidates = listOf(cursor, cursor - 1).filter { it in 0 until length && text[it] in "()[]{}" }
        if (candidates.isEmpty()) return null
        for (position in candidates) {
            val ch = text[position]
            val match = when (ch) {
                '(' -> findForward(text, position, '(', ')')
                '[' -> findForward(text, position, '[', ']')
                '{' -> findForward(text, position, '{', '}')
                ')' -> findBackward(text, position, '(', ')')
                ']' -> findBackward(text, position, '[', ']')
                '}' -> findBackward(text, position, '{', '}')
                else -> null
            }
            if (match != null) return position to match
        }
        return null
    }

    private fun findForward(text: CharSequence, start: Int, open: Char, close: Char): Int? {
        var depth = 0
        for (i in start until text.length) {
            when (text[i]) {
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun findBackward(text: CharSequence, start: Int, open: Char, close: Char): Int? {
        var depth = 0
        for (i in start downTo 0) {
            when (text[i]) {
                close -> depth++
                open -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        onSelectionChangedListener?.invoke(selStart, selEnd)
        invalidate()
    }

    private fun isNight(): Boolean =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    private fun themeColor(attrRes: Int, fallback: Int): Int {
        val value = TypedValue()
        return if (context.theme.resolveAttribute(attrRes, value, true)) {
            if (value.resourceId != 0) ContextCompat.getColor(context, value.resourceId) else value.data
        } else {
            fallback
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

    private class WordTokenizer : MultiAutoCompleteTextView.Tokenizer {
        override fun findTokenStart(text: CharSequence, cursor: Int): Int {
            var i = cursor
            while (i > 0) {
                val c = text[i - 1]
                if (c.isLetterOrDigit() || c == '_') i-- else break
            }
            return i
        }

        override fun findTokenEnd(text: CharSequence, cursor: Int): Int {
            var i = cursor
            val length = text.length
            while (i < length) {
                val c = text[i]
                if (c.isLetterOrDigit() || c == '_') i++ else break
            }
            return i
        }

        override fun terminateToken(text: CharSequence): CharSequence = text
    }

    companion object {
        private val LUA_SUGGESTIONS = listOf(
            "and", "break", "do", "else", "elseif", "end", "false", "for", "function", "goto", "if",
            "in", "local", "nil", "not", "or", "repeat", "return", "then", "true", "until", "while",
            "print", "pairs", "ipairs", "tostring", "tonumber", "type", "setmetatable", "getmetatable",
            "require", "pcall", "xpcall", "error", "assert", "select", "next", "table.insert",
            "table.remove", "table.concat", "table.sort", "string.format", "string.sub", "string.gsub",
            "string.find", "string.rep", "string.len", "math.floor", "math.ceil", "math.abs", "math.random",
            "math.max", "math.min", "math.sqrt", "os.time", "os.clock", "loadlayout", "setContentView",
            "setCanvas", "toast", "ui", "post", "async", "activity", "luajava", "luajava.bindClass",
            "luajava.newInstance", "luajava.createProxy", "TextInputLayout", "TextInputEditText",
            "MaterialCardView", "MaterialButton", "LinearLayout", "FrameLayout", "ScrollView",
            "TextView", "EditText", "ImageView", "SwitchMaterial", "MaterialCheckBox", "RecyclerView",
            "HorizontalScrollView", "SeekBar", "ProgressBar",
        )
        private val XML_SUGGESTIONS = listOf(
            "android:layout_width", "android:layout_height", "android:id", "android:text",
            "android:textColor", "android:textSize", "android:padding", "android:layout_margin",
            "android:background", "android:orientation", "android:gravity", "android:src",
            "android:hint", "android:visibility", "android:contentDescription", "android:onClick",
            "match_parent", "wrap_content", "vertical", "horizontal", "center", "center_horizontal",
            "center_vertical", "MaterialCardView", "MaterialButton", "MaterialToolbar", "TextInputLayout",
            "TextInputEditText", "LinearLayout", "FrameLayout", "ScrollView", "RecyclerView",
            "AppBarLayout", "BottomNavigationView", "FloatingActionButton", "Chip", "ChipGroup",
        )
        private val JSON_SUGGESTIONS = listOf("true", "false", "null", "name", "version", "package", "entry", "template")
    }
}

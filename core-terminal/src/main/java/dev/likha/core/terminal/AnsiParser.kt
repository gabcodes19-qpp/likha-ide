package dev.likha.core.terminal

/** A run of text with one SGR style. [foreground] is an ARGB colour or null for the default. */
data class AnsiSegment(
    val text: String,
    val foreground: Int? = null,
    val bold: Boolean = false,
    val underline: Boolean = false,
    val italic: Boolean = false,
)

data class AnsiLine(
    val text: String,
    val segments: List<AnsiSegment>,
)

/**
 * Minimal, dependency-free ANSI SGR parser for terminal output (Lua REPL, embedded sh and
 * logcat). Supports 16 colours, bright variants, 256-colour and 24-bit foreground colours.
 */
object AnsiParser {

    private val DARK_PALETTE = intArrayOf(
        0xFF6B7C7A.toInt(), 0xFFFF6B6B.toInt(), 0xFF6BE38A.toInt(), 0xFFFFD166.toInt(),
        0xFF6BA8FF.toInt(), 0xFFD58BFF.toInt(), 0xFF5CE1E6.toInt(), 0xFFE6EDEB.toInt(),
        0xFF95A5A3.toInt(), 0xFFFF8A8A.toInt(), 0xFF8CF5A1.toInt(), 0xFFFFE08A.toInt(),
        0xFF8FBFFF.toInt(), 0xFFE3B1FF.toInt(), 0xFF8CF1F5.toInt(), 0xFFFFFFFF.toInt(),
    )

    private val LIGHT_PALETTE = intArrayOf(
        0xFF3F4945.toInt(), 0xFFC62828.toInt(), 0xFF2E7D32.toInt(), 0xFFA15C00.toInt(),
        0xFF1565C0.toInt(), 0xFF7B1FA2.toInt(), 0xFF007A8A.toInt(), 0xFF171D1B.toInt(),
        0xFF5F6B68.toInt(), 0xFFE53935.toInt(), 0xFF43A047.toInt(), 0xFFF9A825.toInt(),
        0xFF1E88E5.toInt(), 0xFFAB47BC.toInt(), 0xFF00ACC1.toInt(), 0xFF000000.toInt(),
    )

    private class State {
        var foreground: Int? = null
        var bold: Boolean = false
        var underline: Boolean = false
        var italic: Boolean = false

        fun reset() {
            foreground = null
            bold = false
            underline = false
            italic = false
        }
    }

    fun parse(input: String, dark: Boolean = true): AnsiLine {
        val clean = input.replace("\r", "")
        if ('\u001B' !in clean && '\b' !in clean) {
            return AnsiLine(clean, listOf(AnsiSegment(clean)))
        }
        val palette = if (dark) DARK_PALETTE else LIGHT_PALETTE
        val segments = ArrayList<AnsiSegment>()
        val buffer = StringBuilder()
        val state = State()

        fun flush() {
            if (buffer.isNotEmpty()) {
                segments.add(AnsiSegment(buffer.toString(), state.foreground, state.bold, state.underline, state.italic))
                buffer.setLength(0)
            }
        }

        var i = 0
        while (i < clean.length) {
            val c = clean[i]
            when {
                c == '\u001B' && i + 1 < clean.length && clean[i + 1] == '[' -> {
                    var j = i + 2
                    while (j < clean.length && clean[j] !in '@'..'~') j++
                    if (j >= clean.length) {
                        i = clean.length
                    } else {
                        val finalChar = clean[j]
                        if (finalChar == 'm') {
                            flush()
                            val params = clean.substring(i + 2, j)
                                .split(';')
                                .mapNotNull { it.toIntOrNull() }
                            applySgr(params, state, palette)
                        }
                        // Other CSI sequences (cursor movement, erase, colour of non-SGR kind) are dropped.
                        i = j + 1
                    }
                }
                c == '\u001B' && i + 1 < clean.length && clean[i + 1] == ']' -> {
                    // OSC hyperlink/title: skip until BEL or ST.
                    i += 2
                    while (i < clean.length) {
                        if (clean[i] == '\u0007') { i++; break }
                        if (clean[i] == '\u001B' && i + 1 < clean.length && clean[i + 1] == '\\') { i += 2; break }
                        i++
                    }
                }
                c == '\b' -> {
                    if (buffer.isNotEmpty()) buffer.deleteCharAt(buffer.length - 1)
                    i++
                }
                c == '\u0007' -> i++
                else -> {
                    buffer.append(c)
                    i++
                }
            }
        }
        flush()
        if (segments.isEmpty()) segments.add(AnsiSegment(""))
        return AnsiLine(segments.joinToString("") { it.text }, segments)
    }

    fun strip(input: String, dark: Boolean = true): String = parse(input, dark).text

    private fun applySgr(params: List<Int>, state: State, palette: IntArray) {
        val codes = if (params.isEmpty()) listOf(0) else params
        var index = 0
        while (index < codes.size) {
            val code = codes[index]
            when {
                code == 0 -> state.reset()
                code == 1 -> state.bold = true
                code == 3 -> state.italic = true
                code == 4 -> state.underline = true
                code == 22 -> state.bold = false
                code == 23 -> state.italic = false
                code == 24 -> state.underline = false
                code in 30..37 -> state.foreground = palette[code - 30]
                code == 39 -> state.foreground = null
                code in 90..97 -> state.foreground = palette[8 + (code - 90)]
                code == 38 -> {
                    when {
                        index + 1 < codes.size && codes[index + 1] == 5 && index + 2 < codes.size -> {
                            state.foreground = xtermColor(codes[index + 2].coerceIn(0, 255), palette)
                            index += 2
                        }
                        index + 1 < codes.size && codes[index + 1] == 2 && index + 4 < codes.size -> {
                            val r = codes[index + 2].coerceIn(0, 255)
                            val g = codes[index + 3].coerceIn(0, 255)
                            val b = codes[index + 4].coerceIn(0, 255)
                            state.foreground = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                            index += 4
                        }
                        else -> Unit
                    }
                }
                // Background colours and other SGR attributes are parsed and ignored.
            }
            index++
        }
    }

    private fun xtermColor(index: Int, palette: IntArray): Int {
        if (index < 16) return palette[index]
        if (index < 232) {
            val value = index - 16
            val levels = intArrayOf(0, 95, 135, 175, 215, 255)
            val r = levels[value / 36]
            val g = levels[(value / 6) % 6]
            val b = levels[value % 6]
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val gray = 8 + (index - 232) * 10
        return (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
    }
}

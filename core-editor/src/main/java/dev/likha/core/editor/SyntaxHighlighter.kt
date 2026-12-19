package dev.likha.core.editor

import android.text.Editable
import android.text.Spanned
import android.text.style.ForegroundColorSpan

/**
 * Lightweight, allocation-conscious syntax colouring for Lua, XML and JSON. Runs on the Editable
 * directly with ForegroundColorSpans; no parser dependency and no UI thread hops.
 */
object SyntaxHighlighter {

    enum class Language(val id: String) {
        LUA("lua"), XML("xml"), JSON("json"), PLAIN("plain");

        companion object {
            fun fromId(id: String?): Language = entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: PLAIN

            fun fromFileName(name: String): Language = when (name.substringAfterLast('.', "").lowercase()) {
                "lua", "aly" -> LUA
                "xml" -> XML
                "json" -> JSON
                else -> PLAIN
            }
        }
    }

    data class Palette(
        val keyword: Int,
        val string: Int,
        val comment: Int,
        val number: Int,
        val builtin: Int,
        val tag: Int,
        val attr: Int,
        val punctuation: Int,
    )

    private val DARK = Palette(
        keyword = 0xFF82AAFF.toInt(),
        string = 0xFFA5D6A7.toInt(),
        comment = 0xFF7C9096.toInt(),
        number = 0xFFF6A96B.toInt(),
        builtin = 0xFFFFCB6B.toInt(),
        tag = 0xFF5CE1B9.toInt(),
        attr = 0xFFFFC857.toInt(),
        punctuation = 0xFFBEC9C4.toInt(),
    )

    private val LIGHT = Palette(
        keyword = 0xFF1A56C4.toInt(),
        string = 0xFF0A7A4B.toInt(),
        comment = 0xFF647572.toInt(),
        number = 0xFFB45309.toInt(),
        builtin = 0xFF8A4B00.toInt(),
        tag = 0xFF006B57.toInt(),
        attr = 0xFF8A5A00.toInt(),
        punctuation = 0xFF3F4945.toInt(),
    )

    private const val MAX_HIGHLIGHT_LENGTH = 300_000

    private val LUA_KEYWORDS = setOf(
        "and", "break", "do", "else", "elseif", "end", "false", "for", "function", "goto", "if",
        "in", "local", "nil", "not", "or", "repeat", "return", "then", "true", "until", "while",
    )

    private val LUA_BUILTINS = setOf(
        "print", "pairs", "ipairs", "tostring", "tonumber", "type", "setmetatable", "getmetatable",
        "require", "pcall", "xpcall", "error", "assert", "select", "next", "rawget", "rawset",
        "rawequal", "load", "loadlayout", "setContentView", "setCanvas", "toast", "ui", "post",
        "async", "activity", "luajava", "string", "table", "math", "os", "io", "coroutine", "utf8",
        "debug", "self",
    )

    private val LUA_REGEX = Regex(
        """--\[\[[\s\S]*?]]|--[^\n]*|\[(=*)\[[\s\S]*?]\1]|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|\b(?:and|break|do|else|elseif|end|false|for|function|goto|if|in|local|nil|not|or|repeat|return|then|true|until|while)\b|\b(?:print|pairs|ipairs|tostring|tonumber|type|setmetatable|getmetatable|require|pcall|xpcall|error|assert|select|next|rawget|rawset|rawequal|load|loadlayout|setContentView|setCanvas|toast|ui|post|async|activity|luajava|string|table|math|os|io|coroutine|utf8|debug|self)\b|\b\d+(?:\.\d+)?\b""",
    )

    private val XML_REGEX = Regex(
        """<!--[\s\S]*?-->|<\?[\s\S]*?\?>|</?[A-Za-z_][\w:.-]*|/?>|[\w:.-]+(?=\s*=)|"[^"]*"|'[^']*'""",
    )

    private val JSON_REGEX = Regex(
        """"(?:\\.|[^"\\])*"(?=\s*:)|"(?:\\.|[^"\\])*"|-?\b\d+(?:\.\d+)?(?:[eE][+-]?\d+)?\b|\b(?:true|false|null)\b""",
    )

    fun highlight(editable: Editable, language: Language, night: Boolean) {
        removeSpans(editable)
        if (language == Language.PLAIN || editable.isEmpty()) return
        if (editable.length > MAX_HIGHLIGHT_LENGTH) return
        val palette = if (night) DARK else LIGHT
        when (language) {
            Language.LUA -> highlightLua(editable, palette)
            Language.XML -> highlightXml(editable, palette)
            Language.JSON -> highlightJson(editable, palette)
            Language.PLAIN -> Unit
        }
    }

    fun removeSpans(editable: Editable) {
        val spans = editable.getSpans(0, editable.length, ForegroundColorSpan::class.java)
        for (span in spans) editable.removeSpan(span)
    }

    private fun highlightLua(editable: Editable, palette: Palette) {
        for (match in LUA_REGEX.findAll(editable)) {
            val value = match.value
            val color = when {
                value.startsWith("--") -> palette.comment
                value.startsWith("\"") || value.startsWith("'") || value.startsWith("[") -> palette.string
                value.firstOrNull()?.isDigit() == true -> palette.number
                value in LUA_KEYWORDS -> palette.keyword
                value in LUA_BUILTINS -> palette.builtin
                else -> null
            }
            if (color != null) apply(editable, match.range.first, match.range.last + 1, color)
        }
    }

    private fun highlightXml(editable: Editable, palette: Palette) {
        for (match in XML_REGEX.findAll(editable)) {
            val value = match.value
            val color = when {
                value.startsWith("<!--") || value.startsWith("<?") -> palette.comment
                value.startsWith("\"") || value.startsWith("'") -> palette.string
                value.startsWith("<") || value.startsWith("/") || value == ">" || value == "?>" -> palette.tag
                value.endsWith("=") -> palette.attr
                else -> palette.attr
            }
            apply(editable, match.range.first, match.range.last + 1, color)
        }
    }

    private fun highlightJson(editable: Editable, palette: Palette) {
        for (match in JSON_REGEX.findAll(editable)) {
            val value = match.value
            val color = when {
                value.startsWith("\"") -> {
                    var i = match.range.last + 1
                    while (i < editable.length && editable[i].isWhitespace()) i++
                    if (i < editable.length && editable[i] == ':') palette.attr else palette.string
                }
                value == "true" || value == "false" || value == "null" -> palette.keyword
                else -> palette.number
            }
            apply(editable, match.range.first, match.range.last + 1, color)
        }
    }

    private fun apply(editable: Editable, start: Int, end: Int, color: Int) {
        if (start < 0 || end > editable.length || start >= end) return
        editable.setSpan(
            ForegroundColorSpan(color),
            start,
            end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
}

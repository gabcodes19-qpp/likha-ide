package dev.likha.ide

import android.content.Context
import android.util.Xml
import org.json.JSONException
import org.json.JSONTokener
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.StringReader

/**
 * Fast inline checks that run while typing: Lua delimiter/string/block balance, .aly layout
 * table delimiters, XML well-formedness and JSON syntax. Full Lua compilation happens through
 * the preview engine.
 */
object CodeLint {

    data class Issue(val line: Int, val message: String)

    fun check(context: Context, text: String, path: String): List<Issue> {
        if (text.isEmpty()) return emptyList()
        return when (WorkspacePathsExt.extension(path)) {
            "lua" -> scanLua(context, text, checkBlocks = true)
            "aly" -> scanLua(context, text, checkBlocks = false)
            "xml" -> checkXml(context, text)
            "json" -> checkJson(context, text)
            else -> emptyList()
        }
    }

    private fun longBracketLevel(text: String, start: Int): Int {
        if (start >= text.length || text[start] != '[') return -1
        var j = start + 1
        while (j < text.length && text[j] == '=') j++
        return if (j < text.length && text[j] == '[') j - start - 1 else -1
    }

    private fun scanLua(context: Context, text: String, checkBlocks: Boolean): List<Issue> {
        val issues = ArrayList<Issue>()
        val delimiters = ArrayDeque<Pair<Char, Int>>()
        val blocks = ArrayDeque<Pair<String, Int>>()
        val closerFor = mapOf('(' to ')', '[' to ']', '{' to '}')

        fun add(atLine: Int, res: Int, vararg args: Any) {
            if (issues.size < 20) issues.add(Issue(atLine, context.getString(res, *args)))
        }

        val n = text.length
        var line = 1
        var i = 0
        while (i < n) {
            val c = text[i]
            if (c == '\n') {
                line++
                i++
                continue
            }
            if (c == '-' && i + 1 < n && text[i + 1] == '-') {
                val startLine = line
                val level = if (i + 2 < n && text[i + 2] == '[') longBracketLevel(text, i + 2) else -1
                if (level >= 0) {
                    val close = "]" + "=".repeat(level) + "]"
                    i += 3 + level
                    var closed = false
                    while (i < n) {
                        if (text[i] == '\n') line++
                        if (text.startsWith(close, i)) {
                            i += close.length
                            closed = true
                            break
                        }
                        i++
                    }
                    if (!closed) add(startLine, R.string.lint_unclosed_string)
                } else {
                    while (i < n && text[i] != '\n') i++
                }
                continue
            }
            if (c == '"' || c == '\'') {
                val quote = c
                val startLine = line
                i++
                var closed = false
                while (i < n) {
                    val ch = text[i]
                    if (ch == '\\') {
                        if (i + 1 < n && text[i + 1] == '\n') line++
                        i += 2
                        continue
                    }
                    if (ch == '\n') break
                    if (ch == quote) {
                        i++
                        closed = true
                        break
                    }
                    i++
                }
                if (!closed) add(startLine, R.string.lint_unclosed_string)
                continue
            }
            if (c == '[') {
                val level = longBracketLevel(text, i)
                if (level >= 0) {
                    val close = "]" + "=".repeat(level) + "]"
                    val startLine = line
                    i += 2 + level
                    var closed = false
                    while (i < n) {
                        if (text[i] == '\n') line++
                        if (text.startsWith(close, i)) {
                            i += close.length
                            closed = true
                            break
                        }
                        i++
                    }
                    if (!closed) add(startLine, R.string.lint_unclosed_string)
                    continue
                }
            }
            if (c == '(' || c == '[' || c == '{') {
                delimiters.addLast(c to line)
                i++
                continue
            }
            if (c == ')' || c == ']' || c == '}') {
                val expectedOpen = when (c) {
                    ')' -> '('
                    ']' -> '['
                    else -> '{'
                }
                if (delimiters.isEmpty()) {
                    add(line, R.string.lint_unexpected_closer, c.toString())
                } else {
                    val pair = delimiters.removeLast()
                    if (pair.first != expectedOpen) {
                        add(line, R.string.lint_mismatch, (closerFor[pair.first] ?: pair.first).toString(), c.toString())
                    }
                }
                i++
                continue
            }
            if (c.isLetter() || c == '_') {
                val start = i
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                if (checkBlocks) {
                    val word = text.substring(start, i)
                    when (word) {
                        "function", "if", "do" -> blocks.addLast(word to line)
                        "repeat" -> blocks.addLast("repeat" to line)
                        "end" -> {
                            if (blocks.isEmpty()) {
                                add(line, R.string.lint_unexpected_closer, "end")
                            } else {
                                val top = blocks.removeLast()
                                if (top.first == "repeat") add(line, R.string.lint_mismatch, "until", "end")
                            }
                        }
                        "until" -> {
                            if (blocks.isEmpty()) {
                                add(line, R.string.lint_unexpected_closer, "until")
                            } else {
                                val top = blocks.removeLast()
                                if (top.first != "repeat") add(line, R.string.lint_mismatch, "end", "until")
                            }
                        }
                    }
                }
                continue
            }
            i++
        }

        while (delimiters.isNotEmpty()) {
            val pair = delimiters.removeLast()
            add(pair.second, R.string.lint_unclosed_delimiter, pair.first.toString())
        }
        while (blocks.isNotEmpty()) {
            val pair = blocks.removeLast()
            add(pair.second, R.string.lint_unclosed_delimiter, pair.first)
        }
        issues.sortBy { it.line }
        return issues
    }

    private fun checkXml(context: Context, text: String): List<Issue> {
        if (text.isBlank()) return emptyList()
        return try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(text))
            var event = parser.eventType
            var guard = 0
            while (event != XmlPullParser.END_DOCUMENT && guard < 500_000) {
                event = parser.next()
                guard++
            }
            emptyList()
        } catch (e: XmlPullParserException) {
            val line = e.lineNumber.coerceAtLeast(1)
            val message = e.message?.lineSequence()?.firstOrNull()?.trim().orEmpty().ifEmpty { "XML" }
            listOf(Issue(line, context.getString(R.string.lint_xml_error, message)))
        } catch (e: Exception) {
            listOf(Issue(1, context.getString(R.string.lint_xml_error, e.message ?: "XML")))
        }
    }

    private fun checkJson(context: Context, text: String): List<Issue> {
        if (text.isBlank()) return emptyList()
        return try {
            val tokener = JSONTokener(text)
            tokener.nextValue()
            if (tokener.nextClean() != '\u0000') {
                throw JSONException("Unexpected trailing content")
            }
            emptyList()
        } catch (e: JSONException) {
            val raw = e.message?.lineSequence()?.firstOrNull()?.trim().orEmpty().ifEmpty { "JSON" }
            val offset = Regex("""(?:character|at)\s+(\d+)""").find(raw)?.groupValues?.get(1)?.toIntOrNull()
            val line = offset?.let { lineAt(text, it) } ?: 1
            listOf(Issue(line, context.getString(R.string.lint_json_invalid, raw)))
        }
    }

    private fun lineAt(text: String, offset: Int): Int {
        var line = 1
        val limit = offset.coerceIn(0, text.length)
        for (index in 0 until limit) {
            if (text[index] == '\n') line++
        }
        return line
    }
}

/** Local extension lookup that mirrors workspace path rules without touching disk. */
private object WorkspacePathsExt {
    fun extension(path: String): String = path.substringAfterLast('.', "").lowercase()
}

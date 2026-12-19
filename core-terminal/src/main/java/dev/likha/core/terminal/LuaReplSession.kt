package dev.likha.core.terminal

import android.content.Context
import com.luajava.LuaException
import dev.likha.core.lua.Lua53Engine
import dev.likha.core.lua.LuaEngineRequest
import dev.likha.core.lua.LuaResult
import java.io.Closeable

/**
 * Persistent Lua 5.3 REPL. Globals survive between evaluations; `print` output is streamed to
 * [onOutput], while the returned [LuaResult] carries expression values and errors.
 */
class LuaReplSession(
    context: Context,
    private val onOutput: (String) -> Unit,
) : Closeable {

    private val engine = Lua53Engine(LuaEngineRequest(context = context, installLayoutBridge = false))
    private var opened = false

    @Synchronized
    private fun ensureOpen() {
        if (opened) return
        engine.open()
        engine.setPrintSink { onOutput(it) }
        opened = true
        onOutput("Likha Lua 5.3.3 REPL · type Lua, or =expr for a quick value")
    }

    /**
     * Evaluates one REPL entry. Expressions are detected by compiling `return <entry>`; only when
     * that fails to compile is the raw chunk executed, so runtime errors are never run twice.
     * `print` lines go to [onOutput]; callers render `values` and `error` from the result.
     */
    @Synchronized
    fun eval(input: String): LuaResult {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return LuaResult(true)
        return try {
            ensureOpen()
            if (trimmed.startsWith("=")) {
                engine.eval("return " + trimmed.drop(1).trim(), "=repl")
            } else {
                val asExpression = "return $trimmed"
                if (engine.compileCheck(asExpression, "=repl") == null) {
                    engine.eval(asExpression, "=repl")
                } else {
                    engine.eval(trimmed, "=repl")
                }
            }
        } catch (t: Throwable) {
            LuaResult(false, error = t.message ?: t.javaClass.simpleName)
        }
    }

    @Synchronized
    fun reset() {
        runCatching { engine.close() }
        opened = false
        ensureOpen()
    }

    @Synchronized
    override fun close() {
        if (opened) {
            runCatching { engine.close() }
            opened = false
        }
    }
}

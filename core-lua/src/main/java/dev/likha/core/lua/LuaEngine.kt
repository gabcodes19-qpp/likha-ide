package dev.likha.core.lua

import java.io.Closeable

/** Result of one Lua evaluation, including captured `print` output and returned values. */
data class LuaResult(
    val success: Boolean,
    val output: String = "",
    val values: List<String> = emptyList(),
    val error: String? = null,
) {
    /** Human-readable form used by the REPL, editor checks and MCP. */
    fun asText(): String = buildString {
        if (output.isNotEmpty()) append(output)
        values.forEachIndexed { index, value ->
            if (length > 0 && (output.isNotEmpty() || index > 0)) append('\n')
            append(value)
        }
        if (!success && !error.isNullOrBlank()) {
            if (length > 0) append('\n')
            append(error)
        }
    }
}

/** Lua language editions the IDE can host. 5.4 / 5.5 / LuaJIT can be added by implementing [LuaEngine]. */
enum class LuaEdition(val displayName: String, val languageVersion: String) {
    LUA_53("Lua 5.3.3", "5.3"),
    LUA_54("Lua 5.4 (planned)", "5.4"),
    LUA_55("Lua 5.5 (planned)", "5.5"),
    LUA_JIT("LuaJIT (planned)", "5.1+jit"),
}

/**
 * Swappable Lua runtime boundary. UI, terminal, syntax checking and MCP depend on this interface,
 * never on a specific C engine.
 */
interface LuaEngine : Closeable {
    val engineName: String
    val edition: LuaEdition
    val isOpen: Boolean

    fun open()
    fun eval(code: String, chunkName: String = "=repl"): LuaResult
    fun runFile(path: String, args: List<String> = emptyList()): LuaResult
    fun compileCheck(code: String, chunkName: String = "=check"): String?
    fun setGlobal(name: String, value: Any?)
    fun getGlobal(name: String): Any?
    fun setPrintSink(sink: ((String) -> Unit)?)
}

/** Factory used by DI-light service locators. */
object LuaEngines {
    @Volatile
    private var factory: (LuaEngineRequest) -> LuaEngine = { Lua53Engine(it) }

    fun create(request: LuaEngineRequest = LuaEngineRequest()): LuaEngine = factory(request)

    fun installFactory(replacement: (LuaEngineRequest) -> LuaEngine) {
        factory = replacement
    }

    fun available(): List<LuaEdition> = listOf(LuaEdition.LUA_53)
}

data class LuaEngineRequest(
    val edition: LuaEdition = LuaEdition.LUA_53,
    val context: android.content.Context? = null,
    val installLayoutBridge: Boolean = false,
)

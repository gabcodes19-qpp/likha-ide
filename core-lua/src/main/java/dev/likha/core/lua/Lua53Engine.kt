package dev.likha.core.lua

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.luajava.JavaFunction
import com.luajava.LuaException
import com.luajava.LuaState
import com.luajava.LuaStateFactory

/**
 * Lua 5.3.3 engine backed by the embedded PUC-Rio Lua C sources and LuaJava JNI bindings
 * originating from nirenr/AndroLua_pro (MIT). Each instance owns one LuaState and must be used
 * from one thread at a time; methods are synchronized for safety.
 */
class Lua53Engine(private val request: LuaEngineRequest) : LuaEngine {

    override val engineName: String = "Lua 5.3.3 · LuaJava JNI"
    override val edition: LuaEdition = LuaEdition.LUA_53
    override val isOpen: Boolean get() = state != null

    private var state: LuaState? = null
    private var printSink: ((String) -> Unit)? = null
    private var capture: StringBuilder? = null
    private var capturedView: android.view.View? = null
    private val context: Context? get() = request.context

    override fun open() {
        if (state != null) return
        val lua = try {
            LuaStateFactory.newLuaState()
        } catch (t: Throwable) {
            throw IllegalStateException("Native Lua engine could not be loaded (libluajava.so): ${t.message}", t)
        }
        lua.openLibs()
        context?.let { lua.setContext(it) }
        state = lua
        installPrint(lua)
        installPrelude(lua)
        if (context is android.app.Activity) {
            lua.pushJavaObject(context)
            lua.setGlobal("activity")
        }
        if (request.installLayoutBridge) installLayoutBridge(lua)
    }

    private fun requireState(): LuaState =
        state ?: throw IllegalStateException("Lua engine is not open")

    private fun installPrint(lua: LuaState) {
        val fn = object : JavaFunction(lua) {
            override fun execute(): Int {
                val line = buildString {
                    val top = lua.top
                    for (i in 2..top) {
                        if (i > 2) append('\t')
                        append(formatValue(lua, i, nested = true))
                    }
                }
                onPrinted(line)
                return 0
            }
        }
        try {
            fn.register("print")
        } catch (e: LuaException) {
            throw IllegalStateException("Unable to register print", e)
        }
    }

    private fun installPrelude(lua: LuaState) {
        val load = lua.LloadString(LuaPrelude.SOURCE)
        if (load != 0) {
            val err = lua.toString(-1)
            lua.pop(1)
            throw IllegalStateException("Lua prelude failed to compile: $err")
        }
        val call = lua.pcall(0, 0, 0)
        if (call != 0) {
            val err = lua.toString(-1)
            lua.pop(1)
            throw IllegalStateException("Lua prelude failed: $err")
        }
    }

    private fun installLayoutBridge(lua: LuaState) {
        val ctx = context
        val loadLayout = object : JavaFunction(lua) {
            override fun execute(): Int {
                if (ctx == null) throw LuaException("loadlayout needs an Android Context")
                if (!lua.isTable(2)) throw LuaException("loadlayout expects a layout table as its first argument")
                val table = LayoutRenderer.readTable(lua, 2)
                val ids = LinkedHashMap<String, android.view.View>()
                val view = LayoutRenderer.render(ctx, table, ids)
                if (lua.isTable(3)) {
                    for ((id, child) in ids) {
                        lua.pushJavaObject(child)
                        lua.setField(3, id)
                    }
                }
                lua.pushJavaObject(view)
                return 1
            }
        }
        loadLayout.register("loadlayout")

        val toast = object : JavaFunction(lua) {
            override fun execute(): Int {
                if (ctx == null) throw LuaException("toast needs an Android Context")
                val text = if (lua.isNoneOrNil(2)) "" else lua.toString(2)
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(ctx.applicationContext, text, Toast.LENGTH_SHORT).show()
                }
                return 0
            }
        }
        toast.register("toast")

        val captureView = object : JavaFunction(lua) {
            override fun execute(): Int {
                if (lua.isObject(2)) {
                    capturedView = runCatching { lua.getObjectFromUserdata(2) as? android.view.View }.getOrNull()
                }
                return 0
            }
        }
        captureView.register("__likha_capture")

        val setContentView = object : JavaFunction(lua) {
            override fun execute(): Int {
                if (ctx == null) throw LuaException("setContentView needs an Android Context")
                capturedView = when {
                    lua.isTable(1) -> {
                        val table = LayoutRenderer.readTable(lua, 1)
                        LayoutRenderer.render(ctx, table, null)
                    }
                    lua.isObject(1) -> (lua.getObjectFromUserdata(1) as? android.view.View)
                        ?: throw LuaException("setContentView expects a layout table or View")
                    else -> throw LuaException("setContentView expects a layout table or View")
                }
                return 0
            }
        }
        setContentView.register("setContentView")

        val setCanvas = object : JavaFunction(lua) {
            override fun execute(): Int {
                if (ctx == null) throw LuaException("setCanvas needs an Android Context")
                if (!lua.isTable(1)) throw LuaException("setCanvas expects an options table")
                val attrs = LayoutRenderer.readTable(lua, 1).attributes
                val canvasView = LikhaCanvasView(ctx).apply {
                    title = attrs["title"]?.toString() ?: title
                    subtitle = attrs["subtitle"]?.toString() ?: subtitle
                    attrs["accent"]?.let { LayoutRenderer.parseColor(it)?.let { c -> accentColor = c } }
                    attrs["secondary"]?.let { LayoutRenderer.parseColor(it)?.let { c -> secondaryColor = c } }
                    attrs["animate"]?.let { value ->
                        animate = when (value) {
                            is Boolean -> value
                            is Number -> value.toInt() != 0
                            else -> value.toString().lowercase() !in setOf("false", "0", "no")
                        }
                    }
                }
                capturedView = canvasView
                lua.pushJavaObject(canvasView)
                return 1
            }
        }
        setCanvas.register("setCanvas")
    }

    /** Evaluates a script that may call setContentView/setCanvas/loadlayout and exposes its View. */
    fun evalScript(code: String, chunkName: String = "@main.lua"): LuaResult {
        capturedView = null
        return eval(code, chunkName)
    }

    fun takeCapturedView(): android.view.View? {
        val view = capturedView
        capturedView = null
        return view
    }

    /** Evaluates a Lua layout chunk that calls loadlayout and returns the captured root View. */
    fun evaluateLayout(code: String, chunkName: String = "=layout.aly"): android.view.View {
        capturedView = null
        val result = eval(code, chunkName)
        if (!result.success) throw IllegalArgumentException(result.error ?: "Invalid layout table")
        return capturedView ?: throw IllegalArgumentException("Layout did not produce a View")
    }

    private fun onPrinted(line: String) {
        capture?.appendLine(line)
        printSink?.invoke(line)
    }

    override fun eval(code: String, chunkName: String): LuaResult = synchronized(this) {
        val lua = try { requireState() } catch (e: Exception) {
            return LuaResult(false, error = e.message)
        }
        val base = lua.top
        val cap = StringBuilder()
        capture = cap
        try {
            val status = lua.LloadBuffer(code.toByteArray(Charsets.UTF_8), chunkName)
            if (status != 0) {
                val err = lua.toString(-1) ?: "Lua compile error"
                lua.setTop(base)
                return LuaResult(false, output = cap.toString(), error = err)
            }
            val call = lua.pcall(0, LuaState.LUA_MULTRET, 0)
            if (call != 0) {
                val err = lua.toString(-1) ?: "Lua runtime error"
                lua.setTop(base)
                return LuaResult(false, output = cap.toString(), error = err)
            }
            val values = ArrayList<String>()
            val top = lua.top
            if (top > base) {
                for (i in base + 1..top) values.add(formatValue(lua, i, nested = false))
            }
            lua.setTop(base)
            return LuaResult(true, output = cap.toString(), values = values)
        } catch (t: Throwable) {
            runCatching { lua.setTop(base) }
            LuaResult(false, output = cap.toString(), error = t.message ?: t.javaClass.simpleName)
        } finally {
            capture = null
        }
    }

    override fun runFile(path: String, args: List<String>): LuaResult = synchronized(this) {
        val lua = try { requireState() } catch (e: Exception) {
            return LuaResult(false, error = e.message)
        }
        val base = lua.top
        val cap = StringBuilder()
        capture = cap
        try {
            val load = lua.LloadFile(path)
            if (load != 0) {
                val err = lua.toString(-1) ?: "Cannot load $path"
                lua.setTop(base)
                return LuaResult(false, output = cap.toString(), error = err)
            }
            for (arg in args) lua.pushString(arg)
            val call = lua.pcall(args.size, LuaState.LUA_MULTRET, 0)
            if (call != 0) {
                val err = lua.toString(-1) ?: "Lua runtime error"
                lua.setTop(base)
                return LuaResult(false, output = cap.toString(), error = err)
            }
            val values = ArrayList<String>()
            val top = lua.top
            if (top > base) {
                for (i in base + 1..top) values.add(formatValue(lua, i, nested = false))
            }
            lua.setTop(base)
            LuaResult(true, output = cap.toString(), values = values)
        } catch (t: Throwable) {
            runCatching { lua.setTop(base) }
            LuaResult(false, output = cap.toString(), error = t.message ?: t.javaClass.simpleName)
        } finally {
            capture = null
        }
    }

    override fun compileCheck(code: String, chunkName: String): String? = synchronized(this) {
        val lua = state ?: return "Lua engine is not open"
        return try {
            val base = lua.top
            val status = lua.LloadBuffer(code.toByteArray(Charsets.UTF_8), chunkName.ifBlank { "=check" })
            val error = if (status != 0) lua.toString(-1) else null
            lua.setTop(base)
            error
        } catch (t: Throwable) {
            t.message ?: t.javaClass.simpleName
        }
    }

    override fun setGlobal(name: String, value: Any?) = synchronized(this) {
        val lua = requireState()
        lua.pushObjectValue(value)
        lua.setGlobal(name)
        Unit
    }

    override fun getGlobal(name: String): Any? = synchronized(this) {
        val lua = requireState()
        val base = lua.top
        lua.getGlobal(name)
        val value = when {
            lua.isNil(-1) -> null
            lua.isBoolean(-1) -> lua.toBoolean(-1)
            lua.isNumber(-1) -> if (lua.isInteger(-1)) lua.toInteger(-1) else lua.toNumber(-1)
            lua.isString(-1) -> lua.toString(-1)
            lua.isObject(-1) -> runCatching { lua.getObjectFromUserdata(-1) }.getOrNull()
            else -> lua.getLuaObject(-1)
        }
        lua.setTop(base)
        value
    }

    override fun setPrintSink(sink: ((String) -> Unit)?) {
        printSink = sink
    }

    override fun close() = synchronized(this) {
        val lua = state ?: return
        state = null
        runCatching { lua.close() }
        Unit
    }

    private fun formatValue(lua: LuaState, idx: Int, nested: Boolean): String = when {
        lua.isNil(idx) -> "nil"
        lua.isBoolean(idx) -> if (lua.toBoolean(idx)) "true" else "false"
        lua.isString(idx) -> lua.toString(idx)
        lua.isNumber(idx) -> if (lua.isInteger(idx)) lua.toInteger(idx).toString() else formatDouble(lua.toNumber(idx))
        lua.isObject(idx) -> runCatching { lua.getObjectFromUserdata(idx)?.toString() ?: "nil" }.getOrDefault("java-object")
        lua.isFunction(idx) -> "function"
        lua.isTable(idx) -> if (nested) "table" else "table: " + Integer.toHexString(System.identityHashCode(lua.getLuaObject(idx)))
        lua.isThread(idx) -> "thread"
        lua.isUserdata(idx) -> "userdata"
        else -> lua.typeName(lua.type(idx)) ?: "value"
    }

    private fun formatDouble(value: Double): String {
        if (value.isNaN()) return "nan"
        if (value == Double.POSITIVE_INFINITY) return "inf"
        if (value == Double.NEGATIVE_INFINITY) return "-inf"
        return if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
    }
}

/** Small Lua-side conveniences that do not depend on the legacy AndroLua runtime. */
object LuaPrelude {
    val SOURCE: String = """
        -- Likha Lua 5.3 prelude. Keeps the language surface small and predictable.
        function class(name)
          return luajava.bindClass(name)
        end
        function import(name)
          if type(name) ~= "string" then return nil end
          if name:sub(-2) == ".*" then
            return nil -- wildcard imports are intentionally unsupported; import explicit classes
          end
          local ok, cls = pcall(luajava.bindClass, name)
          if not ok then error("cannot find class " .. name, 2) end
          local short = name:match("([%w_]+)$")
          if short then _G[short] = cls end
          return cls
        end
        function async(fn, done)
          local runner = luajava.createProxy("java.lang.Runnable", {
            run = function()
              local ok, err = pcall(fn)
              if done then
                local cb = luajava.createProxy("java.lang.Runnable", { run = function() done(ok, err) end })
                if activity then activity.runOnUiThread(cb) else cb.run() end
              end
            end
          })
          local thread = luajava.newInstance("java.lang.Thread", runner)
          thread.start()
          return thread
        end
        function ui(fn)
          if not activity then fn() return end
          local runnable = luajava.createProxy("java.lang.Runnable", { run = fn })
          activity.runOnUiThread(runnable)
        end
        function post(delay_ms, fn)
          if not activity then fn() return end
          local runnable = luajava.createProxy("java.lang.Runnable", { run = fn })
          activity.getWindow().getDecorView().postDelayed(runnable, delay_ms)
        end
        function repeat_async(delay_ms, fn)
          local state = { stopped = false, runnable = nil }
          state.runnable = luajava.createProxy("java.lang.Runnable", {
            run = function()
              if state.stopped then return end
              fn()
              if not state.stopped and activity then
                activity.getWindow().getDecorView().postDelayed(state.runnable, delay_ms)
              end
            end
          })
          function state.stop() state.stopped = true end
          state.runnable.run()
          return state
        end
        Likha = { version = "1.0.0", engine = "lua-5.3.3" }
    """.trimIndent()
}

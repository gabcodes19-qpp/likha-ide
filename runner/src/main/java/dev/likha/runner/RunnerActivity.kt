package dev.likha.runner

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import dev.likha.core.lua.Lua53Engine
import dev.likha.core.lua.LuaEngineRequest
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Standalone host for a Likha project payload. The on-device ApkBuilder embeds `project.zip`
 * and `project.json` as assets inside a copy of this APK; at launch the payload is extracted to
 * app-private storage and its entry script runs on the bundled Lua 5.3.3 engine.
 */
class RunnerActivity : AppCompatActivity() {

    private var engine: Lua53Engine? = null
    private var generation = 0
    private var rootContainer: FrameLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0B1417"))
        }
        rootContainer = container
        setContentView(container)
        showMessage(getString(R.string.runner_loading_title), getString(R.string.runner_loading_body), false)
        loadPayload()
    }

    private fun loadPayload() {
        val currentGeneration = ++generation
        Thread({
            var entryText: String? = null
            var entryName = "main.lua"
            var error: String? = null
            try {
                val projectDir = File(filesDir, "project").also { it.deleteRecursively(); it.mkdirs() }
                val canonicalRoot = projectDir.canonicalFile
                assets.open("likha/project.zip").use { input ->
                    ZipInputStream(input).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory) {
                                val relative = normalizeEntry(entry.name)
                                if (relative.isNotEmpty()) {
                                    val target = File(canonicalRoot, relative).canonicalFile
                                    if (target.path != canonicalRoot.path && !target.path.startsWith(canonicalRoot.path + File.separator)) {
                                        throw IllegalArgumentException("Project entry escapes folder: ${entry.name}")
                                    }
                                    target.parentFile?.mkdirs()
                                    FileOutputStream(target).use { output -> zis.copyTo(output) }
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                }
                val meta = runCatching {
                    assets.open("likha/project.json").use { JSONObject(String(it.readBytes(), Charsets.UTF_8)) }
                }.getOrNull()
                entryName = normalizeEntry(meta?.optString("entry", "main.lua").orEmpty()).ifEmpty { "main.lua" }
                val entryFile = File(canonicalRoot, entryName)
                if (!entryFile.isFile) {
                    error = getString(R.string.runner_missing_entry, entryName)
                } else {
                    entryText = entryFile.readText(Charsets.UTF_8)
                }
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            }

            runOnUiThread {
                if (currentGeneration != generation || isFinishing || isDestroyed) return@runOnUiThread
                if (error != null || entryText == null) {
                    showMessage(getString(R.string.runner_error_title), error ?: getString(R.string.runner_error_unknown), true)
                    return@runOnUiThread
                }
                runEntry(currentGeneration, entryName, entryText)
            }
        }, "likha-runner-loader").apply {
            isDaemon = true
            start()
        }
    }

    private fun runEntry(currentGeneration: Int, entryName: String, code: String) {
        try {
            engine?.close()
            val newEngine = Lua53Engine(LuaEngineRequest(context = this, installLayoutBridge = true))
            newEngine.open()
            engine = newEngine
            val result = newEngine.evalScript(code, "@$entryName")
            if (currentGeneration != generation) return
            if (!result.success) {
                showMessage(getString(R.string.runner_lua_error_title), result.error ?: getString(R.string.runner_error_unknown), true)
                return
            }
            val view = newEngine.takeCapturedView()
            val container = rootContainer ?: return
            if (view != null) {
                (view.parent as? ViewGroup)?.removeView(view)
                container.removeAllViews()
                container.addView(
                    view,
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
            } else {
                val appName = runCatching {
                    assets.open("likha/project.json").use { JSONObject(String(it.readBytes(), Charsets.UTF_8)).optString("name") }
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: getString(R.string.app_name)
                showMessage(
                    appName,
                    getString(R.string.runner_no_view, entryName, result.output.trim()),
                    false,
                )
            }
        } catch (t: Throwable) {
            showMessage(getString(R.string.runner_error_title), t.message ?: t.javaClass.simpleName, true)
        }
    }

    private fun showMessage(title: String, body: String, isError: Boolean) {
        val container = rootContainer ?: return
        val density = resources.displayMetrics.density
        val pad = (24 * density).toInt()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
        }
        val titleView = TextView(this).apply {
            text = title
            setTextColor(Color.parseColor(if (isError) "#FFB4AB" else "#F2FBF7"))
            textSize = 24f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        val bodyView = TextView(this).apply {
            text = body
            setTextColor(Color.parseColor("#C7D6D0"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, (12 * density).toInt(), 0, 0)
            setTextIsSelectable(true)
        }
        card.addView(titleView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(bodyView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val scroll = ScrollView(this).apply { isFillViewport = true }
        scroll.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        container.removeAllViews()
        container.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun normalizeEntry(raw: String): String {
        val cleaned = raw.replace('\\', '/').trim().trimStart('/')
        if (cleaned.isEmpty() || cleaned.contains(':')) return ""
        val parts = cleaned.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." }) return ""
        return parts.joinToString("/")
    }

    override fun onDestroy() {
        generation++
        runCatching { engine?.close() }
        engine = null
        super.onDestroy()
    }
}

package dev.likha.ide

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Global uncaught-exception handler that records a readable report and opens [CrashActivity]. */
object CrashHandler {

    private const val DIR = "crash"
    private const val LATEST = "latest.txt"
    private const val PENDING = "pending"

    fun install(app: Application) {
        val application = app.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val report = buildReport(thread, error)
                val dir = File(application.filesDir, DIR).also { it.mkdirs() }
                File(dir, LATEST).writeText(report, Charsets.UTF_8)
                File(dir, PENDING).writeText(System.currentTimeMillis().toString(), Charsets.UTF_8)
                val intent = Intent(application, CrashActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                application.startActivity(intent)
            } catch (t: Throwable) {
                Log.e("LikhaCrash", "Could not record crash", t)
                previous?.uncaughtException(thread, error)
                return@setDefaultUncaughtExceptionHandler
            }
            android.os.Process.killProcess(android.os.Process.myPid())
            Runtime.getRuntime().exit(10)
        }
    }

    private fun buildReport(thread: Thread, error: Throwable): String {
        val trace = Log.getStackTraceString(error)
        return buildString {
            append("Likha crash report\n")
            append("Version: ").append(BuildConfig.VERSION_NAME).append('\n')
            append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append("Time: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
            append("Thread: ").append(thread.name).append('\n')
            append("Exception: ").append(error.javaClass.name).append(": ").append(error.message ?: "(no message)").append('\n')
            append('\n')
            append("Stack trace:\n")
            append(trace)
        }
    }

    private fun latestFile(context: Context): File =
        File(context.applicationContext.filesDir, "$DIR/$LATEST")

    private fun pendingFile(context: Context): File =
        File(context.applicationContext.filesDir, "$DIR/$PENDING")

    fun hasPending(context: Context): Boolean = pendingFile(context).isFile

    fun readReport(context: Context): String? {
        val file = latestFile(context)
        if (!file.isFile) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    fun clear(context: Context) {
        runCatching { pendingFile(context).delete() }
        runCatching { latestFile(context).delete() }
    }

    /** Finds the first app/Lua stack frame (`File.kt:123`) worth jumping to. */
    fun findLocation(report: String): Pair<String, Int>? {
        val frames = ArrayList<Pair<String, Int>>()
        val paren = Regex("""[(]?([A-Za-z0-9_$-]+\.(?:kt|java|lua|aly)):(\d+)[)]?""").findAll(report)
        for (match in paren) {
            val file = match.groupValues[1]
            val line = match.groupValues[2].toIntOrNull() ?: continue
            if (line > 0) frames.add(file to line)
        }
        if (frames.isEmpty()) return null
        return frames.firstOrNull {
            it.first.startsWith("dev.likha") || it.first.endsWith(".lua") || it.first.endsWith(".aly")
        } ?: frames.first()
    }
}

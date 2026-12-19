package dev.likha.core.terminal

import java.io.Closeable
import java.io.IOException

data class LogcatEntry(
    val raw: String,
    val timestamp: String,
    val pid: Int?,
    val tid: Int?,
    val level: Char?,
    val tag: String?,
    val message: String,
)

data class LogcatFilter(
    val pid: Int? = null,
    val tag: String? = null,
    val minLevel: Char = 'V',
    val search: String = "",
    val regex: Boolean = false,
) {
    fun accept(entry: LogcatEntry): Boolean {
        if (pid != null && entry.pid != pid) return false
        if (!tag.isNullOrBlank() && (entry.tag == null || !entry.tag.contains(tag, ignoreCase = true))) return false
        val minRank = LogcatParser.levelRank(minLevel)
        if (entry.level == null) {
            if (minRank > 0) return false
        } else if (LogcatParser.levelRank(entry.level) < minRank) {
            return false
        }
        val query = search.trim()
        if (query.isNotEmpty()) {
            if (regex) {
                val compiled = runCatching { Regex(query, RegexOption.IGNORE_CASE) }.getOrNull() ?: return false
                if (!compiled.containsMatchIn(entry.message)) return false
            } else if (!entry.message.contains(query, ignoreCase = true)) {
                return false
            }
        }
        return true
    }
}

object LogcatParser {
    private val THREAD_TIME = Regex(
        "^\\d{2}-\\d{2}\\s+(\\d{2}:\\d{2}:\\d{2}\\.\\d+)\\s+(\\d+)\\s+(\\d+)\\s+([VDIWEFAS])\\s+(.*?):\\s(.*)$",
    )
    private val BRIEF = Regex("^([VDIWEFAS])/(.*?)\\(\\s*(\\d+)\\):\\s(.*)$")

    fun levelRank(level: Char): Int {
        val index = "VDIWEFAS".indexOf(level.uppercaseChar())
        return if (index < 0) 0 else index
    }

    fun parse(line: String): LogcatEntry {
        THREAD_TIME.matchEntire(line)?.let { match ->
            val groups = match.groupValues
            return LogcatEntry(
                raw = line,
                timestamp = groups[1],
                pid = groups[2].toIntOrNull(),
                tid = groups[3].toIntOrNull(),
                level = groups[4].firstOrNull(),
                tag = groups[5].trim(),
                message = groups[6],
            )
        }
        BRIEF.matchEntire(line)?.let { match ->
            val groups = match.groupValues
            return LogcatEntry(
                raw = line,
                timestamp = "",
                pid = groups[3].toIntOrNull(),
                tid = null,
                level = groups[1].firstOrNull(),
                tag = groups[2],
                message = groups[4],
            )
        }
        return LogcatEntry(line, "", null, null, null, null, line)
    }
}

/** Live `logcat -v threadtime` stream with client-side PID/tag/level/search filtering. */
class LogcatSession(
    private val onEntry: (LogcatEntry) -> Unit,
    private val onStopped: (String?) -> Unit = {},
) : Closeable {

    @Volatile
    var filter: LogcatFilter = LogcatFilter()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var generation: Int = 0

    val isRunning: Boolean get() = process?.let { isProcessAlive(it) } == true

    @Synchronized
    fun start() {
        if (process?.let { isProcessAlive(it) } == true) return
        val builder = ProcessBuilder("/system/bin/logcat", "-v", "threadtime")
        builder.redirectErrorStream(true)
        val started = try {
            builder.start()
        } catch (t: Throwable) {
            onStopped(t.message ?: "logcat could not start")
            return
        }
        val current = ++generation
        process = started
        Thread({ readLoop(started, current) }, "likha-logcat-$current").apply {
            isDaemon = true
            start()
        }
    }

    private fun readLoop(p: Process, loopGeneration: Int) {
        var failure: String? = null
        try {
            p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (loopGeneration != generation) break
                    val entry = LogcatParser.parse(line)
                    if (filter.accept(entry)) onEntry(entry)
                }
            }
        } catch (_: IOException) {
        } finally {
            if (loopGeneration == generation) {
                if (p.exitValue() != 0) failure = "logcat exited with code ${p.exitValue()}"
                if (process === p) process = null
                onStopped(failure)
            }
        }
    }

    fun updateFilter(newFilter: LogcatFilter) {
        filter = newFilter
    }

    @Synchronized
    fun stop() {
        val p = process ?: return
        generation++
        process = null
        runCatching { p.destroy() }
    }

    @Synchronized
    override fun close() {
        stop()
    }

    companion object {
        /**
         * One-shot logcat snapshot for MCP. `logcat -d` usually only exposes this app's own logs
         * unless the device has granted log access; failures are returned as readable text.
         */
        fun readRecent(filter: LogcatFilter, limit: Int = 200): List<String> {
            val process = try {
                ProcessBuilder("/system/bin/logcat", "-d", "-v", "threadtime", "-t", "800")
                    .redirectErrorStream(true)
                    .start()
            } catch (t: Throwable) {
                return listOf("logcat unavailable: ${t.message}")
            }
            val matching = ArrayList<String>()
            val rawTail = ArrayDeque<String>()
            try {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        rawTail.addLast(line)
                        while (rawTail.size > 800) rawTail.removeFirst()
                        val entry = LogcatParser.parse(line)
                        if (entry.level != null && filter.accept(entry)) {
                            matching.add(line)
                            if (matching.size > 800) matching.removeAt(0)
                        }
                    }
                }
            } catch (t: Throwable) {
                runCatching { process.destroy() }
                return listOf("logcat read failed: ${t.message}")
            }
            runCatching { process.waitFor() }
            val max = limit.coerceIn(1, 1000)
            if (matching.isNotEmpty()) return matching.takeLast(max)
            // If the filter matched nothing but logcat itself failed, surface the raw error text.
            val errorish = rawTail.filter { it.isNotBlank() && (it.contains("--") || it.contains("failed", true) || it.contains("denied", true) || it.contains("invalid", true)) }
            return errorish.takeLast(max)
        }
    }

    private fun isProcessAlive(target: Process): Boolean = try {
        target.exitValue()
        false
    } catch (e: IllegalThreadStateException) {
        true
    }
}

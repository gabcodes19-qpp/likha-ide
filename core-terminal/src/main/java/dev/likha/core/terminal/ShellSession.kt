package dev.likha.core.terminal

import android.os.Build
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class CommandResult(
    val output: String,
    val exitCode: Int?,
    val timedOut: Boolean,
    val durationMs: Long,
)

/** One-shot shell command execution used by MCP `terminal_exec`. */
object ShellExecutor {
    fun execute(command: String, cwd: File, timeoutMs: Long = 20_000L): CommandResult {
        val started = System.currentTimeMillis()
        val limit = timeoutMs.coerceIn(1_000L, 120_000L)
        val process = try {
            ProcessBuilder("/system/bin/sh", "-c", command)
                .directory(cwd)
                .redirectErrorStream(true)
                .start()
        } catch (t: Throwable) {
            return CommandResult("Failed to start shell: ${t.message}", null, false, System.currentTimeMillis() - started)
        }
        val output = StringBuilder()
        val reader = Thread {
            try {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        if (output.length < MAX_OUTPUT_CHARS) {
                            output.append(line).append('\n')
                        }
                    }
                }
            } catch (_: IOException) {
            }
        }.apply {
            isDaemon = true
            name = "likha-exec-reader"
            start()
        }
        val deadline = started + limit
        var exitCode: Int? = null
        var timedOut = false
        while (System.currentTimeMillis() < deadline) {
            try {
                exitCode = process.exitValue()
                break
            } catch (_: IllegalThreadStateException) {
                Thread.sleep(40)
            }
        }
        if (exitCode == null) {
            timedOut = true
            terminate(process)
            runCatching { exitCode = process.exitValue() }
        }
        runCatching { reader.join(800) }
        if (output.length > MAX_OUTPUT_CHARS) {
            output.setLength(MAX_OUTPUT_CHARS)
            output.append("\n… output truncated")
        }
        return CommandResult(output.toString().trimEnd('\n'), exitCode, timedOut, System.currentTimeMillis() - started)
    }

    private fun terminate(process: Process) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) process.destroyForcibly() else process.destroy()
        }
        runCatching { process.destroy() }
    }

    private const val MAX_OUTPUT_CHARS = 128_000
}

/**
 * Persistent interactive `/system/bin/sh` session for the terminal tab. Commands are written to
 * stdin, output is streamed by a daemon reader, and a sentinel `printf` after every command keeps
 * the prompt's working directory in sync (including `cd`).
 */
class ShellSession(
    workDir: File,
    private val onOutput: (String) -> Unit,
    private val onCwd: (String) -> Unit = {},
    private val onExit: (Int) -> Unit = {},
) : Closeable {

    companion object {
        private const val CWD_PREFIX = "__LIKHA_CWD__"
        private const val CWD_SUFFIX = "__END__"
    }

    private val fallbackDir: File = if (workDir.isDirectory) workDir else File("/")
    private val sentinelCommand = "printf '$CWD_PREFIX%s$CWD_SUFFIX\\n' \"\$PWD\""

    @Volatile
    var cwd: String = fallbackDir.absolutePath
        private set

    @Volatile
    private var process: Process? = null

    @Volatile
    private var generation: Int = 0

    val isRunning: Boolean get() = process?.let { isProcessAlive(it) } == true

    @Synchronized
    fun start() {
        if (process?.let { isProcessAlive(it) } == true) return
        val dir = File(cwd).takeIf { it.isDirectory } ?: fallbackDir.takeIf { it.isDirectory } ?: File("/")
        val builder = ProcessBuilder("/system/bin/sh")
        builder.directory(dir)
        builder.redirectErrorStream(true)
        builder.environment()["TERM"] = "xterm-256color"
        builder.environment()["HOME"] = dir.absolutePath
        val started = try {
            builder.start()
        } catch (t: Throwable) {
            onOutput("Shell could not start: ${t.message}")
            return
        }
        val currentGeneration = ++generation
        process = started
        onCwd(cwd)
        Thread({ readLoop(started, currentGeneration) }, "likha-sh-reader-$currentGeneration").apply {
            isDaemon = true
            start()
        }
        sendRaw(started, sentinelCommand)
    }

    private fun readLoop(p: Process, loopGeneration: Int) {
        try {
            p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (line.startsWith(CWD_PREFIX) && line.endsWith(CWD_SUFFIX)) {
                        val path = line.removePrefix(CWD_PREFIX).removeSuffix(CWD_SUFFIX)
                        if (path.isNotBlank() && loopGeneration == generation) {
                            cwd = path
                            onCwd(path)
                        }
                    } else {
                        onOutput(line)
                    }
                }
            }
        } catch (_: IOException) {
        } finally {
            if (loopGeneration == generation) {
                val code = runCatching { p.exitValue() }.getOrDefault(-1)
                if (process === p) process = null
                onExit(code)
            }
        }
    }

    @Synchronized
    fun run(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        if (!isRunning) start()
        val p = process ?: return
        if (trimmed == "exit") {
            sendRaw(p, "exit")
            return
        }
        sendRaw(p, trimmed)
        sendRaw(p, sentinelCommand)
    }

    private fun sendRaw(p: Process, command: String) {
        try {
            p.outputStream.write((command + "\n").toByteArray(Charsets.UTF_8))
            p.outputStream.flush()
        } catch (e: IOException) {
            onOutput("Shell input failed: ${e.message}")
        }
    }

    /** Writes raw terminal input (TAB, ESC, arrow keys, Ctrl-C) without a trailing newline. */
    @Synchronized
    fun sendInput(raw: String) {
        val p = process ?: return
        try {
            p.outputStream.write(raw.toByteArray(Charsets.UTF_8))
            p.outputStream.flush()
        } catch (e: IOException) {
            onOutput("Shell input failed: ${e.message}")
        }
    }

    @Synchronized
    fun stop() {
        val p = process ?: return
        generation++
        process = null
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) p.destroyForcibly() else p.destroy()
        }
        runCatching { p.destroy() }
    }

    @Synchronized
    override fun close() {
        stop()
    }

    private fun isProcessAlive(target: Process): Boolean = try {
        target.exitValue()
        false
    } catch (e: IllegalThreadStateException) {
        true
    }
}

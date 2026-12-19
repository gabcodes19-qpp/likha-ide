package dev.likha.core.mcp

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.Collections
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Minimal HTTP/1.1 server implementing MCP Streamable HTTP on `POST /mcp` (JSON or SSE response)
 * and `GET /mcp` (persistent SSE stream with keep-alives). One request per POST connection,
 * bearer-token authentication, bounded body/header sizes and daemon worker threads.
 */
class McpHttpServer(
    private val port: Int,
    private val endpoint: McpEndpoint,
) {

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var running = false

    private val clients: MutableSet<Socket> = Collections.synchronizedSet(HashSet())
    private var executor: ExecutorService? = null

    val isRunning: Boolean get() = running
    val boundPort: Int get() = serverSocket?.localPort ?: port

    @Synchronized
    fun start() {
        if (running) return
        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(InetSocketAddress("0.0.0.0", port))
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
        serverSocket = socket
        running = true
        val pool = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "likha-mcp-conn").apply { isDaemon = true }
        }
        executor = pool
        pool.execute { acceptLoop(socket) }
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        val snapshot = synchronized(clients) { clients.toList() }
        for (client in snapshot) runCatching { client.close() }
        clients.clear()
        executor?.shutdownNow()
        executor = null
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running && !server.isClosed) {
            val client = try {
                server.accept()
            } catch (e: SocketException) {
                break
            } catch (e: IOException) {
                if (!running) break
                continue
            }
            if (!running) {
                runCatching { client.close() }
                break
            }
            clients.add(client)
            val pool = executor
            if (pool == null || pool.isShutdown) {
                clients.remove(client)
                runCatching { client.close() }
                break
            }
            runCatching {
                pool.execute {
                    try {
                        handleClient(client)
                    } finally {
                        clients.remove(client)
                        runCatching { client.close() }
                    }
                }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = HEADER_TIMEOUT_MS
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(' ').filter { it.isNotEmpty() }
            if (parts.size < 2) {
                writeJson(output, 400, McpJson.errorResponse(null, -32600, "Malformed HTTP request").toString())
                return
            }
            val method = parts[0].uppercase()
            val target = parts[1]
            val path = target.substringBefore('?')
            val query = if ('?' in target) target.substringAfter('?') else ""

            val headers = HashMap<String, String>()
            var headerBytes = 0
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                headerBytes += line.length
                if (headerBytes > MAX_HEADER_BYTES) {
                    writeJson(output, 431, McpJson.errorResponse(null, -32600, "Request headers too large").toString())
                    return
                }
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    headers[name] = headers[name]?.let { "$it, $value" } ?: value
                }
            }

            if (path != "/mcp") {
                writeJson(output, 404, McpJson.errorResponse(null, -32601, "Not found: use /mcp").toString())
                return
            }
            if (!endpoint.isAuthorized(headers["authorization"])) {
                writeUnauthorized(output)
                return
            }

            when (method) {
                "POST" -> handlePost(input, output, headers, query)
                "GET" -> handleGet(socket, output, headers)
                else -> writeJson(
                    output,
                    405,
                    McpJson.errorResponse(null, -32600, "Method not allowed; use POST or GET on /mcp").toString(),
                    extraHeaders = listOf("Allow: POST, GET"),
                )
            }
        } catch (e: IOException) {
            // Client disconnected or timed out; nothing to report.
        } catch (e: Exception) {
            // Never let a malformed connection kill the accept loop.
        }
    }

    private fun handlePost(input: InputStream, output: BufferedOutputStream, headers: Map<String, String>, query: String) {
        val length = headers["content-length"]?.trim()?.toIntOrNull()
        if (length == null || length < 0) {
            writeJson(output, 411, McpJson.errorResponse(null, -32600, "Content-Length is required").toString())
            return
        }
        if (length > MAX_BODY_BYTES) {
            writeJson(output, 413, McpJson.errorResponse(null, -32600, "Request body exceeds 2 MB").toString())
            return
        }
        val bodyBytes = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(bodyBytes, offset, length - offset)
            if (read < 0) break
            offset += read
        }
        if (offset < length) {
            writeJson(output, 400, McpJson.errorResponse(null, -32700, "Incomplete request body").toString())
            return
        }
        val reply = endpoint.handleBody(String(bodyBytes, Charsets.UTF_8))
        val accept = headers["accept"].orEmpty()
        val wantsSse = query.split('&').any { it == "stream=1" } ||
            (accept.contains("text/event-stream") && !accept.contains("application/json"))
        when {
            reply.httpStatus == 202 || reply.body == null -> {
                val head = "HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n"
                output.write(head.toByteArray(Charsets.UTF_8))
                output.flush()
            }
            wantsSse -> writeSseSingle(output, reply.body)
            else -> writeJson(output, reply.httpStatus, reply.body)
        }
    }

    private fun handleGet(socket: Socket, output: BufferedOutputStream, headers: Map<String, String>) {
        val accept = headers["accept"].orEmpty()
        if (!accept.contains("text/event-stream")) {
            writeJson(
                output,
                406,
                McpJson.errorResponse(null, -32600, "GET /mcp requires Accept: text/event-stream").toString(),
            )
            return
        }
        val head = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/event-stream; charset=utf-8\r\n" +
            "Cache-Control: no-cache, no-transform\r\n" +
            "Connection: keep-alive\r\n" +
            "X-Accel-Buffering: no\r\n\r\n"
        output.write(head.toByteArray(Charsets.UTF_8))
        output.write(": likha-mcp stream connected\n\n".toByteArray(Charsets.UTF_8))
        output.flush()
        socket.soTimeout = 0
        while (running && !socket.isClosed) {
            for (i in 0 until SSE_KEEPALIVE_SECONDS) {
                if (!running || socket.isClosed) return
                try {
                    Thread.sleep(1000L)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
            if (!running || socket.isClosed) return
            try {
                output.write(": keep-alive\n\n".toByteArray(Charsets.UTF_8))
                output.flush()
            } catch (e: IOException) {
                return
            }
        }
    }

    private fun writeUnauthorized(output: BufferedOutputStream) {
        val body = McpJson.errorResponse(null, -32001, "Unauthorized: send Authorization: Bearer <token>").toString()
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 401 Unauthorized\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "WWW-Authenticate: Bearer realm=\"likha-mcp\"\r\n" +
            "Connection: close\r\n\r\n"
        output.write(head.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun writeJson(output: BufferedOutputStream, status: Int, body: String, extraHeaders: List<String> = emptyList()) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val builder = StringBuilder()
        builder.append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n")
        builder.append("Content-Type: application/json; charset=utf-8\r\n")
        builder.append("Content-Length: ").append(bytes.size).append("\r\n")
        builder.append("Cache-Control: no-store\r\n")
        builder.append("Connection: close\r\n")
        for (header in extraHeaders) builder.append(header).append("\r\n")
        builder.append("\r\n")
        output.write(builder.toString().toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun writeSseSingle(output: BufferedOutputStream, json: String) {
        val head = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/event-stream; charset=utf-8\r\n" +
            "Cache-Control: no-cache\r\n" +
            "Connection: close\r\n\r\n"
        output.write(head.toByteArray(Charsets.UTF_8))
        output.write("event: message\ndata: $json\n\n".toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun readLine(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) break
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                buffer.write(b)
                if (buffer.size() > MAX_HEADER_BYTES) break
            }
        }
        if (buffer.size() == 0) {
            // Distinguish an empty line from EOF: rely on caller; empty header lines end loops.
            return ""
        }
        return String(buffer.toByteArray(), Charsets.UTF_8)
    }

    private fun reason(status: Int): String = when (status) {
        200 -> "OK"
        202 -> "Accepted"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        406 -> "Not Acceptable"
        411 -> "Length Required"
        413 -> "Payload Too Large"
        431 -> "Request Header Fields Too Large"
        else -> "Error"
    }

    companion object {
        const val MAX_HEADER_BYTES = 32 * 1024
        const val MAX_BODY_BYTES = 2 * 1024 * 1024
        const val HEADER_TIMEOUT_MS = 15_000
        const val SSE_KEEPALIVE_SECONDS = 15
    }
}

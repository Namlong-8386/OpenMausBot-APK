package com.openmausbot.android.shell

import android.util.Log
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Loopback-only HTTP/1.1 JSON bridge (127.0.0.1:18799) exposing NativeShellExecutor
 * to OpenMausBot's `android-shell-mcp.js` MCP server via Bearer / X-OMB-Token auth.
 */
class LocalShellHttpServer(
    private val executor: NativeShellExecutor,
    val port: Int = DEFAULT_PORT,
    val authToken: String = generateToken()
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var pool: ExecutorService? = null

    val baseUrl: String
        get() = "http://127.0.0.1:$port"

    val isRunning: Boolean
        get() = running.get()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val workers = Executors.newCachedThreadPool()
        pool = workers
        val socket = ServerSocket(port, 32, InetAddress.getByName("127.0.0.1"))
        socket.reuseAddress = true
        serverSocket = socket

        workers.execute {
            while (running.get()) {
                try {
                    val client = socket.accept()
                    workers.execute { handleClient(client) }
                } catch (_: Throwable) {
                    if (running.get()) {
                        Log.w(TAG, "Accept interrupted on port $port")
                    }
                }
            }
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
        }
        serverSocket = null
        pool?.shutdownNow()
        pool = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 60_000
            val input = BufferedInputStream(client.getInputStream())
            val output = client.getOutputStream()

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                writeJson(output, 400, JSONObject().put("error", "Malformed request"))
                return
            }
            val method = parts[0].uppercase()
            val rawTarget = parts[1]
            val qIndex = rawTarget.indexOf('?')
            val path = if (qIndex >= 0) rawTarget.substring(0, qIndex) else rawTarget
            val query = if (qIndex >= 0) parseQuery(rawTarget.substring(qIndex + 1)) else emptyMap()

            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }

            if (method == "OPTIONS") {
                writeJson(output, 204, null)
                return
            }

            val normalizedPath = path
                .replaceFirst(Regex("^/api/shell"), "/v1/shell")

            if (normalizedPath != "/v1/shell/health" && !isAuthorized(headers)) {
                writeJson(output, 401, JSONObject().put("error", "Unauthorized"))
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_BODY_BYTES) ?: 0
            val bodyText = if (contentLength > 0) readExact(input, contentLength).toString(Charsets.UTF_8) else ""
            val bodyJson = if (bodyText.isNotBlank()) {
                try {
                    JSONObject(bodyText)
                } catch (_: Throwable) {
                    writeJson(output, 400, JSONObject().put("error", "Invalid JSON body"))
                    return
                }
            } else {
                JSONObject()
            }

            try {
                dispatch(method, normalizedPath, query, bodyJson, output)
            } catch (e: IllegalArgumentException) {
                writeJson(output, 400, JSONObject().put("error", e.message ?: "Bad request"))
            } catch (t: Throwable) {
                Log.e(TAG, "Error handling $method $normalizedPath", t)
                writeJson(output, 500, JSONObject().put("error", t.message ?: "Internal server error"))
            }
        }
    }

    private fun dispatch(
        method: String,
        path: String,
        query: Map<String, String>,
        body: JSONObject,
        output: OutputStream
    ) {
        when {
            method == "GET" && path == "/v1/shell/health" -> {
                val res = JSONObject()
                    .put("ok", true)
                    .put("shell", executor.bootstrap.resolveShellExecutable())
                    .put("home", executor.bootstrap.homeDir.absolutePath)
                    .put("workspace", executor.bootstrap.workspaceDir.absolutePath)
                    .put("bootstrapInstalled", executor.bootstrap.isBootstrapInstalled())
                    .put("nodeInstalled", executor.bootstrap.isNodeInstalled())
                    .put("sessions", JSONArray(executor.listSessions()))
                writeJson(output, 200, res)
            }

            method == "POST" && path == "/v1/shell/exec" -> {
                val command = body.optString("command", "")
                if (command.isBlank()) {
                    writeJson(output, 400, JSONObject().put("error", "Missing command"))
                    return
                }
                val cwd = body.optString("cwd", "").ifBlank { null }
                val timeoutMs = body.optLong("timeoutMs", body.optLong("timeout_ms", 30_000L))
                val started = System.currentTimeMillis()
                val result = runBlocking { executor.exec(command, cwd, timeoutMs) }
                val durationMs = System.currentTimeMillis() - started
                val res = JSONObject()
                    .put("ok", result.ok)
                    .put("exitCode", result.exitCode)
                    .put("stdout", result.stdout)
                    .put("stderr", result.stderr)
                    .put("timedOut", result.timedOut)
                    .put("durationMs", durationMs)
                writeJson(output, 200, res)
            }

            method == "GET" && path == "/v1/shell/sessions" -> {
                val arr = JSONArray()
                for (id in executor.listSessions()) {
                    arr.put(JSONObject().put("id", id).put("alive", true))
                }
                writeJson(output, 200, JSONObject().put("sessions", arr))
            }

            method == "POST" && path == "/v1/shell/sessions" -> {
                val cwd = body.optString("cwd", "").ifBlank { null }
                val id = executor.createSession(cwd)
                val initialCmd = body.optString("command", "")
                if (initialCmd.isNotBlank()) {
                    executor.writeSession(id, if (initialCmd.endsWith("\n")) initialCmd else "$initialCmd\n")
                }
                writeJson(output, 200, JSONObject().put("ok", true).put("id", id))
            }

            method == "POST" && path.startsWith("/v1/shell/sessions/") && path.endsWith("/write") -> {
                val id = path.removePrefix("/v1/shell/sessions/").removeSuffix("/write")
                val inputText = body.optString("input", "")
                val enter = body.optBoolean("enter", false)
                executor.writeSession(id, if (enter && !inputText.endsWith("\n")) "$inputText\n" else inputText)
                writeJson(output, 200, JSONObject().put("ok", true))
            }

            method == "GET" && path.startsWith("/v1/shell/sessions/") && path.endsWith("/read") -> {
                val id = path.removePrefix("/v1/shell/sessions/").removeSuffix("/read")
                val tailChars = query["tailChars"]?.toIntOrNull() ?: 8192
                val text = executor.readSession(id, tailChars)
                writeJson(output, 200, JSONObject().put("ok", true).put("id", id).put("output", text))
            }

            method == "DELETE" && path.startsWith("/v1/shell/sessions/") -> {
                val id = path.removePrefix("/v1/shell/sessions/")
                executor.killSession(id)
                writeJson(output, 200, JSONObject().put("ok", true))
            }

            method == "POST" && path == "/v1/shell/files/read" -> {
                val filePath = body.optString("path", "")
                val content = executor.readFile(filePath)
                writeJson(output, 200, JSONObject().put("ok", true).put("path", filePath).put("content", content))
            }

            method == "POST" && path == "/v1/shell/files/write" -> {
                val filePath = body.optString("path", "")
                val content = body.optString("content", "")
                executor.writeFile(filePath, content)
                writeJson(output, 200, JSONObject().put("ok", true).put("path", filePath).put("bytes", content.toByteArray().size))
            }

            method == "POST" && path == "/v1/shell/files/list" -> {
                val dirPath = body.optString("path", "")
                val entries = executor.listFiles(dirPath)
                writeJson(output, 200, JSONObject().put("ok", true).put("path", dirPath).put("entries", JSONArray(entries)))
            }

            else -> {
                writeJson(output, 404, JSONObject().put("error", "Not found: $method $path"))
            }
        }
    }

    private fun isAuthorized(headers: Map<String, String>): Boolean {
        val bearer = headers["authorization"]?.removePrefix("Bearer ")?.trim()
        val xToken = headers["x-omb-token"]?.trim()
        return bearer == authToken || xToken == authToken
    }

    private fun readLine(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream(128)
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else out.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            out.write(b)
            prev = b
        }
    }

    private fun readExact(input: BufferedInputStream, length: Int): ByteArray {
        val buf = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = input.read(buf, offset, length - offset)
            if (n <= 0) break
            offset += n
        }
        return if (offset == length) buf else buf.copyOf(offset)
    }

    private fun parseQuery(qs: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (pair in qs.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val k = if (eq >= 0) pair.substring(0, eq) else pair
            val v = if (eq >= 0) pair.substring(eq + 1) else ""
            map[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
        }
        return map
    }

    private fun writeJson(output: OutputStream, status: Int, json: JSONObject?) {
        val reason = when (status) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            else -> "Internal Server Error"
        }
        val bodyBytes = json?.toString()?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(header.toByteArray(Charsets.US_ASCII))
        if (bodyBytes.isNotEmpty()) {
            output.write(bodyBytes)
        }
        output.flush()
    }

    companion object {
        private const val TAG = "LocalShellHttpServer"
        const val DEFAULT_PORT = 18799
        private const val MAX_BODY_BYTES = 8 * 1024 * 1024

        fun generateToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}

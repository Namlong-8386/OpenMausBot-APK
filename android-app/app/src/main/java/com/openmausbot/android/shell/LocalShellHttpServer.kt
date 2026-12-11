package com.openmausbot.android.shell

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local-only HTTP/1.1 AI Shell Bridge bound strictly to 127.0.0.1:18799.
 * Implements the full /v1/shell/ contract for OpenMausBot's android_shell MCP server
 * (plus /api/shell/ compatibility aliases).
 */
class LocalShellHttpServer(
    private val port: Int = DEFAULT_PORT,
    val authToken: String,
    private val service: ShellService
) {
    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool()
    private var serverSocket: ServerSocket? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        executor.execute {
            try {
                val ss = ServerSocket(port, 32, InetAddress.getByName("127.0.0.1"))
                serverSocket = ss
                Log.i(TAG, "LocalShellHttpServer listening on 127.0.0.1:$port")
                while (running.get()) {
                    val client = try { ss.accept() } catch (_: Throwable) { break }
                    executor.execute { handleClient(client) }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to bind LocalShellHttpServer on 127.0.0.1:$port", t)
                running.set(false)
            }
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        try { serverSocket?.close() } catch (_: Throwable) {}
        serverSocket = null
        executor.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 35_000
            val input = BufferedInputStream(s.getInputStream())
            val output = BufferedOutputStream(s.getOutputStream())

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val fullTarget = parts[1]
            val rawPath = fullTarget.substringBefore("?")
            val queryStr = fullTarget.substringAfter("?", "")

            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] =
                        line.substring(idx + 1).trim()
                }
            }

            if (method == "OPTIONS") {
                writeJson(output, 204, "")
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_BODY_BYTES) ?: 0
            val bodyBytes = ByteArray(contentLength)
            var readTotal = 0
            while (readTotal < contentLength) {
                val r = input.read(bodyBytes, readTotal, contentLength - readTotal)
                if (r <= 0) break
                readTotal += r
            }
            val bodyStr = String(bodyBytes, 0, readTotal, Charsets.UTF_8)

            // Open loopback health routes
            if (method == "GET" && (rawPath == "/health" || rawPath == "/v1/shell/health")) {
                val json = JSONObject().apply {
                    put("ok", true)
                    put("service", "OpenMausBot-Android-ShellBridge")
                    put("port", port)
                    put("shell", service.bootstrap.resolveShellExecutable())
                    put("nativePty", PtyNative.isLoaded)
                    put("bootstrapInstalled", service.bootstrap.isBootstrapInstalled())
                    put("nodeInstalled", service.bootstrap.isNodeInstalled())
                    put("aiShellEnabled", service.shellExecutor.aiShellEnabled)
                    put("prefix", service.bootstrap.prefixDir.absolutePath)
                    put("home", service.bootstrap.homeDir.absolutePath)
                    put("workspace", service.bootstrap.workspaceDir.absolutePath)
                    put("sessions", service.listSessions().size)
                }
                writeJson(output, 200, json.toString())
                return
            }

            val providedToken = headers["x-omb-token"]
                ?: headers["authorization"]?.removePrefix("Bearer ")?.trim()
            if (providedToken != authToken) {
                writeJson(output, 401, JSONObject().put("error", "Unauthorized: missing or invalid token").toString())
                return
            }

            // Normalize /api/shell/ -> /v1/shell/
            val path = if (rawPath.startsWith("/api/shell/")) {
                "/v1/shell/" + rawPath.removePrefix("/api/shell/")
            } else {
                rawPath
            }

            try {
                dispatchApi(method, path, queryStr, bodyStr, output)
            } catch (t: Throwable) {
                Log.e(TAG, "API error on $method $path", t)
                writeJson(output, 500, JSONObject().put("error", t.message ?: "Internal error").toString())
            }
        }
    }

    private fun dispatchApi(
        method: String,
        path: String,
        queryStr: String,
        bodyStr: String,
        output: BufferedOutputStream
    ) {
        when {
            method == "POST" && path == "/v1/shell/exec" -> {
                val req = if (bodyStr.isBlank()) JSONObject() else JSONObject(bodyStr)
                val cmd = req.optString("command", "")
                if (cmd.isBlank()) {
                    writeJson(output, 400, JSONObject().put("error", "Missing 'command'").toString())
                    return
                }
                val cwd = req.optString("cwd", "").ifBlank { null }
                val timeoutMs = req.optLong("timeoutMs", ShellExecutor.DEFAULT_TIMEOUT_MS)
                val envMap = mutableMapOf<String, String>()
                req.optJSONObject("env")?.let { envObj ->
                    val keys = envObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (k != "OMB_ANDROID_SHELL_TOKEN") {
                            envMap[k] = envObj.optString(k, "")
                        }
                    }
                }
                val result = runBlocking {
                    service.shellExecutor.exec(cmd, cwd, timeoutMs, envMap)
                }
                val json = result.toJson().apply {
                    put("truncated", result.stdout.length >= ShellExecutor.MAX_OUTPUT_BYTES)
                }
                writeJson(output, 200, json.toString())
            }

            method == "GET" && path == "/v1/shell/sessions" -> {
                val arr = JSONArray()
                service.listSessions().forEach { s ->
                    arr.put(JSONObject().apply {
                        put("id", s.id)
                        put("title", s.title)
                        put("pid", s.pid)
                        put("alive", s.isRunning)
                        put("running", s.isRunning)
                        put("exitCode", s.exitCode ?: JSONObject.NULL)
                    })
                }
                writeJson(output, 200, JSONObject().put("sessions", arr).toString())
            }

            method == "POST" && path == "/v1/shell/sessions" -> {
                val req = if (bodyStr.isBlank()) JSONObject() else JSONObject(bodyStr)
                val title = req.optString("title", "").ifBlank { null }
                val cwd = req.optString("cwd", "").ifBlank { null }
                val session = service.createSession(title = title, cwd = cwd)
                val initialCmd = req.optString("command", "")
                if (initialCmd.isNotBlank()) {
                    session.write(if (initialCmd.endsWith("\n")) initialCmd else "$initialCmd\n")
                }
                writeJson(output, 201, JSONObject().apply {
                    put("id", session.id)
                    put("title", session.title)
                    put("cwd", cwd ?: service.bootstrap.workspaceDir.absolutePath)
                    put("pid", session.pid)
                    put("alive", session.isRunning)
                }.toString())
            }

            method == "POST" && path.startsWith("/v1/shell/sessions/") && path.endsWith("/write") -> {
                val id = path.removePrefix("/v1/shell/sessions/").removeSuffix("/write")
                val session = service.getSession(id)
                if (session == null) {
                    writeJson(output, 404, JSONObject().put("error", "Session not found").toString())
                    return
                }
                val req = if (bodyStr.isBlank()) JSONObject() else JSONObject(bodyStr)
                val data = req.optString("input", req.optString("data", ""))
                val enter = req.optBoolean("enter", false)
                session.write(if (enter && !data.endsWith("\n")) "$data\n" else data)
                writeJson(output, 200, JSONObject().put("ok", true).toString())
            }

            method == "GET" && path.startsWith("/v1/shell/sessions/") &&
                (path.endsWith("/read") || path.endsWith("/output")) -> {
                val id = path.removePrefix("/v1/shell/sessions/")
                    .removeSuffix("/read")
                    .removeSuffix("/output")
                val session = service.getSession(id)
                if (session == null) {
                    writeJson(output, 404, JSONObject().put("error", "Session not found").toString())
                    return
                }
                val tailLines = parseQueryInt(queryStr, "tailLines", 200).coerceIn(1, 2000)
                val full = session.getTranscript()
                val lines = full.lines()
                val tailed = if (lines.size > tailLines) lines.takeLast(tailLines).joinToString("\n") else full
                writeJson(output, 200, JSONObject().apply {
                    put("id", session.id)
                    put("alive", session.isRunning)
                    put("running", session.isRunning)
                    put("output", tailed)
                }.toString())
            }

            method == "POST" && path == "/v1/shell/files/read" -> {
                val req = JSONObject(bodyStr)
                val file = resolveSafePath(req.optString("path", ""))
                if (!file.exists() || !file.isFile) {
                    writeJson(output, 404, JSONObject().put("error", "File not found: ${file.absolutePath}").toString())
                    return
                }
                if (file.length() > MAX_FILE_READ_BYTES) {
                    writeJson(output, 400, JSONObject().put("error", "File exceeds 5MB limit").toString())
                    return
                }
                val encoding = req.optString("encoding", "utf-8").lowercase()
                val content = if (encoding == "base64") {
                    Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                } else {
                    file.readText(Charsets.UTF_8)
                }
                writeJson(output, 200, JSONObject().apply {
                    put("path", file.absolutePath)
                    put("content", content)
                    put("size", file.length())
                }.toString())
            }

            method == "POST" && path == "/v1/shell/files/write" -> {
                val req = JSONObject(bodyStr)
                val file = resolveSafePath(req.optString("path", ""))
                val overwrite = req.optBoolean("overwrite", true)
                if (file.exists() && !overwrite) {
                    writeJson(output, 400, JSONObject().put("error", "File already exists and overwrite=false").toString())
                    return
                }
                file.parentFile?.mkdirs()
                val content = req.optString("content", "")
                val bytes = content.toByteArray(Charsets.UTF_8)
                file.writeBytes(bytes)
                writeJson(output, 200, JSONObject().apply {
                    put("path", file.absolutePath)
                    put("bytes", bytes.size)
                }.toString())
            }

            method == "POST" && path == "/v1/shell/files/list" -> {
                val req = if (bodyStr.isBlank()) JSONObject() else JSONObject(bodyStr)
                val dir = resolveSafePath(req.optString("path", "").ifBlank { service.bootstrap.workspaceDir.absolutePath })
                if (!dir.exists() || !dir.isDirectory) {
                    writeJson(output, 404, JSONObject().put("error", "Directory not found: ${dir.absolutePath}").toString())
                    return
                }
                val arr = JSONArray()
                (dir.listFiles() ?: emptyArray()).sortedBy { it.name }.forEach { f ->
                    arr.put(JSONObject().apply {
                        put("name", f.name)
                        put("type", if (f.isDirectory) "dir" else "file")
                        put("size", if (f.isFile) f.length() else 0L)
                    })
                }
                writeJson(output, 200, JSONObject().apply {
                    put("path", dir.absolutePath)
                    put("entries", arr)
                }.toString())
            }

            method == "GET" && path == "/v1/shell/bootstrap/status" -> {
                writeJson(output, 200, JSONObject().apply {
                    put("installed", service.bootstrap.isBootstrapInstalled())
                    put("nodeInstalled", service.bootstrap.isNodeInstalled())
                    put("arch", service.bootstrap.detectTermuxArch())
                    put("prefix", service.bootstrap.prefixDir.absolutePath)
                    put("installing", service.isBootstrapInstalling)
                    put("statusMessage", service.lastBootstrapStatus)
                }.toString())
            }

            method == "POST" && path == "/v1/shell/bootstrap/install" -> {
                val started = service.triggerBootstrapInstall()
                writeJson(output, 202, JSONObject().apply {
                    put("started", started)
                    put("statusMessage", service.lastBootstrapStatus)
                }.toString())
            }

            else -> {
                writeJson(output, 404, JSONObject().put("error", "Not found: $method $path").toString())
            }
        }
    }

    private fun resolveSafePath(raw: String): File {
        val trimmed = raw.trim()
        val expanded = when {
            trimmed.isEmpty() -> service.bootstrap.workspaceDir.absolutePath
            trimmed.startsWith("~") -> service.bootstrap.homeDir.absolutePath + trimmed.removePrefix("~")
            trimmed.startsWith("/") -> trimmed
            else -> File(service.bootstrap.workspaceDir, trimmed).absolutePath
        }
        return File(expanded)
    }

    private fun parseQueryInt(query: String, key: String, defaultVal: Int): Int {
        if (query.isBlank()) return defaultVal
        for (pair in query.split("&")) {
            val kv = pair.split("=", limit = 2)
            if (kv.size == 2 && kv[0] == key) {
                return kv[1].toIntOrNull() ?: defaultVal
            }
        }
        return defaultVal
    }

    private fun readLine(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            baos.write(b)
            prev = b
        }
    }

    private fun writeJson(output: BufferedOutputStream, status: Int, body: String) {
        val reason = when (status) {
            200 -> "OK"
            201 -> "Created"
            202 -> "Accepted"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            else -> "Internal Server Error"
        }
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: Content-Type, Authorization, X-OMB-Token\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.UTF_8))
        if (bodyBytes.isNotEmpty()) {
            output.write(bodyBytes)
        }
        output.flush()
    }

    companion object {
        private const val TAG = "LocalShellHttpServer"
        const val DEFAULT_PORT = 18799
        private const val MAX_BODY_BYTES = 5 * 1024 * 1024
        private const val MAX_FILE_READ_BYTES = 5 * 1024 * 1024L
    }
}

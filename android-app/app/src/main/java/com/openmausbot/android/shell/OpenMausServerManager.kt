package com.openmausbot.android.shell

import android.content.Context
import android.util.Log
import com.openmausbot.android.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

sealed class ServerState {
    data object Idle : ServerState()
    data class Booting(val step: String, val progress: Float) : ServerState()
    data class Running(val url: String, val shellBridgeUrl: String) : ServerState()
    data class Error(val message: String) : ServerState()
}

/**
 * Manages the genuine OpenMausBot server lifecycle on Android:
 *  1. Extracts bundled `assets/openmausbot/web.tar.gz` and `assets/openmausbot/server.tar.gz`
 *  2. Ensures Termux bootstrap (`ai.mausbot` byte-relocated) is installed
 *  3. Ensures `nodejs` is installed via Termux `pkg`
 *  4. Starts `LocalShellHttpServer` (127.0.0.1:18799) for AI Shell MCP calls
 *  5. Launches real OpenMausBot Node server at http://127.0.0.1:8799 with OMB_STATIC_DIR + OMB_ANDROID_SHELL_URL
 */
class OpenMausServerManager(
    context: Context,
    val port: Int = DEFAULT_PORT
) {
    private val appContext = context.applicationContext
    val bootstrap = TermuxBootstrapManager(appContext)
    val shellExecutor = NativeShellExecutor(bootstrap)
    val shellBridge = LocalShellHttpServer(shellExecutor)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val starting = AtomicBoolean(false)

    @Volatile
    private var nodeProcess: Process? = null
    private var bootJob: Job? = null

    private val _state = MutableStateFlow<ServerState>(ServerState.Idle)
    val state: StateFlow<ServerState> = _state.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    val serverUrl: String
        get() = "http://127.0.0.1:$port"

    fun startAsync() {
        if (_state.value is ServerState.Running) return
        if (!starting.compareAndSet(false, true)) return
        bootJob = scope.launch {
            try {
                bootSequence()
            } catch (t: Throwable) {
                Log.e(TAG, "OpenMausBot server boot failed", t)
                appendLog("[ERROR] ${t.message ?: t.javaClass.simpleName}")
                _state.value = ServerState.Error(t.message ?: "Khởi động server OpenMausBot thất bại")
            } finally {
                starting.set(false)
            }
        }
    }

    fun restartAsync() {
        stopNodeProcess()
        _state.value = ServerState.Idle
        startAsync()
    }

    fun stop() {
        bootJob?.cancel()
        bootJob = null
        stopNodeProcess()
        shellBridge.stop()
        shellExecutor.closeAll()
        _state.value = ServerState.Idle
        scope.cancel()
    }

    private suspend fun bootSequence() {
        bootstrap.ensureBaseDirs()

        // Step 1: Extract genuine OpenMausBot web & server bundles
        _state.value = ServerState.Booting("Đang giải nén mã nguồn OpenMausBot gốc...", 0.15f)
        extractBundlesIfNeeded()

        // Step 2: Ensure Termux bootstrap
        if (!bootstrap.isBootstrapInstalled()) {
            _state.value = ServerState.Booting("Đang tải và cài đặt Termux Bootstrap...", 0.35f)
            val res = bootstrap.installBootstrap { msg ->
                appendLog("[bootstrap] $msg")
                _state.value = ServerState.Booting(msg, 0.45f)
            }
            if (res.isFailure) {
                throw IllegalStateException(
                    "Cài Termux bootstrap thất bại: ${res.exceptionOrNull()?.message}"
                )
            }
        } else {
            appendLog("[bootstrap] Termux bootstrap đã sẵn sàng")
        }

        // Step 3: Ensure Node.js inside Termux
        if (!bootstrap.isNodeInstalled()) {
            _state.value = ServerState.Booting("Đang cài đặt Node.js trong Termux...", 0.65f)
            installNodeJs()
        } else {
            appendLog("[node] Node.js đã sẵn sàng")
        }

        // Step 4: Start LocalShellHttpServer (127.0.0.1:18799)
        _state.value = ServerState.Booting("Đang bật cầu nối AI Shell Bridge...", 0.80f)
        if (!shellBridge.isRunning) {
            shellBridge.start()
        }
        appendLog("[bridge] AI Shell Bridge online tại ${shellBridge.baseUrl}")

        // Step 5: Launch real OpenMausBot Node server on 127.0.0.1:8799
        _state.value = ServerState.Booting("Đang khởi chạy máy chủ OpenMausBot...", 0.90f)
        launchNodeServer()

        // Step 6: Wait until HTTP endpoint responds
        val ready = waitForServerReady(timeoutMs = 35_000L)
        if (!ready) {
            throw IllegalStateException("Máy chủ OpenMausBot không phản hồi trên cổng $port sau 35 giây")
        }
        appendLog("[server] OpenMausBot đã sẵn sàng tại $serverUrl")
        _state.value = ServerState.Running(url = serverUrl, shellBridgeUrl = shellBridge.baseUrl)
    }

    private suspend fun extractBundlesIfNeeded() = withContext(Dispatchers.IO) {
        val baseDir = bootstrap.openMausServerDir
        val stampFile = File(baseDir, ".bundle_version")
        val expectedStamp = "${BuildConfig.VERSION_CODE}-${BuildConfig.VERSION_NAME}"
        val webDir = File(baseDir, "dist")
        val serverDir = File(baseDir, "dist-server")

        val alreadyExtracted = stampFile.exists() &&
            stampFile.readText().trim() == expectedStamp &&
            findStaticDir(webDir) != null &&
            findServerEntry(serverDir) != null

        if (alreadyExtracted) {
            appendLog("[assets] Bundle OpenMausBot $expectedStamp đã giải nén sẵn")
            return@withContext
        }

        val assetNames = try {
            appContext.assets.list("openmausbot")?.toSet() ?: emptySet()
        } catch (_: Throwable) {
            emptySet()
        }

        if ("web.tar.gz" in assetNames) {
            appendLog("[assets] Giải nén openmausbot/web.tar.gz...")
            webDir.deleteRecursively()
            webDir.mkdirs()
            appContext.assets.open("openmausbot/web.tar.gz").use { stream ->
                extractTarGz(stream, webDir)
            }
        }
        if ("server.tar.gz" in assetNames) {
            appendLog("[assets] Giải nén openmausbot/server.tar.gz...")
            serverDir.deleteRecursively()
            serverDir.mkdirs()
            appContext.assets.open("openmausbot/server.tar.gz").use { stream ->
                extractTarGz(stream, serverDir)
            }
        }

        if (findServerEntry(serverDir) == null) {
            throw IllegalStateException("Thiếu assets/openmausbot/server.tar.gz trong APK")
        }
        stampFile.writeText(expectedStamp)
        appendLog("[assets] Giải nén hoàn tất ($expectedStamp)")
    }

    private suspend fun installNodeJs() = withContext(Dispatchers.IO) {
        val shell = bootstrap.resolveShellExecutable()
        val pb = ProcessBuilder(
            shell,
            "-c",
            "DEBIAN_FRONTEND=noninteractive pkg update -y && pkg install -y nodejs"
        ).apply {
            directory(bootstrap.homeDir)
            redirectErrorStream(true)
            environment().clear()
            environment().putAll(bootstrap.buildEnvironment())
        }
        val proc = pb.start()
        proc.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if (line.isNotBlank()) {
                    appendLog("[pkg] $line")
                }
            }
        }
        val code = proc.waitFor()
        if (code != 0 || !bootstrap.isNodeInstalled()) {
            throw IllegalStateException("Cài đặt Node.js thất bại (exit=$code)")
        }
        appendLog("[pkg] Cài đặt Node.js thành công")
    }

    private fun launchNodeServer() {
        stopNodeProcess()

        val baseDir = bootstrap.openMausServerDir
        val webDir = findStaticDir(File(baseDir, "dist")) ?: File(baseDir, "dist")
        val serverEntry = findServerEntry(File(baseDir, "dist-server"))
            ?: throw IllegalStateException("Không tìm thấy desktop-entry.mjs hoặc index.js")
        val serverRoot = serverEntry.parentFile ?: File(baseDir, "dist-server")
        val dataDir = File(baseDir, "data").apply { mkdirs() }
        val compileCacheDir = File(baseDir, "compile-cache").apply { mkdirs() }

        val nodeBin = File(bootstrap.binDir, "node").absolutePath
        val env = bootstrap.buildEnvironment(
            mapOf(
                "OMB_PORT" to port.toString(),
                "OMB_STATIC_DIR" to webDir.absolutePath,
                "OMB_USER_DATA" to dataDir.absolutePath,
                "OMB_RESOURCES_PATH" to serverRoot.absolutePath,
                "OMB_SERVER_COMPILE_CACHE" to compileCacheDir.absolutePath,
                "OMB_LOCAL_VM" to "0",
                "OMB_ANDROID_SHELL_URL" to shellBridge.baseUrl,
                "OMB_ANDROID_SHELL_TOKEN" to shellBridge.authToken,
                "OMB_ANDROID_DIRECT_SHELL" to "1",
                "NODE_OPTIONS" to "--max-old-space-size=512"
            )
        )

        appendLog("[node] Khởi chạy $nodeBin ${serverEntry.name} trên cổng $port")
        val pb = ProcessBuilder(nodeBin, serverEntry.absolutePath).apply {
            directory(serverRoot)
            redirectErrorStream(true)
            environment().clear()
            environment().putAll(env)
        }
        val proc = pb.start()
        nodeProcess = proc

        scope.launch {
            try {
                proc.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (line.isNotBlank()) appendLog("[server] $line")
                    }
                }
            } catch (_: Throwable) {
            }
            val exitCode = try {
                proc.waitFor()
            } catch (_: Throwable) {
                -1
            }
            if (nodeProcess === proc && isActive) {
                appendLog("[server] Node server dừng bất ngờ (exit=$exitCode)")
                _state.value = ServerState.Error("Máy chủ OpenMausBot đã dừng (exit=$exitCode)")
            }
        }
    }

    private suspend fun waitForServerReady(timeoutMs: Long): Boolean = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val proc = nodeProcess
            if (proc != null && !proc.isAlive) return@withContext false
            if (probeUrl("$serverUrl/.well-known/openmausbot/environment") || probeUrl("$serverUrl/")) {
                return@withContext true
            }
            delay(400)
        }
        false
    }

    private fun probeUrl(urlStr: String): Boolean {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 1000
                readTimeout = 1000
                requestMethod = "GET"
            }
            val code = conn.responseCode
            conn.disconnect()
            code in 200..499
        } catch (_: Throwable) {
            false
        }
    }

    private fun stopNodeProcess() {
        val proc = nodeProcess
        nodeProcess = null
        if (proc != null) {
            try {
                proc.destroy()
                if (proc.isAlive) proc.destroyForcibly()
            } catch (_: Throwable) {
            }
        }
    }

    private fun findStaticDir(root: File): File? {
        if (File(root, "index.html").isFile) return root
        val nested = File(root, "dist")
        if (File(nested, "index.html").isFile) return nested
        return null
    }

    private fun findServerEntry(root: File): File? {
        val candidates = listOf(
            File(root, "desktop-entry.mjs"),
            File(root, "index.js"),
            File(root, "dist-server/desktop-entry.mjs"),
            File(root, "dist-server/index.js")
        )
        return candidates.firstOrNull { it.isFile }
    }

    private fun appendLog(line: String) {
        val current = _logs.value
        val next = if (current.size >= MAX_LOG_LINES) current.drop(current.size - MAX_LOG_LINES + 1) + line else current + line
        _logs.value = next
    }

    /**
     * Zero-dependency POSIX/USTAR `.tar.gz` extractor for Android assets.
     */
    private fun extractTarGz(rawStream: InputStream, targetDir: File) {
        val canonicalTarget = targetDir.canonicalFile
        GZIPInputStream(BufferedInputStream(rawStream, 65536)).use { tar ->
            val header = ByteArray(512)
            val copyBuf = ByteArray(16384)
            var longName: String? = null

            while (true) {
                if (!readFully(tar, header, 512)) break
                if (header.all { it == 0.toByte() }) break

                val rawName = readCString(header, 0, 100)
                val prefix = readCString(header, 345, 155)
                val typeFlag = header[156].toInt().toChar()
                val size = parseOctal(header, 124, 12)

                val entryName = longName ?: if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
                longName = null

                if (typeFlag == 'L') {
                    val nameBytes = ByteArray(size.toInt())
                    readFully(tar, nameBytes, nameBytes.size)
                    longName = String(nameBytes, Charsets.UTF_8).trimEnd('\u0000', '\n')
                    skipPadding(tar, size)
                    continue
                }

                val cleanPath = entryName.removePrefix("./").trimStart('/')
                if (cleanPath.isEmpty() || cleanPath.contains("..")) {
                    skipFully(tar, size)
                    skipPadding(tar, size)
                    continue
                }

                val outFile = File(canonicalTarget, cleanPath).canonicalFile
                if (!outFile.path.startsWith(canonicalTarget.path)) {
                    skipFully(tar, size)
                    skipPadding(tar, size)
                    continue
                }

                when (typeFlag) {
                    '5' -> {
                        outFile.mkdirs()
                        skipFully(tar, size)
                    }
                    '0', '\u0000' -> {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var remaining = size
                            while (remaining > 0) {
                                val toRead = minOf(copyBuf.size.toLong(), remaining).toInt()
                                val n = tar.read(copyBuf, 0, toRead)
                                if (n <= 0) break
                                fos.write(copyBuf, 0, n)
                                remaining -= n
                            }
                        }
                    }
                    else -> {
                        skipFully(tar, size)
                    }
                }
                skipPadding(tar, size)
            }
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray, len: Int): Boolean {
        var offset = 0
        while (offset < len) {
            val n = input.read(buf, offset, len - offset)
            if (n < 0) return false
            offset += n
        }
        return true
    }

    private fun skipFully(input: InputStream, bytes: Long) {
        var rem = bytes
        val sink = ByteArray(4096)
        while (rem > 0) {
            val n = input.read(sink, 0, minOf(sink.size.toLong(), rem).toInt())
            if (n <= 0) break
            rem -= n
        }
    }

    private fun skipPadding(input: InputStream, size: Long) {
        val mod = (size % 512L).toInt()
        if (mod != 0) {
            skipFully(input, (512 - mod).toLong())
        }
    }

    private fun readCString(buf: ByteArray, offset: Int, maxLen: Int): String {
        var end = offset
        val limit = offset + maxLen
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun parseOctal(buf: ByteArray, offset: Int, len: Int): Long {
        var result = 0L
        val end = offset + len
        for (i in offset until end) {
            val b = buf[i].toInt()
            if (b == 0 || b == ' '.code) {
                if (result > 0) break
                continue
            }
            if (b in '0'.code..'7'.code) {
                result = (result shl 3) + (b - '0'.code)
            }
        }
        return result
    }

    companion object {
        private const val TAG = "OpenMausServerManager"
        const val DEFAULT_PORT = 8799
        private const val MAX_LOG_LINES = 200
    }
}

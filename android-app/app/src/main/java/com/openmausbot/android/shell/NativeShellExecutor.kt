package com.openmausbot.android.shell

import android.content.Context
import com.openmausbot.android.terminal.AnsiTerminalEmulator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

data class ShellExecResult(
    val ok: Boolean,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean
)

/**
 * In-process native Android shell & file executor for AI agents in OpenMausBot v2.0.
 * Runs directly against the app's Termux/POSIX environment and libopenmaus_pty.so without HTTP.
 */
class NativeShellExecutor(
    val bootstrap: TermuxBootstrapManager
) {
    constructor(context: Context) : this(TermuxBootstrapManager(context.applicationContext))

    private val sessions = ConcurrentHashMap<String, PtySession>()
    private val sessionSeq = AtomicInteger(0)

    @Volatile
    var onCommandAudit: ((command: String, result: ShellExecResult) -> Unit)? = null

    init {
        bootstrap.ensureBaseDirs()
    }

    suspend fun exec(
        command: String,
        cwd: String? = null,
        timeoutMs: Long = 30_000L
    ): ShellExecResult = withContext(Dispatchers.IO) {
        bootstrap.ensureBaseDirs()
        val workDir = resolveDir(cwd)
        val shell = bootstrap.resolveShellExecutable()
        val safeTimeoutMs = timeoutMs.coerceIn(1_000L, MAX_TIMEOUT_MS)

        var process: Process? = null
        try {
            val pb = ProcessBuilder(shell, "-c", command).apply {
                directory(workDir)
                environment().clear()
                environment().putAll(bootstrap.buildEnvironment())
            }
            process = pb.start()
            try {
                process.outputStream.close()
            } catch (_: Throwable) {
            }

            val stdoutBuf = ByteArrayOutputStream()
            val stderrBuf = ByteArrayOutputStream()
            val outReader = readStreamAsync(process.inputStream, stdoutBuf, MAX_OUTPUT_BYTES)
            val errReader = readStreamAsync(process.errorStream, stderrBuf, MAX_OUTPUT_BYTES)

            val finished = process.waitFor(safeTimeoutMs, TimeUnit.MILLISECONDS)
            val timedOut = !finished
            if (timedOut) {
                process.destroy()
                if (!process.waitFor(500, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                }
            }

            outReader.join(1_000)
            errReader.join(1_000)

            val exitCode = if (timedOut) -1 else process.exitValue()
            val stdout = stdoutBuf.toString(Charsets.UTF_8.name())
            val stderr = stderrBuf.toString(Charsets.UTF_8.name())
            val result = ShellExecResult(
                ok = !timedOut && exitCode == 0,
                exitCode = exitCode,
                stdout = stdout,
                stderr = stderr,
                timedOut = timedOut
            )
            onCommandAudit?.invoke(command, result)
            result
        } catch (t: Throwable) {
            val result = ShellExecResult(
                ok = false,
                exitCode = 127,
                stdout = "",
                stderr = t.message ?: t.javaClass.simpleName,
                timedOut = false
            )
            onCommandAudit?.invoke(command, result)
            result
        } finally {
            try {
                process?.destroy()
            } catch (_: Throwable) {
            }
        }
    }

    fun createSession(cwd: String? = null): String {
        bootstrap.ensureBaseDirs()
        val id = "pty-${sessionSeq.incrementAndGet()}"
        val dir = resolveDir(cwd).absolutePath
        val session = PtySession(
            id = id,
            title = "AI Shell $id",
            bootstrap = bootstrap,
            initialCwd = dir
        )
        sessions[id] = session
        session.start()
        return id
    }

    fun writeSession(sessionId: String, input: String) {
        val session = sessions[sessionId]
            ?: throw IllegalArgumentException("Unknown PTY session: $sessionId")
        session.write(input)
    }

    fun readSession(sessionId: String, tailChars: Int = 8192): String {
        val session = sessions[sessionId]
            ?: throw IllegalArgumentException("Unknown PTY session: $sessionId")
        val raw = session.getTranscript()
        val clean = AnsiTerminalEmulator.stripAnsi(raw)
        val limit = tailChars.coerceAtLeast(1)
        return if (clean.length <= limit) clean else clean.takeLast(limit)
    }

    fun killSession(sessionId: String) {
        val session = sessions.remove(sessionId) ?: return
        session.kill()
    }

    fun listSessions(): List<String> = sessions.keys.sorted()

    fun readFile(path: String): String {
        val file = resolvePath(path)
        if (!file.exists()) throw IllegalArgumentException("File not found: ${file.absolutePath}")
        if (!file.isFile) throw IllegalArgumentException("Path is not a file: ${file.absolutePath}")
        if (file.length() > MAX_FILE_READ_BYTES) {
            throw IllegalArgumentException("File exceeds ${MAX_FILE_READ_BYTES / (1024 * 1024)} MB limit: ${file.absolutePath}")
        }
        return file.readText(Charsets.UTF_8)
    }

    fun writeFile(path: String, content: String) {
        val file = resolvePath(path)
        file.parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }
        file.writeText(content, Charsets.UTF_8)
    }

    fun listFiles(path: String): List<String> {
        val dir = if (path.isBlank()) bootstrap.workspaceDir else resolvePath(path)
        if (!dir.exists() || !dir.isDirectory) {
            throw IllegalArgumentException("Directory not found: ${dir.absolutePath}")
        }
        return (dir.listFiles() ?: emptyArray())
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .map { if (it.isDirectory) "${it.name}/" else it.name }
    }

    fun closeAll() {
        sessions.values.forEach { session ->
            try {
                session.kill()
            } catch (_: Throwable) {
            }
        }
        sessions.clear()
    }

    private fun resolveDir(cwd: String?): File {
        if (cwd.isNullOrBlank()) return bootstrap.workspaceDir
        val dir = resolvePath(cwd)
        return if (dir.exists() && dir.isDirectory) dir else bootstrap.workspaceDir
    }

    private fun resolvePath(rawPath: String): File {
        val trimmed = rawPath.trim()
        val expanded = when {
            trimmed == "~" -> bootstrap.homeDir.absolutePath
            trimmed.startsWith("~/") -> File(bootstrap.homeDir, trimmed.removePrefix("~/")).absolutePath
            else -> trimmed
        }
        val candidate = File(expanded)
        return if (candidate.isAbsolute) candidate else File(bootstrap.workspaceDir, expanded)
    }

    private fun readStreamAsync(
        input: InputStream,
        target: ByteArrayOutputStream,
        maxBytes: Int
    ): Thread = thread(isDaemon = true, name = "shell-exec-io") {
        val buf = ByteArray(4096)
        var total = 0
        var truncated = false
        try {
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                if (total < maxBytes) {
                    val toWrite = minOf(n, maxBytes - total)
                    target.write(buf, 0, toWrite)
                    total += toWrite
                    if (toWrite < n) truncated = true
                } else {
                    truncated = true
                }
            }
            if (truncated) {
                target.write("\n...[output truncated at ${maxBytes / 1024}KB]\n".toByteArray(Charsets.UTF_8))
            }
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val MAX_TIMEOUT_MS = 300_000L
        private const val MAX_OUTPUT_BYTES = 128 * 1024
        private const val MAX_FILE_READ_BYTES = 5 * 1024 * 1024L
    }
}

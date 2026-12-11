package com.openmausbot.android.shell

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class ShellExecResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val cwd: String,
    val durationMs: Long,
    val timedOut: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("exitCode", exitCode)
        put("stdout", stdout)
        put("stderr", stderr)
        put("cwd", cwd)
        put("durationMs", durationMs)
        put("timedOut", timedOut)
    }
}

/**
 * Executes one-shot shell commands on Android on behalf of OpenMausBot AI agents.
 * Uses the AntiGem/Termux PREFIX & HOME environment so installed CLI tools (node, python, git, curl)
 * are available directly on PATH.
 */
class ShellExecutor(private val bootstrap: TermuxBootstrapManager) {

    @Volatile
    var aiShellEnabled: Boolean = true

    suspend fun exec(
        command: String,
        cwd: String? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        extraEnv: Map<String, String> = emptyMap()
    ): ShellExecResult = withContext(Dispatchers.IO) {
        if (!aiShellEnabled) {
            return@withContext ShellExecResult(
                exitCode = 126,
                stdout = "",
                stderr = "AI Shell execution is disabled in OpenMausBot Android Settings.",
                cwd = cwd ?: bootstrap.workspaceDir.absolutePath,
                durationMs = 0L
            )
        }

        bootstrap.ensureBaseDirs()
        val workDir = resolveCwd(cwd)
        val shell = bootstrap.resolveShellExecutable()
        val clampedTimeout = timeoutMs.coerceIn(1_000L, MAX_TIMEOUT_MS)
        val startMs = System.currentTimeMillis()

        val pb = ProcessBuilder(shell, "-c", command).apply {
            directory(workDir)
            environment().clear()
            environment().putAll(bootstrap.buildEnvironment(extraEnv))
        }

        val process = try {
            pb.start()
        } catch (e: Throwable) {
            return@withContext ShellExecResult(
                exitCode = 127,
                stdout = "",
                stderr = "Failed to start shell ($shell): ${e.message}",
                cwd = workDir.absolutePath,
                durationMs = System.currentTimeMillis() - startMs
            )
        }

        val stdoutBuf = ByteArrayOutputStream()
        val stderrBuf = ByteArrayOutputStream()

        val tOut = thread(isDaemon = true, name = "omb-stdout") {
            drainLimited(process.inputStream, stdoutBuf, MAX_OUTPUT_BYTES)
        }
        val tErr = thread(isDaemon = true, name = "omb-stderr") {
            drainLimited(process.errorStream, stderrBuf, MAX_OUTPUT_BYTES)
        }

        val finished = process.waitFor(clampedTimeout, TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
        }
        tOut.join(1_500L)
        tErr.join(1_500L)

        val durationMs = System.currentTimeMillis() - startMs
        val exitCode = if (finished) process.exitValue() else 124

        ShellExecResult(
            exitCode = exitCode,
            stdout = stdoutBuf.toString(Charsets.UTF_8.name()),
            stderr = stderrBuf.toString(Charsets.UTF_8.name()) +
                if (!finished) "\n[Timed out after ${clampedTimeout}ms]" else "",
            cwd = workDir.absolutePath,
            durationMs = durationMs,
            timedOut = !finished
        )
    }

    private fun resolveCwd(requested: String?): File {
        if (requested.isNullOrBlank()) return bootstrap.workspaceDir
        val expanded = if (requested.startsWith("~")) {
            bootstrap.homeDir.absolutePath + requested.removePrefix("~")
        } else {
            requested
        }
        val file = File(expanded)
        return if (file.exists() && file.isDirectory) file else bootstrap.workspaceDir
    }

    private fun drainLimited(input: InputStream, output: ByteArrayOutputStream, limit: Int) {
        val buf = ByteArray(4096)
        var total = 0
        try {
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                val allowed = (limit - total).coerceAtLeast(0)
                if (allowed > 0) {
                    val toWrite = minOf(n, allowed)
                    output.write(buf, 0, toWrite)
                    total += toWrite
                }
            }
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000L
        const val MAX_TIMEOUT_MS = 300_000L
        const val MAX_OUTPUT_BYTES = 512 * 1024
    }
}

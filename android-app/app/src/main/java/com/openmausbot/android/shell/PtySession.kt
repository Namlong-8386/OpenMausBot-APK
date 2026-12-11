package com.openmausbot.android.shell

import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Interactive PTY terminal session backed by libopenmaus_pty.so (real Linux /dev/ptmx PTY),
 * with automatic fallback to ProcessBuilder if native PTY is unavailable.
 */
class PtySession(
    val id: String,
    val title: String,
    private val bootstrap: TermuxBootstrapManager,
    private val initialCwd: String = bootstrap.workspaceDir.absolutePath,
    private val initialRows: Int = 28,
    private val initialCols: Int = 80
) {
    interface Listener {
        fun onOutput(sessionId: String, chunk: String)
        fun onExit(sessionId: String, exitCode: Int)
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val bufferLock = Any()
    private val transcript = StringBuilder()
    private val running = AtomicBoolean(false)

    @Volatile
    var pid: Int = -1
        private set

    @Volatile
    var exitCode: Int? = null
        private set

    private var ptyFd: Int = -1
    private var pfd: ParcelFileDescriptor? = null
    private var fallbackProcess: Process? = null
    private var stdinStream: OutputStream? = null

    val isRunning: Boolean
        get() = running.get()

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun getTranscript(): String = synchronized(bufferLock) { transcript.toString() }

    fun clearTranscript() {
        synchronized(bufferLock) { transcript.setLength(0) }
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        bootstrap.ensureBaseDirs()

        val shell = bootstrap.resolveShellExecutable()
        val isBash = shell.endsWith("/bash")
        val args = if (isBash) arrayOf(shell, "-l") else arrayOf(shell, "-i")
        val envArray = bootstrap.buildEnvArray()

        if (PtyNative.isLoaded) {
            val pidOut = IntArray(1) { -1 }
            val fd = PtyNative.createSubprocess(
                cmd = shell,
                cwd = initialCwd,
                args = args,
                envVars = envArray,
                pidOut = pidOut,
                rows = initialRows,
                cols = initialCols
            )
            if (fd >= 0 && pidOut[0] > 0) {
                ptyFd = fd
                pid = pidOut[0]
                val adopted = ParcelFileDescriptor.adoptFd(fd)
                pfd = adopted
                val input = FileInputStream(adopted.fileDescriptor)
                stdinStream = FileOutputStream(adopted.fileDescriptor)
                startReaderThread(input)
                startNativeWaiterThread(pid)
                return
            }
            Log.w(TAG, "Native PTY creation failed (fd=$fd), falling back to ProcessBuilder")
        }

        // Fallback when native PTY is unavailable
        try {
            val pb = ProcessBuilder(*args).apply {
                directory(java.io.File(initialCwd))
                redirectErrorStream(true)
                environment().clear()
                environment().putAll(bootstrap.buildEnvironment())
            }
            val proc = pb.start()
            fallbackProcess = proc
            stdinStream = proc.outputStream
            startReaderThread(proc.inputStream)
            thread(isDaemon = true, name = "pty-wait-$id") {
                val code = try { proc.waitFor() } catch (_: Throwable) { -1 }
                finish(code)
            }
        } catch (t: Throwable) {
            appendOutput("\r\n[Failed to start shell: ${t.message}]\r\n")
            finish(127)
        }
    }

    private fun startReaderThread(input: InputStream) {
        thread(isDaemon = true, name = "pty-read-$id") {
            val buf = ByteArray(4096)
            try {
                while (running.get()) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    val chunk = String(buf, 0, n, Charsets.UTF_8)
                    appendOutput(chunk)
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun startNativeWaiterThread(childPid: Int) {
        thread(isDaemon = true, name = "pty-wait-$id") {
            val code = PtyNative.waitFor(childPid)
            finish(code)
        }
    }

    private fun appendOutput(chunk: String) {
        synchronized(bufferLock) {
            transcript.append(chunk)
            if (transcript.length > MAX_TRANSCRIPT_CHARS) {
                transcript.delete(0, transcript.length - MAX_TRANSCRIPT_CHARS)
            }
        }
        listeners.forEach { it.onOutput(id, chunk) }
    }

    private fun finish(code: Int) {
        if (!running.compareAndSet(true, false)) return
        exitCode = code
        try { pfd?.close() } catch (_: Throwable) {}
        pfd = null
        ptyFd = -1
        stdinStream = null
        listeners.forEach { it.onExit(id, code) }
    }

    fun write(data: String) {
        writeBytes(data.toByteArray(Charsets.UTF_8))
    }

    fun writeBytes(bytes: ByteArray) {
        val out = stdinStream ?: return
        thread(isDaemon = true, name = "pty-write-$id") {
            try {
                synchronized(out) {
                    out.write(bytes)
                    out.flush()
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun resize(rows: Int, cols: Int) {
        val fd = ptyFd
        if (fd >= 0 && PtyNative.isLoaded) {
            PtyNative.setPtyWindowSize(fd, rows, cols)
        }
    }

    fun sendSigInt() {
        writeBytes(byteArrayOf(0x03))
    }

    fun kill() {
        if (pid > 0 && PtyNative.isLoaded) {
            PtyNative.killProcess(pid, 9)
        }
        fallbackProcess?.destroyForcibly()
        finish(-9)
    }

    companion object {
        private const val TAG = "PtySession"
        private const val MAX_TRANSCRIPT_CHARS = 128_000
    }
}

package com.openmausbot.android.shell

import android.util.Log

object PtyNative {
    private const val TAG = "PtyNative"

    @Volatile
    var isLoaded: Boolean = false
        private set

    init {
        try {
            System.loadLibrary("openmaus_pty")
            isLoaded = true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to load libopenmaus_pty.so, falling back to ProcessBuilder", t)
            isLoaded = false
        }
    }

    @JvmStatic
    external fun createSubprocess(
        cmd: String,
        cwd: String?,
        args: Array<String>,
        envVars: Array<String>,
        pidOut: IntArray,
        rows: Int,
        cols: Int
    ): Int

    @JvmStatic
    external fun setPtyWindowSize(fd: Int, rows: Int, cols: Int)

    @JvmStatic
    external fun waitFor(pid: Int): Int

    @JvmStatic
    external fun closeFd(fd: Int)

    @JvmStatic
    external fun killProcess(pid: Int, signal: Int)
}

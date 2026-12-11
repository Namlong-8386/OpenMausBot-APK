package com.openmausbot.android.shell

import android.content.Context
import android.os.Build
import android.system.Os
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * AntiGem/Termux-inspired environment layout inside the app's private data directory:
 *   PREFIX = filesDir/usr
 *   HOME   = filesDir/home
 *   TMPDIR = filesDir/usr/tmp
 *
 * Uses exact 10-character package ID ("ai.mausbot" == "com.termux") to relocate hardcoded
 * "com.termux" paths in Termux bootstrap binaries & scripts byte-for-byte without root or proot.
 */
class TermuxBootstrapManager(private val context: Context) {

    val filesDir: File = context.filesDir
    val prefixDir: File = File(filesDir, "usr")
    val binDir: File = File(prefixDir, "bin")
    val libDir: File = File(prefixDir, "lib")
    val tmpDir: File = File(prefixDir, "tmp")
    val homeDir: File = File(filesDir, "home")
    val workspaceDir: File = File(homeDir, "workspace")
    val openMausServerDir: File = File(filesDir, "openmausbot")

    fun ensureBaseDirs() {
        listOf(prefixDir, binDir, libDir, tmpDir, homeDir, workspaceDir, openMausServerDir).forEach { dir ->
            if (!dir.exists()) dir.mkdirs()
        }
        val profile = File(homeDir, ".profile")
        if (!profile.exists()) {
            profile.writeText(
                """
                export PREFIX="${prefixDir.absolutePath}"
                export HOME="${homeDir.absolutePath}"
                export TMPDIR="${tmpDir.absolutePath}"
                export PATH="${binDir.absolutePath}:/system/bin:/system/xbin:/vendor/bin"
                export LD_LIBRARY_PATH="${libDir.absolutePath}"
                export TERM="xterm-256color"
                export LANG="en_US.UTF-8"
                cd "${workspaceDir.absolutePath}" 2>/dev/null || true
                """.trimIndent() + "\n"
            )
        }
    }

    fun isBootstrapInstalled(): Boolean {
        return File(binDir, "bash").canExecute() || File(binDir, "sh").canExecute()
    }

    fun isNodeInstalled(): Boolean {
        return File(binDir, "node").canExecute()
    }

    fun resolveShellExecutable(): String {
        val candidates = listOf(
            File(binDir, "bash"),
            File(binDir, "sh"),
            File("/system/bin/sh")
        )
        return candidates.firstOrNull { it.exists() && it.canExecute() }?.absolutePath
            ?: "/system/bin/sh"
    }

    fun buildEnvironment(extra: Map<String, String> = emptyMap()): Map<String, String> {
        ensureBaseDirs()
        val env = LinkedHashMap<String, String>()
        env["HOME"] = homeDir.absolutePath
        env["PREFIX"] = prefixDir.absolutePath
        env["TMPDIR"] = tmpDir.absolutePath
        env["TERM"] = "xterm-256color"
        env["COLORTERM"] = "truecolor"
        env["LANG"] = "en_US.UTF-8"
        env["ANDROID_DATA"] = System.getenv("ANDROID_DATA") ?: "/data"
        env["ANDROID_ROOT"] = System.getenv("ANDROID_ROOT") ?: "/system"
        env["PATH"] = listOf(
            binDir.absolutePath,
            File(prefixDir, "bin/applets").absolutePath,
            "/system/bin",
            "/system/xbin",
            "/vendor/bin"
        ).joinToString(":")
        if (libDir.exists()) {
            env["LD_LIBRARY_PATH"] = libDir.absolutePath
        }
        env["OMB_WORKSPACE"] = workspaceDir.absolutePath
        env["OMB_ANDROID_SHELL_URL"] = "http://127.0.0.1:${LocalShellHttpServer.DEFAULT_PORT}"
        env.putAll(extra)
        return env
    }

    fun buildEnvArray(extra: Map<String, String> = emptyMap()): Array<String> {
        return buildEnvironment(extra).entries.map { "${it.key}=${it.value}" }.toTypedArray()
    }

    fun detectTermuxArch(): String {
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        return when (abi) {
            "arm64-v8a" -> "aarch64"
            "armeabi-v7a" -> "arm"
            "x86_64" -> "x86_64"
            "x86" -> "i686"
            else -> "aarch64"
        }
    }

    fun bootstrapDownloadUrl(): String {
        val arch = detectTermuxArch()
        return "https://github.com/termux/termux-packages/releases/latest/download/bootstrap-$arch.zip"
    }

    /**
     * Byte-for-byte replacement of "com.termux" -> targetPackage (must be exact 10 ASCII bytes)
     * matching AntiGem's TermuxRelocation approach.
     */
    private fun relocateBytesInPlace(bytes: ByteArray, length: Int, targetPkg: ByteArray): Boolean {
        val src = TERMUX_PKG_BYTES
        if (targetPkg.size != src.size || length < src.size) return false
        var patched = false
        var i = 0
        val limit = length - src.size
        while (i <= limit) {
            var match = true
            for (j in src.indices) {
                if (bytes[i + j] != src[j]) {
                    match = false
                    break
                }
            }
            if (match) {
                System.arraycopy(targetPkg, 0, bytes, i, src.size)
                patched = true
                i += src.size
            } else {
                i++
            }
        }
        return patched
    }

    private fun relocateFile(file: File, targetPkg: ByteArray) {
        if (!file.isFile || file.length() <= 0 || file.length() > MAX_RELOCATE_FILE_BYTES) return
        val data = file.readBytes()
        if (relocateBytesInPlace(data, data.size, targetPkg)) {
            file.writeBytes(data)
        }
    }

    suspend fun installBootstrap(onProgress: (String) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            ensureBaseDirs()
            val pkg = context.packageName
            val canRelocate = pkg.length == TERMUX_PKG_BYTES.size && pkg != "com.termux"
            val targetPkgBytes = pkg.toByteArray(Charsets.US_ASCII)

            val urlStr = bootstrapDownloadUrl()
            onProgress("Downloading Termux bootstrap ($urlStr)...")

            val stagingDir = File(filesDir, "usr-staging")
            if (stagingDir.exists()) stagingDir.deleteRecursively()
            stagingDir.mkdirs()

            val symlinks = mutableListOf<Pair<String, String>>()
            val extractedFiles = mutableListOf<File>()
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "OpenMausBot-Android/1.0")
            }

            try {
                if (conn.responseCode !in 200..299) {
                    error("HTTP ${conn.responseCode} downloading bootstrap")
                }
                val buffer = ByteArray(16384)
                var count = 0
                ZipInputStream(BufferedInputStream(conn.inputStream)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        if (name == "SYMLINKS.txt") {
                            val text = zis.readBytes().toString(Charsets.UTF_8)
                            text.lineSequence().forEach { line ->
                                val parts = line.split("←")
                                if (parts.size == 2) {
                                    val target = if (canRelocate) parts[0].replace("com.termux", pkg) else parts[0]
                                    symlinks.add(target to parts[1])
                                }
                            }
                        } else {
                            val outFile = File(stagingDir, name)
                            val canonicalStaging = stagingDir.canonicalPath
                            if (!outFile.canonicalPath.startsWith(canonicalStaging)) {
                                error("Blocked zip path traversal: $name")
                            }
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        val r = zis.read(buffer)
                                        if (r <= 0) break
                                        fos.write(buffer, 0, r)
                                    }
                                }
                                extractedFiles.add(outFile)
                                if (name.startsWith("bin/") || name.startsWith("libexec/") || name.startsWith("lib/apt/methods/")) {
                                    outFile.setExecutable(true, false)
                                }
                            }
                        }
                        count++
                        if (count % 250 == 0) {
                            onProgress("Extracted $count bootstrap files...")
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } finally {
                conn.disconnect()
            }

            if (canRelocate) {
                onProgress("Relocating Termux paths to $pkg (${extractedFiles.size} files)...")
                for (f in extractedFiles) {
                    val wasExec = f.canExecute()
                    relocateFile(f, targetPkgBytes)
                    if (wasExec) f.setExecutable(true, false)
                }
            }

            onProgress("Creating ${symlinks.size} symlinks...")
            for ((target, linkRel) in symlinks) {
                val linkFile = File(stagingDir, linkRel)
                linkFile.parentFile?.mkdirs()
                if (linkFile.exists()) linkFile.delete()
                try {
                    Os.symlink(target, linkFile.absolutePath)
                } catch (e: Throwable) {
                    Log.w(TAG, "Symlink failed: $linkRel -> $target (${e.message})")
                }
            }

            onProgress("Activating PREFIX...")
            val backupDir = File(filesDir, "usr-old")
            if (backupDir.exists()) backupDir.deleteRecursively()
            if (prefixDir.exists()) prefixDir.renameTo(backupDir)
            if (!stagingDir.renameTo(prefixDir)) {
                error("Failed to move usr-staging to usr")
            }
            backupDir.deleteRecursively()
            File(prefixDir, "tmp").mkdirs()
            onProgress("Termux bootstrap ready ($pkg / ${detectTermuxArch()})!")
        }
    }

    companion object {
        private const val TAG = "TermuxBootstrap"
        private val TERMUX_PKG_BYTES = "com.termux".toByteArray(Charsets.US_ASCII)
        private const val MAX_RELOCATE_FILE_BYTES = 32 * 1024 * 1024L
    }
}

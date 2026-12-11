package com.openmausbot.android.shell

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.openmausbot.android.OpenMausApp
import com.openmausbot.android.R
import com.openmausbot.android.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Persistent foreground service inspired by AntiGem's TermuxService.
 * Owns interactive PTY terminal sessions, the Termux bootstrap environment,
 * and the local HTTP AI Shell Bridge (127.0.0.1:18421).
 */
class ShellService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): ShellService = this@ShellService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessions = ConcurrentHashMap<String, PtySession>()
    private val sessionOrder = mutableListOf<String>()
    private val sessionCounter = AtomicInteger(0)

    lateinit var bootstrap: TermuxBootstrapManager
        private set

    lateinit var shellExecutor: ShellExecutor
        private set

    lateinit var httpBridge: LocalShellHttpServer
        private set

    @Volatile
    var isBootstrapInstalling: Boolean = false
        private set

    @Volatile
    var lastBootstrapStatus: String = "Idle"
        private set

    var onBootstrapStatusChanged: ((String, Boolean) -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        bootstrap = TermuxBootstrapManager(this).apply { ensureBaseDirs() }
        shellExecutor = ShellExecutor(bootstrap)

        val prefs = getSharedPreferences(OpenMausApp.PREFS_NAME, Context.MODE_PRIVATE)
        shellExecutor.aiShellEnabled = prefs.getBoolean(OpenMausApp.KEY_AI_SHELL_ENABLED, true)

        var token = prefs.getString(OpenMausApp.KEY_BRIDGE_TOKEN, null)
        if (token.isNullOrBlank()) {
            token = UUID.randomUUID().toString().replace("-", "")
            prefs.edit().putString(OpenMausApp.KEY_BRIDGE_TOKEN, token).apply()
        }

        httpBridge = LocalShellHttpServer(
            port = LocalShellHttpServer.DEFAULT_PORT,
            authToken = token,
            service = this
        )
        httpBridge.start()

        startAsForeground()

        // Spawn default interactive shell session immediately
        if (sessions.isEmpty()) {
            createSession(title = "Shell #1")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        httpBridge.stop()
        sessions.values.forEach { it.kill() }
        sessions.clear()
        serviceScope.cancel()
        super.onDestroy()
    }

    fun createSession(title: String? = null, cwd: String? = null): PtySession {
        val num = sessionCounter.incrementAndGet()
        val id = "s$num-${UUID.randomUUID().toString().take(6)}"
        val sessionTitle = title ?: "Shell #$num"
        val session = PtySession(
            id = id,
            title = sessionTitle,
            bootstrap = bootstrap,
            initialCwd = cwd ?: bootstrap.workspaceDir.absolutePath
        )
        sessions[id] = session
        synchronized(sessionOrder) { sessionOrder.add(id) }
        session.start()
        return session
    }

    fun getSession(id: String): PtySession? = sessions[id]

    fun listSessions(): List<PtySession> = synchronized(sessionOrder) {
        sessionOrder.mapNotNull { sessions[it] }
    }

    fun getOrCreateDefaultSession(): PtySession {
        return listSessions().firstOrNull { it.isRunning } ?: createSession()
    }

    fun setAiShellEnabled(enabled: Boolean) {
        shellExecutor.aiShellEnabled = enabled
        getSharedPreferences(OpenMausApp.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(OpenMausApp.KEY_AI_SHELL_ENABLED, enabled)
            .apply()
    }

    fun triggerBootstrapInstall(): Boolean {
        if (isBootstrapInstalling) return false
        isBootstrapInstalling = true
        lastBootstrapStatus = "Starting Termux bootstrap download..."
        onBootstrapStatusChanged?.invoke(lastBootstrapStatus, true)

        serviceScope.launch {
            val result = bootstrap.installBootstrap { msg ->
                lastBootstrapStatus = msg
                onBootstrapStatusChanged?.invoke(msg, true)
            }
            isBootstrapInstalling = false
            lastBootstrapStatus = result.fold(
                onSuccess = { "Bootstrap ready (${bootstrap.detectTermuxArch()})" },
                onFailure = { "Bootstrap failed: ${it.message}" }
            )
            onBootstrapStatusChanged?.invoke(lastBootstrapStatus, false)
        }
        return true
    }

    private fun startAsForeground() {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, OpenMausApp.CHANNEL_SHELL_SERVICE)
            .setSmallIcon(R.drawable.ic_terminal)
            .setContentTitle("OpenMausBot Shell Active")
            .setContentText("PTY Terminal & AI Shell Bridge (127.0.0.1:${LocalShellHttpServer.DEFAULT_PORT})")
            .setOngoing(true)
            .setContentIntent(openPi)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val ACTION_STOP = "com.openmausbot.android.action.STOP_SHELL_SERVICE"
        private const val NOTIFICATION_ID = 4201
    }
}

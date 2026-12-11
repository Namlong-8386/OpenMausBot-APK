package com.openmausbot.android.shell

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.openmausbot.android.OpenMausApp
import com.openmausbot.android.R
import com.openmausbot.android.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Foreground service hosting:
 *  - OpenMausServerManager (Termux + Node.js real OpenMausBot server on 127.0.0.1:8799)
 *  - LocalShellHttpServer (127.0.0.1:18799 AI Shell MCP bridge)
 *  - RoutineScheduler (background scheduled routines)
 */
class ShellService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): ShellService = this@ShellService
    }

    private val binder = LocalBinder()
    private var routineScheduler: RoutineScheduler? = null

    lateinit var serverManager: OpenMausServerManager
        private set

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        serverManager = OpenMausServerManager(applicationContext)
        activeManager.value = serverManager
        serverManager.startAsync()
        routineScheduler = RoutineScheduler(applicationContext).also { it.start() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RESTART_SERVER -> {
                serverManager.restartAsync()
            }
            ACTION_CHECK_ROUTINES -> {
                routineScheduler?.triggerCheckNow()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        routineScheduler?.stop()
        routineScheduler = null
        if (::serverManager.isInitialized) {
            serverManager.stop()
        }
        activeManager.value = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder = binder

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
            .setContentTitle("OpenMausBot")
            .setContentText("Server OpenMausBot + Terminal PTY & AI Shell Bridge đang hoạt động")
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
        const val ACTION_RESTART_SERVER = "com.openmausbot.android.action.RESTART_SERVER"
        const val ACTION_CHECK_ROUTINES = "com.openmausbot.android.action.CHECK_ROUTINES"
        private const val NOTIFICATION_ID = 4201

        private val activeManager = MutableStateFlow<OpenMausServerManager?>(null)
        val serverManagerFlow: StateFlow<OpenMausServerManager?> = activeManager.asStateFlow()
    }
}

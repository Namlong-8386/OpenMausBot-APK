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

/**
 * Lightweight persistent foreground service keeping PTY sessions and
 * background AI agent turns alive when the app is backgrounded.
 */
class ShellService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): ShellService = this@ShellService
    }

    private val binder = LocalBinder()

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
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
            .setContentTitle("OpenMausBot Native")
            .setContentText("PTY Terminal & Multi-Agent Engine đang hoạt động")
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

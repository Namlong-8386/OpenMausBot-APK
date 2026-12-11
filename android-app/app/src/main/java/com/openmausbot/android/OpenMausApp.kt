package com.openmausbot.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class OpenMausApp : Application() {
    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return

            val shellChannel = NotificationChannel(
                CHANNEL_SHELL_SERVICE,
                "OpenMausBot Shell & Terminal",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Giữ phiên PTY Terminal và bộ lịch Routine chạy nền"
                setShowBadge(false)
            }
            manager.createNotificationChannel(shellChannel)

            val routineChannel = NotificationChannel(
                CHANNEL_ROUTINES,
                "OpenMausBot Routines",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Thông báo kết quả khi các Routine tự động chạy xong"
                setShowBadge(true)
            }
            manager.createNotificationChannel(routineChannel)
        }
    }

    companion object {
        const val CHANNEL_SHELL_SERVICE = "openmaus_shell_service"
        const val CHANNEL_ROUTINES = "openmaus_routines"
        const val EXTRA_THREAD_ID = "extra_thread_id"
        const val PREFS_NAME = "openmaus_prefs"
        const val KEY_SERVER_URL = "server_url"
        const val KEY_AI_SHELL_ENABLED = "ai_shell_enabled"
        const val KEY_BRIDGE_TOKEN = "bridge_token"
    }
}

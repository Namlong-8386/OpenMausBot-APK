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
            val channel = NotificationChannel(
                CHANNEL_SHELL_SERVICE,
                "OpenMausBot Shell & Terminal",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps interactive PTY sessions and the local AI Shell Bridge active"
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_SHELL_SERVICE = "openmaus_shell_service"
        const val PREFS_NAME = "openmaus_prefs"
        const val KEY_SERVER_URL = "server_url"
        const val KEY_AI_SHELL_ENABLED = "ai_shell_enabled"
        const val KEY_BRIDGE_TOKEN = "bridge_token"
        const val DEFAULT_LOCAL_SERVER_URL = "http://127.0.0.1:8799"
        const val BUNDLED_ASSET_URL = "https://appassets.androidplatform.net/assets/web/index.html"
    }
}

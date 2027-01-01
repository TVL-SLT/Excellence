package com.excellence.assistant

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import com.excellence.assistant.util.CrashLog

class ExApp : Application() {

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        createChannels()
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_SERVICES, "EX services", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Overlay, capture and gallery indexing"
                    setShowBadge(false)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_WHATSAPP, "WhatsApp replies", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Draft replies for WhatsApp messages"
                }
            )
        }
    }

    companion object {
        const val CHANNEL_SERVICES = "ex_services"
        const val CHANNEL_WHATSAPP = "ex_whatsapp"
    }
}

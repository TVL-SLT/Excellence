package com.excellence.assistant.util

import android.app.Notification
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import android.util.Base64
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.excellence.assistant.accessibility.ExAccessibilityService
import java.io.ByteArrayOutputStream

object Util {

    fun toast(context: Context?, message: String) {
        if (context == null) return
        Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
    }

    /**
     * Foreground start typed for mediaProjection (API 29+). CaptureService
     * calls this in onCreate BEFORE getMediaProjection/createVirtualDisplay —
     * Android 14 throws SecurityException if the order is reversed. API 28
     * has no typed startForeground, so the plain two-arg call is used there.
     */
    fun startForegroundMediaProjection(service: Service, id: Int, notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                service.startForeground(
                    id, notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                service.startForeground(id, notification)
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    fun startForeground(service: Service, id: Int, notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                service.startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                service.startForeground(id, notification)
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    fun isAccessibilityEnabled(context: Context): Boolean {
        val expected = ComponentName(context, ExAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        return try {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        } catch (e: Exception) {
            false
        }
    }

    fun appLabel(context: Context, pkg: String?): String? {
        if (pkg.isNullOrEmpty()) return null
        return try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            null
        }
    }

    fun bitmapToBase64Jpeg(bitmap: Bitmap, quality: Int = 80): String {
        val bos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, bos)
        return Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
    }

    /** Parses "tomorrow", "today", "3 days" into a timestamp; null otherwise. */
    fun parseDueText(text: String): Long? {
        val t = text.trim().lowercase()
        if (t.isEmpty()) return null
        if (t.startsWith("tomorrow")) return System.currentTimeMillis() + 86_400_000L
        if (t.startsWith("today")) return System.currentTimeMillis()
        val days = Regex("(\\d+)\\s*day").find(t)?.groupValues?.get(1)?.toIntOrNull()
        if (days != null) return System.currentTimeMillis() + days * 86_400_000L
        return null
    }
}

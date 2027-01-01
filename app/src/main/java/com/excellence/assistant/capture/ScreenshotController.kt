package com.excellence.assistant.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import com.excellence.assistant.accessibility.ExAccessibilityService
import com.excellence.assistant.util.CrashLog

/**
 * Single entry point for capturing one screen frame — ONLY ever called from
 * an explicit "Look at Screen" / screenshot button, never from a bubble tap.
 *
 * Order:
 * 1. API 30+ with Accessibility on → AccessibilityService.takeScreenshot (no prompt).
 * 2. Otherwise → MediaProjection consent flow (user approves the system
 *    prompt every time). This is the fallback when Accessibility is off.
 */
object ScreenshotController {

    @Volatile
    var pending: ((Bitmap?) -> Unit)? = null

    fun capture(context: Context, callback: (Bitmap?) -> Unit) {
        try {
            val service = ExAccessibilityService.get()
            if (Build.VERSION.SDK_INT >= 30 && service != null) {
                service.captureScreenshot(callback)
            } else {
                launchProjectionFlow(context, callback)
            }
        } catch (e: Exception) {
            CrashLog.log(e)
            callback(null)
        }
    }

    fun launchProjectionFlow(context: Context, callback: (Bitmap?) -> Unit) {
        pending = callback
        val intent = Intent(context, CaptureConsentActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            CrashLog.log(e)
            pending = null
            callback(null)
        }
    }

    fun deliver(bitmap: Bitmap?) {
        val cb = pending
        pending = null
        try {
            cb?.invoke(bitmap)
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }
}

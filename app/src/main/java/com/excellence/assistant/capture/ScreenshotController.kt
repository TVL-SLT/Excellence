package com.excellence.assistant.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import com.excellence.assistant.accessibility.ExAccessibilityService

/**
 * Single entry point for capturing one screen frame.
 * API 30+: AccessibilityService.takeScreenshot.
 * API 28-29: MediaProjection consent + VirtualDisplay + ImageReader.
 */
object ScreenshotController {

    var pending: ((Bitmap?) -> Unit)? = null

    fun capture(context: Context, callback: (Bitmap?) -> Unit) {
        val service = ExAccessibilityService.get()
        if (service == null) {
            callback(null)
            return
        }
        if (Build.VERSION.SDK_INT >= 30) {
            service.captureScreenshot(callback)
        } else {
            launchProjectionFlow(context, callback)
        }
    }

    fun launchProjectionFlow(context: Context, callback: (Bitmap?) -> Unit) {
        pending = callback
        val intent = Intent(context, CaptureConsentActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            pending = null
            callback(null)
        }
    }

    fun deliver(bitmap: Bitmap?) {
        pending?.invoke(bitmap)
        pending = null
    }
}

package com.excellence.assistant.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import com.excellence.assistant.util.CrashLog

/**
 * Single entry point for capturing one screen frame — ONLY ever called from
 * an explicit "Look at Screen" / screenshot button, never from a bubble tap.
 *
 * Flow (all Android versions, 9-14):
 * 1. Caller hides the bubble + panels and waits ~350ms so EX isn't in the shot.
 * 2. CaptureConsentActivity (transparent, FLAG_ACTIVITY_NEW_TASK) asks the
 *    system screen-record prompt — fresh consent every capture, because
 *    Android 14 consent tokens are single-use.
 * 3. CaptureService goes foreground (mediaProjection) FIRST, then grabs one
 *    frame via VirtualDisplay + ImageReader and delivers the bitmap here.
 *
 * Works whether or not Accessibility is enabled — Read Text is the only
 * feature that needs Accessibility, screenshots never do.
 */
object ScreenshotController {

    @Volatile
    var pending: ((Bitmap?) -> Unit)? = null

    @Volatile
    private var captureInProgress = false

    fun capture(context: Context, callback: (Bitmap?) -> Unit) {
        if (captureInProgress) {
            // Double-tap guard: one capture at a time, fail the extra tap fast.
            try {
                callback(null)
            } catch (e: Exception) {
                CrashLog.log(e)
            }
            return
        }
        captureInProgress = true
        pending = { bitmap ->
            captureInProgress = false
            try {
                callback(bitmap)
            } catch (e: Exception) {
                CrashLog.log(e)
            }
        }
        launchConsentActivity(context)
    }

    fun launchProjectionFlow(context: Context, callback: (Bitmap?) -> Unit) {
        capture(context, callback)
    }

    private fun launchConsentActivity(context: Context) {
        val intent = Intent(context, CaptureConsentActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            CrashLog.log(e)
            deliver(null)
        }
    }

    fun deliver(bitmap: Bitmap?) {
        val cb = pending
        pending = null
        captureInProgress = false
        try {
            cb?.invoke(bitmap)
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }
}

package com.excellence.assistant.capture

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.excellence.assistant.ExApp
import com.excellence.assistant.MainActivity
import com.excellence.assistant.R
import com.excellence.assistant.util.CrashLog
import com.excellence.assistant.util.Util

/**
 * One-shot screenshot service: MediaProjection -> VirtualDisplay -> ImageReader.
 *
 * Ordering rules that keep Android 9-14 happy (and crash-free):
 * 1. startForeground (type mediaProjection on API 29+) runs in onCreate,
 *    BEFORE getMediaProjection() and BEFORE createVirtualDisplay().
 *    Skipping that order is what throws SecurityException on Android 14.
 * 2. The consent token is SINGLE USE on Android 14+: every capture asks the
 *    system prompt again (CaptureConsentActivity) and this service never
 *    caches or reuses a projection. A dead/invalid token simply fails here,
 *    delivers null, and the next tap re-requests permission cleanly.
 * 3. ImageReader / VirtualDisplay / MediaProjection are released on EVERY
 *    path (success, failure, projection stopped) before stopSelf().
 * 4. Frame width is capped at 1024px (real density kept) so the JPEG sent to
 *    Gemini stays small; rowStride padding is cropped out of the bitmap.
 */
class CaptureService : Service() {

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var delivered = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // System revoked the projection (token spent or user stopped it).
            // Release everything and report failure exactly once.
            cleanup()
            deliver(null)
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // MUST be first: foreground (mediaProjection type) before any
        // getMediaProjection / createVirtualDisplay call.
        Util.startForegroundMediaProjection(this, NOTIF_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra(CaptureConsentActivity.EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(CaptureConsentActivity.EXTRA_DATA)
        if (resultCode == 0 || data == null) {
            deliver(null)
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = mpm.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("getMediaProjection returned null (token invalid?)")
            projection = mp
            try {
                mp.registerCallback(projectionCallback, handler)
            } catch (e: Exception) {
                CrashLog.log(e)
            }

            // Real screen size + density, width capped at 1024 for the AI upload.
            val metrics = resources.displayMetrics
            var w = metrics.widthPixels.coerceAtLeast(320)
            var h = metrics.heightPixels.coerceAtLeast(320)
            if (w > MAX_WIDTH) {
                val scale = MAX_WIDTH.toFloat() / w.toFloat()
                h = (h * scale).toInt().coerceAtLeast(320)
                w = MAX_WIDTH
            }
            val densityDpi = metrics.densityDpi

            val imgReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            reader = imgReader
            val vd = mp.createVirtualDisplay(
                "ex_capture",
                w,
                h,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imgReader.surface,
                null,
                handler
            )
            display = vd

            // Give the virtual display a moment to produce its first frame,
            // then grab it (retrying briefly — first frames can be blank).
            handler.postDelayed({
                tryAcquire(w, h, attemptsLeft = 6)
            }, 450)
        } catch (e: Exception) {
            CrashLog.log(e)
            cleanup()
            deliver(null)
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun tryAcquire(w: Int, h: Int, attemptsLeft: Int) {
        try {
            val imgReader = reader
            if (imgReader == null) {
                if (attemptsLeft > 0) {
                    handler.postDelayed({ tryAcquire(w, h, attemptsLeft - 1) }, 150)
                } else {
                    finishWith(null)
                }
                return
            }
            val image = imgReader.acquireLatestImage()
            if (image == null) {
                if (attemptsLeft > 0) {
                    handler.postDelayed({ tryAcquire(w, h, attemptsLeft - 1) }, 150)
                } else {
                    finishWith(null)
                }
                return
            }
            val bitmap = try {
                image.use {
                    val plane = it.planes[0]
                    val rowPadding = plane.rowStride - plane.pixelStride * w
                    val padded = Bitmap.createBitmap(
                        w + rowPadding / plane.pixelStride,
                        h,
                        Bitmap.Config.ARGB_8888
                    )
                    padded.copyPixelsFromBuffer(plane.buffer)
                    if (rowPadding == 0) {
                        padded
                    } else {
                        val cropped = Bitmap.createBitmap(padded, 0, 0, w, h)
                        padded.recycle()
                        cropped
                    }
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                null
            }
            finishWith(bitmap)
        } catch (e: Exception) {
            CrashLog.log(e)
            finishWith(null)
        }
    }

    private fun finishWith(bitmap: Bitmap?) {
        cleanup()
        deliver(bitmap)
        stopSelf()
    }

    private fun cleanup() {
        try {
            display?.release()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        display = null
        try {
            reader?.close()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        reader = null
        try {
            // unregisterCallback only exists on API 30+; stop() below is the real release.
            if (Build.VERSION.SDK_INT >= 30) {
                projection?.unregisterCallback(projectionCallback)
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        try {
            projection?.stop()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        projection = null
    }

    private fun deliver(bitmap: Bitmap?) {
        if (delivered) {
            if (bitmap != null && !bitmap.isRecycled) {
                try {
                    bitmap.recycle()
                } catch (e: Exception) {
                    CrashLog.log(e)
                }
            }
            return
        }
        delivered = true
        ScreenshotController.deliver(bitmap)
    }

    override fun onDestroy() {
        cleanup()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, ExApp.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_ex)
            .setContentTitle("EX is looking at your screen")
            .setContentText("One screenshot, just for this capture. Tap to open EX.")
            .setContentIntent(pi)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val NOTIF_ID = 4202
        private const val MAX_WIDTH = 1024
    }
}

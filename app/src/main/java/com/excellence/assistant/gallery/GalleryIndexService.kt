package com.excellence.assistant.gallery

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import com.excellence.assistant.ExApp
import com.excellence.assistant.MainActivity
import com.excellence.assistant.R
import com.excellence.assistant.ai.AiController
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.GalleryEntity
import com.excellence.assistant.memory.GalleryRepository
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.util.CrashLog
import com.excellence.assistant.util.Util
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Indexes photos in small background batches: thumbnail -> Gemini caption +
 * keywords -> Room. Pausable, Wi-Fi aware, never all at once.
 */
class GalleryIndexService : Service() {

    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO + CrashLog.coroutineHandler())
    private val settings by lazy { SettingsStore(this) }
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Util.startForeground(this, NOTIF_ID, buildNotification("Indexing photos…"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        GalleryController.running = true
        scope.launch { runIndexing() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        GalleryController.running = false
        GalleryController.paused = false
        GalleryProgress.running = false
        super.onDestroy()
    }

    private suspend fun runIndexing() {
        val repo = GalleryRepository(ExDatabase.get(this))
        val existing = repo.existingUris()
        val ids = queryImageIds()
        GalleryProgress.total = ids.size
        GalleryProgress.processed = 0
        GalleryProgress.running = true

        val ai = AiController(applicationContext)
        var processed = 0

        for (batch in ids.chunked(BATCH_SIZE)) {
            if (!GalleryController.running) break
            while (GalleryController.paused && GalleryController.running) {
                updateNotification("Indexing paused")
                Thread.sleep(500)
            }
            if (!GalleryController.running) break
            if (settings.galleryWifiOnly && !GalleryController.dataAccepted && !isWifi()) {
                GalleryController.paused = true
                updateNotification("Waiting for Wi-Fi — tap resume to use data")
                continue
            }

            for (id in batch) {
                if (!GalleryController.running) break
                val uri = ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id
                )
                val uriString = uri.toString()
                if (existing.contains(uriString)) {
                    processed++
                    continue
                }
                val bitmap = decodeScaled(uri, THUMB_SIZE) ?: continue
                val base64 = Util.bitmapToBase64Jpeg(bitmap, 70)
                bitmap.recycle()
                val (caption, keywords) = ai.captionImageSuspend(base64)
                repo.insert(
                    GalleryEntity(
                        uri = uriString,
                        caption = caption,
                        keywords = keywords,
                        date = System.currentTimeMillis(),
                        createdAt = System.currentTimeMillis()
                    )
                )
                processed++
                GalleryProgress.processed = processed
                updateNotification("Indexed $processed of ${ids.size}")
                Thread.sleep(120)
            }
            Thread.sleep(300)
        }

        GalleryProgress.running = false
        updateNotification("Indexing complete")
        handler.postDelayed({ stopSelf() }, 1500)
    }

    private fun queryImageIds(): List<Long> {
        val ids = mutableListOf<Long>()
        try {
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                null,
                null,
                MediaStore.Images.Media.DATE_ADDED + " DESC"
            )?.use { cursor ->
                val idx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                while (cursor.moveToNext()) ids.add(cursor.getLong(idx))
            }
        } catch (e: Exception) {
        }
        return ids
    }

    private fun decodeScaled(uri: android.net.Uri, target: Int): Bitmap? {
        return try {
            contentResolver.openInputStream(uri)?.use { input ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(input, null, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                var sample = 1
                while (bounds.outWidth / sample > target * 2 ||
                    bounds.outHeight / sample > target * 2
                ) {
                    sample *= 2
                }
                contentResolver.openInputStream(uri)?.use { input2 ->
                    BitmapFactory.decodeStream(
                        input2, null,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    )
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun isWifi(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            if (Build.VERSION.SDK_INT >= 23) {
                val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.type == ConnectivityManager.TYPE_WIFI
            }
        } catch (e: Exception) {
            true
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        try {
            nm.notify(NOTIF_ID, buildNotification(text))
        } catch (e: Exception) {
        }
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, ExApp.CHANNEL_SERVICES)
            .setContentTitle("Excellence gallery")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_camera)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val NOTIF_ID = 3002
        private const val BATCH_SIZE = 5
        private const val THUMB_SIZE = 256
    }
}

package com.excellence.assistant.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.excellence.assistant.util.CrashLog
import com.excellence.assistant.util.Util
import kotlin.math.max

data class DecodedImage(val bitmap: Bitmap, val base64: String, val name: String)

/** Downscaled image loading for chat attachments, shares and the Flyer helper. */
object ImageFiles {

    fun decode(context: Context, uri: Uri, maxDim: Int = 1024): DecodedImage? {
        return try {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            var w = bounds.outWidth
            var h = bounds.outHeight
            while (max(w, h) / 2 >= maxDim && max(w, h) / 2 > 0) {
                w /= 2
                h /= 2
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                ?: return null

            var bitmap = decoded
            val largest = max(bitmap.width, bitmap.height)
            if (largest > maxDim) {
                val scale = maxDim.toFloat() / largest.toFloat()
                val scaled = Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                )
                if (scaled !== bitmap) {
                    bitmap.recycle()
                    bitmap = scaled
                }
            }
            DecodedImage(
                bitmap = bitmap,
                base64 = Util.bitmapToBase64Jpeg(bitmap, 80),
                name = displayName(context, uri)
            )
        } catch (e: Exception) {
            CrashLog.log(e)
            null
        }
    }

    private fun displayName(context: Context, uri: Uri): String {
        return try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    cursor.getString(idx)?.takeIf { it.isNotBlank() } ?: "Photo"
                } else {
                    "Photo"
                }
            } ?: "Photo"
        } catch (e: Exception) {
            "Photo"
        }
    }
}

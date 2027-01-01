package com.excellence.assistant.capture

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.excellence.assistant.util.CrashLog

/**
 * Transparent permission-only activity. Launched from the bubble (or Chat /
 * Tools buttons) with FLAG_ACTIVITY_NEW_TASK; immediately shows the system
 * screen-capture prompt via createScreenCaptureIntent().
 *
 * The result (resultCode + data) is handed straight to CaptureService, which
 * does the one-shot grab. Nothing is cached: on Android 14 the consent token
 * is single-use, so EVERY capture comes back through this activity and asks
 * the system prompt afresh. That is deliberate — a re-requested prompt always
 * works, a reused dead token never does.
 */
class CaptureConsentActivity : Activity() {

    private val projectionManager: MediaProjectionManager by lazy {
        getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            Toast.makeText(
                this,
                "EX will ask to look at your screen once — tap Start now.",
                Toast.LENGTH_LONG
            ).show()
            startActivityForResult(projectionManager.createScreenCaptureIntent(), REQ_CONSENT)
        } catch (e: Exception) {
            CrashLog.log(e)
            ScreenshotController.deliver(null)
            finish()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CONSENT) {
            if (resultCode == RESULT_OK && data != null) {
                val intent = Intent(this, CaptureService::class.java)
                intent.putExtra(EXTRA_RESULT_CODE, resultCode)
                intent.putExtra(EXTRA_DATA, data)
                try {
                    if (Build.VERSION.SDK_INT >= 26) {
                        ContextCompat.startForegroundService(this, intent)
                    } else {
                        startService(intent)
                    }
                } catch (e: Exception) {
                    CrashLog.log(e)
                    ScreenshotController.deliver(null)
                }
            } else {
                Toast.makeText(this, "Screen capture cancelled", Toast.LENGTH_SHORT).show()
                ScreenshotController.deliver(null)
            }
        }
        finish()
    }

    companion object {
        const val REQ_CONSENT = 4201
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
    }
}

package com.excellence.assistant.capture

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/**
 * API 28-29 only: asks for MediaProjection consent, then hands the result to
 * CaptureService, which does the VirtualDisplay + ImageReader grab.
 */
class CaptureConsentActivity : Activity() {

    private val projectionManager: MediaProjectionManager by lazy {
        getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 30) {
            finish()
            return
        }
        startActivityForResult(projectionManager.createScreenCaptureIntent(), REQ_CONSENT)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CONSENT) {
            if (resultCode == RESULT_OK && data != null) {
                val intent = Intent(this, CaptureService::class.java)
                intent.putExtra(EXTRA_RESULT_CODE, resultCode)
                intent.putExtra(EXTRA_DATA, data)
                startService(intent)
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

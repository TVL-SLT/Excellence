package com.excellence.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.excellence.assistant.capture.ScreenshotController
import com.excellence.assistant.overlay.BubbleService
import com.excellence.assistant.safety.SafetyFilter
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.util.CrashLog
import com.excellence.assistant.util.Util

/**
 * Reads the current app, window text and focused editable text.
 * Detects stuck signals locally and (in Coach mode only) pulses the bubble.
 * Never captures or reads banking / password / OTP screens.
 */
class ExAccessibilityService : AccessibilityService() {

    private val settings by lazy { SettingsStore(this) }
    private val screenReader by lazy { ScreenReader() }
    private val detector = StuckDetector()
    private val mainHandler = Handler(Looper.getMainLooper())

    var currentPackage: String? = null
    private var blockedPackage: String? = null
    private var lastCollectAt = 0L

    private val typingPauseRunnable = Runnable {
        val suggestion = detector.noteTypingPaused(System.currentTimeMillis())
        if (suggestion != null) maybePulse(suggestion)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (!settings.watching || settings.paused) return
        val now = System.currentTimeMillis()
        val pkg = event.packageName?.toString()

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg != null && pkg != currentPackage) {
            currentPackage = pkg
            val label = Util.appLabel(this, pkg)
            if (SafetyFilter.isBlockedPackage(pkg, label)) {
                blockedPackage = pkg
                detector.noteInteraction(now)
                return
            }
            if (blockedPackage != null && blockedPackage != pkg) blockedPackage = null
            detector.noteAppSwitch(now)?.let { maybePulse(it) }
            lastCollectAt = 0L
            mainHandler.removeCallbacks(typingPauseRunnable)
            detector.noteTextChanged("", now)
        }

        if (blockedPackage != null) return
        detector.noteInteraction(now)

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val node = event.source ?: return
                if (node.isEditable) {
                    val text = event.text?.joinToString(" ") { it?.toString() ?: "" } ?: ""
                    detector.noteTextChanged(text, now)?.let { maybePulse(it) }
                    mainHandler.removeCallbacks(typingPauseRunnable)
                    mainHandler.postDelayed(typingPauseRunnable, StuckDetector.TYPING_PAUSE_MS)
                }
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (now - lastCollectAt < 2000L) return
                lastCollectAt = now
                val root = rootInActiveWindow ?: return
                val hash = screenReader.collect(root).hashCode()
                detector.noteScreenHash(hash, now)?.let { maybePulse(it) }
            }
        }
    }

    override fun onInterrupt() {
        // No-op.
    }

    // ---- read APIs for the EX card ----

    fun currentScreenText(): String? {
        if (blockedPackage != null) return null
        val root = rootInActiveWindow ?: return null
        val pkg = currentPackage
        if (pkg != null && SafetyFilter.isBlockedPackage(pkg, Util.appLabel(this, pkg))) return null
        return screenReader.collect(root)
    }

    fun currentEditableText(): String? {
        if (blockedPackage != null) return null
        val root = rootInActiveWindow ?: return null
        val node = screenReader.findFocusedEditable(root) ?: return null
        return node.text?.toString()
    }

    fun currentAppLabel(): String? = Util.appLabel(this, currentPackage)

    // ---- screenshot ----

    fun captureScreenshot(callback: (Bitmap?) -> Unit) {
        if (blockedPackage != null) {
            callback(null)
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            captureApi30(callback)
        } else {
            ScreenshotController.launchProjectionFlow(this, callback)
        }
    }

    private fun captureApi30(callback: (Bitmap?) -> Unit) {
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        var copy: Bitmap? = null
                        try {
                            copy = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                                ?.copy(Bitmap.Config.ARGB_8888, false)
                        } catch (e: Exception) {
                            copy = null
                        } finally {
                            try {
                                result.hardwareBuffer.close()
                            } catch (e: Exception) {
                            }
                        }
                        mainHandler.post { callback(copy) }
                    }

                    override fun onFailure(errorCode: Int) {
                        mainHandler.post { callback(null) }
                    }
                }
            )
        } catch (e: Exception) {
            callback(null)
        }
    }

    // ---- suggestions ----

    private fun maybePulse(suggestion: String) {
        if (!settings.watching || settings.paused) return
        if (settings.mode != SettingsStore.MODE_COACH) return
        val now = System.currentTimeMillis()
        if (now - settings.lastPulseAt < StuckDetector.COOLDOWN_MS) return
        settings.lastPulseAt = now
        settings.lastSuggestion = suggestion
        BubbleService.pulse(this, suggestion)
    }

    companion object {
        @Volatile
        var instance: ExAccessibilityService? = null
            private set

        fun get(): ExAccessibilityService? = instance
    }
}

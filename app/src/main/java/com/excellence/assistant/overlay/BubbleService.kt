package com.excellence.assistant.overlay

import android.animation.ValueAnimator
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.excellence.assistant.ExApp
import com.excellence.assistant.MainActivity
import com.excellence.assistant.R
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.util.CrashLog
import com.excellence.assistant.util.Util

/**
 * Owns the floating bubble and the small panel that expands from a tap.
 *
 * Bubble-crash fix (master update):
 * - Tap NEVER starts MediaProjection/screenshot. It only expands the small
 *   panel inside this same service (Ask EX / Look at Screen / Rewrite
 *   Clipboard / Open Chat / Close). Capture needs its own explicit tap.
 * - canDrawOverlays is checked before every addView; TYPE_APPLICATION_OVERLAY
 *   is used; addView and the touch handler are wrapped in try/catch and
 *   failures go to CrashLog instead of killing the app.
 * - The foreground-service notification is kept the whole time.
 * - Opening MainActivity (Open Chat) uses FLAG_ACTIVITY_NEW_TASK.
 */
class BubbleService : Service() {

    private lateinit var windowManager: WindowManager
    private val settings by lazy { SettingsStore(this) }

    private var bubbleView: TextView? = null
    private var pulseAnimator: ValueAnimator? = null
    private var panelController: BubblePanelController? = null
    private var whatsappController: WhatsAppReplyController? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        try {
            Util.startForeground(this, NOTIF_ID, buildNotification())
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        safeBubble("showBubble") { showBubble() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            when (intent?.action) {
                ACTION_STOP -> {
                    stopSelf()
                    return START_NOT_STICKY
                }
                ACTION_OPEN_CARD -> showPanel(intent.getStringExtra(EXTRA_PREFILL))
                ACTION_CLOSE_CARD -> closePanel()
                ACTION_PULSE -> pulse(intent.getStringExtra(EXTRA_TEXT) ?: "EX has a suggestion.")
                ACTION_WHATSAPP -> showWhatsAppCard(intent)
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        try {
            stopPulse()
            removeBubble()
            panelController?.dispose()
            whatsappController?.dispose()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        super.onDestroy()
    }

    private inline fun safeBubble(label: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            CrashLog.log(e)
            try {
                Toast.makeText(this, "EX bubble hit a problem ($label). Details in Settings > Crash Log.", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
            }
        }
    }

    // ---- bubble window ----

    private fun showBubble() {
        if (bubbleView != null) return
        if (!Settings.canDrawOverlays(this)) {
            safeToast("Overlay permission is off — EX bubble hidden. Turn it on in EX Settings.")
            return
        }
        // Themed inflation with a code-built fallback (OverlayViews) — a
        // service context has no app theme, so raw LayoutInflater.from(this)
        // is exactly what used to crash the bubble. Never returns null.
        val view = OverlayViews.inflateBubble(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 300
        }
        attachBubbleTouch(view, params)
        try {
            windowManager.addView(view, params)
            bubbleView = view
        } catch (e: Exception) {
            CrashLog.log(e)
            bubbleView = null
            safeToast("EX bubble couldn't be shown. Details in Settings > Crash Log.")
        }
    }

    private fun removeBubble() {
        try {
            bubbleView?.let { windowManager.removeView(it) }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        bubbleView = null
    }

    private fun attachBubbleTouch(view: View, params: WindowManager.LayoutParams) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longPressed = false

        val longPressRunnable = Runnable {
            longPressed = true
            safeBubble("longPress") {
                view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                togglePause()
            }
        }

        view.setOnTouchListener { v, event ->
            try {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        startX = params.x
                        startY = params.y
                        moved = false
                        longPressed = false
                        v.postDelayed(longPressRunnable, 550)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        if (Math.abs(dx) > slop || Math.abs(dy) > slop) {
                            moved = true
                            v.removeCallbacks(longPressRunnable)
                            params.x = startX + dx.toInt()
                            params.y = startY + dy.toInt()
                            try {
                                windowManager.updateViewLayout(v, params)
                            } catch (e: Exception) {
                                CrashLog.log(e)
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.removeCallbacks(longPressRunnable)
                        // A tap only expands/closes the small panel. It never
                        // captures the screen and never opens an activity.
                        if (!moved && !longPressed) togglePanel()
                        true
                    }
                    else -> false
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                false
            }
        }
    }

    private fun togglePause() {
        settings.paused = !settings.paused
        stopPulse()
        safeToast(if (settings.paused) "EX paused watching." else "EX resumed watching.")
        updateNotification()
    }

    // ---- panel (same service, replaces the old crashing card) ----

    private fun togglePanel() {
        val existing = panelController
        if (existing != null && existing.isShowing()) {
            closePanel()
        } else {
            showPanel(null)
        }
    }

    private fun showPanel(prefill: String?) {
        if (!Settings.canDrawOverlays(this)) {
            safeToast("Grant overlay permission first (EX Settings > Permissions).")
            return
        }
        stopPulse()
        val existing = panelController
        if (existing != null && existing.isShowing()) {
            existing.updatePrefill(prefill)
            return
        }
        val controller = BubblePanelController(this, windowManager, object : BubblePanelController.Callback {
            override fun onClose() = closePanel()

            override fun onHideForCapture() {
                // Bubble out of the shot; the panel hides itself.
                removeBubble()
            }

            override fun onRestoreAfterCapture() {
                showBubble()
            }
        })
        controller.show(prefill)
        panelController = controller
    }

    private fun closePanel() {
        try {
            panelController?.dispose()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        panelController = null
    }

    private fun showWhatsAppCard(intent: Intent) {
        if (!Settings.canDrawOverlays(this)) return
        try {
            whatsappController?.dispose()
            val action: Notification.Action? =
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_WP_ACTION)
            val controller = WhatsAppReplyController(
                this,
                windowManager,
                intent.getStringExtra(EXTRA_WP_SENDER) ?: "",
                intent.getStringExtra(EXTRA_WP_TEXT) ?: "",
                intent.getStringExtra(EXTRA_WP_DRAFT) ?: "",
                action
            )
            controller.show()
            whatsappController = controller
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    // ---- pulse ----

    private fun pulse(text: String) {
        settings.lastSuggestion = text
        val view = bubbleView ?: return
        if (pulseAnimator != null) return
        try {
            pulseAnimator = ValueAnimator.ofFloat(1f, 1.18f).apply {
                duration = 850
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { animator ->
                    try {
                        val scale = animator.animatedValue as Float
                        view.scaleX = scale
                        view.scaleY = scale
                    } catch (e: Exception) {
                        CrashLog.log(e)
                    }
                }
                start()
            }
        } catch (e: Exception) {
            CrashLog.log(e)
            pulseAnimator = null
        }
    }

    private fun stopPulse() {
        try {
            pulseAnimator?.cancel()
            pulseAnimator = null
            bubbleView?.let {
                it.scaleX = 1f
                it.scaleY = 1f
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    // ---- notification (kept for the whole foreground service life) ----

    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = when {
            !settings.watching -> "Watching stopped"
            settings.paused -> "Paused — long-press the bubble to resume"
            else -> "Watching — tap the bubble to talk"
        }
        return NotificationCompat.Builder(this, ExApp.CHANNEL_SERVICES)
            .setContentTitle("Excellence")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            nm.notify(NOTIF_ID, buildNotification())
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun safeToast(message: String) {
        try {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    companion object {
        const val ACTION_STOP = "com.excellence.assistant.action.STOP"
        const val ACTION_OPEN_CARD = "com.excellence.assistant.action.OPEN_CARD"
        const val ACTION_CLOSE_CARD = "com.excellence.assistant.action.CLOSE_CARD"
        const val ACTION_PULSE = "com.excellence.assistant.action.PULSE"
        const val ACTION_WHATSAPP = "com.excellence.assistant.action.WHATSAPP"
        const val EXTRA_TEXT = "text"
        const val EXTRA_PREFILL = "prefill"
        const val EXTRA_WP_SENDER = "wp_sender"
        const val EXTRA_WP_TEXT = "wp_text"
        const val EXTRA_WP_DRAFT = "wp_draft"
        const val EXTRA_WP_ACTION = "wp_action"
        const val NOTIF_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, BubbleService::class.java)
            startServiceCompat(context, intent)
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, BubbleService::class.java))
            } catch (e: Exception) {
                CrashLog.log(e)
            }
        }

        fun pulse(context: Context, text: String) {
            val intent = Intent(context, BubbleService::class.java)
                .setAction(ACTION_PULSE)
                .putExtra(EXTRA_TEXT, text)
            startServiceCompat(context, intent)
        }

        fun openCard(context: Context, prefill: String? = null) {
            val intent = Intent(context, BubbleService::class.java)
                .setAction(ACTION_OPEN_CARD)
            if (!prefill.isNullOrEmpty()) intent.putExtra(EXTRA_PREFILL, prefill)
            startServiceCompat(context, intent)
        }

        fun closeCard(context: Context) {
            val intent = Intent(context, BubbleService::class.java)
                .setAction(ACTION_CLOSE_CARD)
            startServiceCompat(context, intent)
        }

        fun showWhatsApp(
            context: Context,
            sender: String,
            text: String,
            draft: String,
            action: Notification.Action?
        ) {
            val intent = Intent(context, BubbleService::class.java)
                .setAction(ACTION_WHATSAPP)
                .putExtra(EXTRA_WP_SENDER, sender)
                .putExtra(EXTRA_WP_TEXT, text)
                .putExtra(EXTRA_WP_DRAFT, draft)
            if (action != null) intent.putExtra(EXTRA_WP_ACTION, action)
            startServiceCompat(context, intent)
        }

        private fun startServiceCompat(context: Context, intent: Intent) {
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                CrashLog.log(e)
            }
        }
    }
}

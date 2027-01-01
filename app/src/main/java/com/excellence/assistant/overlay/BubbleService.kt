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
import com.excellence.assistant.util.Util

/**
 * Owns the floating bubble, the EX card and the WhatsApp reply card.
 * The bubble never opens a card by itself — only a tap does.
 */
class BubbleService : Service() {

    private lateinit var windowManager: WindowManager
    private val settings by lazy { SettingsStore(this) }

    private var bubbleView: TextView? = null
    private var pulseAnimator: ValueAnimator? = null
    private var cardController: ExCardController? = null
    private var whatsappController: WhatsAppReplyController? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        Util.startForeground(this, NOTIF_ID, buildNotification())
        showBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_OPEN_CARD -> showCard(intent.getStringExtra(EXTRA_PREFILL))
            ACTION_CLOSE_CARD -> closeCard()
            ACTION_PULSE -> pulse(intent.getStringExtra(EXTRA_TEXT) ?: "EX has a suggestion.")
            ACTION_WHATSAPP -> showWhatsAppCard(intent)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopPulse()
        removeBubble()
        cardController?.dispose()
        whatsappController?.dispose()
        super.onDestroy()
    }

    // ---- bubble ----

    private fun showBubble() {
        if (bubbleView != null) return
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Overlay permission is off — EX bubble hidden.", Toast.LENGTH_SHORT).show()
            return
        }
        val view = LayoutInflater.from(this).inflate(R.layout.view_bubble, null) as TextView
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
            bubbleView = null
        }
    }

    private fun removeBubble() {
        try {
            bubbleView?.let { windowManager.removeView(it) }
        } catch (e: Exception) {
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
            view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            togglePause()
        }

        view.setOnTouchListener { v, event ->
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
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPressRunnable)
                    if (!moved && !longPressed) openCard()
                    true
                }
                else -> false
            }
        }
    }

    private fun togglePause() {
        settings.paused = !settings.paused
        stopPulse()
        Toast.makeText(
            this,
            if (settings.paused) "EX paused watching." else "EX resumed watching.",
            Toast.LENGTH_SHORT
        ).show()
        updateNotification()
    }

    // ---- cards ----

    private fun openCard() = showCard(null)

    private fun showCard(prefill: String?) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Grant overlay permission first.", Toast.LENGTH_SHORT).show()
            return
        }
        stopPulse()
        val existing = cardController
        if (existing != null) {
            existing.updatePrefill(prefill)
            return
        }
        val controller = ExCardController(this, windowManager, object : ExCardController.Callback {
            override fun onClose() = closeCard()
        })
        controller.show(prefill)
        cardController = controller
    }

    private fun closeCard() {
        cardController?.dispose()
        cardController = null
    }

    private fun showWhatsAppCard(intent: Intent) {
        if (whatsappController != null) whatsappController?.dispose()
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
    }

    // ---- pulse ----

    private fun pulse(text: String) {
        settings.lastSuggestion = text
        val view = bubbleView ?: return
        if (pulseAnimator != null) return
        pulseAnimator = ValueAnimator.ofFloat(1f, 1.18f).apply {
            duration = 850
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animator ->
                val scale = animator.animatedValue as Float
                view.scaleX = scale
                view.scaleY = scale
            }
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        bubbleView?.let {
            it.scaleX = 1f
            it.scaleY = 1f
        }
    }

    // ---- notification ----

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
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        try {
            nm.notify(NOTIF_ID, buildNotification())
        } catch (e: Exception) {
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
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BubbleService::class.java))
        }

        fun pulse(context: Context, text: String) {
            val intent = Intent(context, BubbleService::class.java)
                .setAction(ACTION_PULSE)
                .putExtra(EXTRA_TEXT, text)
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                // App is backgrounded; the suggestion is skipped.
            }
        }

        fun openCard(context: Context, prefill: String? = null) {
            val intent = Intent(context, BubbleService::class.java)
                .setAction(ACTION_OPEN_CARD)
            if (!prefill.isNullOrEmpty()) intent.putExtra(EXTRA_PREFILL, prefill)
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
            }
        }

        fun closeCard(context: Context) {
            context.startService(
                Intent(context, BubbleService::class.java).setAction(ACTION_CLOSE_CARD)
            )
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
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
            }
        }
    }
}

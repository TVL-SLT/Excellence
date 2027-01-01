package com.excellence.assistant.notifications

import android.app.Notification
import android.app.PendingIntent
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.excellence.assistant.ExApp
import com.excellence.assistant.MainActivity
import com.excellence.assistant.R
import com.excellence.assistant.ai.AiController
import com.excellence.assistant.overlay.BubbleService
import com.excellence.assistant.safety.SafetyFilter
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.util.CrashLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Reads incoming WhatsApp notifications, drafts a reply in the user's tone
 * and shows a card. Never auto-sends. Groups are skipped unless enabled.
 * OTP and bank alerts are ignored.
 */
class WhatsAppListenerService : NotificationListenerService() {

    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())
    private var lastKey: String? = null
    private var lastAt = 0L

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg != WHATSAPP && pkg != WHATSAPP_BUSINESS) return

        val settings = SettingsStore(this)
        if (!settings.watching) return

        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return
        if (SafetyFilter.isOtpOrBankMessage(title) || SafetyFilter.isOtpOrBankMessage(text)) return

        val isGroup = extras.getBoolean("android.isGroupConversation", false)
        if (isGroup && !settings.replyToGroups) return

        val actions = sbn.notification.actions ?: return
        var replyAction: Notification.Action? = null
        for (action in actions) {
            val remoteInputs = action.remoteInputs
            if (remoteInputs != null && remoteInputs.isNotEmpty()) {
                replyAction = action
                break
            }
        }
        if (replyAction == null) return

        val key = sbn.key
        val now = System.currentTimeMillis()
        if (key == lastKey && now - lastAt < DEDUPE_MS) return
        lastKey = key
        lastAt = now

        val sender = title.ifEmpty { "WhatsApp" }
        val message = text.ifEmpty { return }
        val controller = AiController(applicationContext)
        scope.launch {
            controller.draftReply(sender, message) { draft ->
                if (draft.isNullOrBlank()) return@draftReply
                if (Settings.canDrawOverlays(this@WhatsAppListenerService)) {
                    BubbleService.showWhatsApp(
                        this@WhatsAppListenerService, sender, message, draft, replyAction
                    )
                } else {
                    postDraftNotification(sender, message, draft)
                }
            }
        }
    }

    private fun postDraftNotification(sender: String, message: String, draft: String) {
        try {
            val pi = PendingIntent.getActivity(
                this,
                0,
                android.content.Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(this, ExApp.CHANNEL_WHATSAPP)
                .setContentTitle("$sender: $message")
                .setContentText(draft)
                .setStyle(NotificationCompat.BigTextStyle().bigText(draft))
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(this).notify(sender.hashCode(), notification)
        } catch (e: Exception) {
            // notifications may be disabled
        }
    }

    companion object {
        private const val WHATSAPP = "com.whatsapp"
        private const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"
        private const val DEDUPE_MS = 4000L
    }
}

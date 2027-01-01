package com.excellence.assistant.notifications

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.excellence.assistant.ExApp
import com.excellence.assistant.MainActivity
import com.excellence.assistant.R
import com.excellence.assistant.ai.AiController
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.ExtrasRepository
import com.excellence.assistant.overlay.BubbleService
import com.excellence.assistant.safety.SafetyFilter
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.util.CrashLog
import com.excellence.assistant.util.Util
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Notification Access (optional, explained in Settings):
 * - Stores recent notifications LOCALLY on the phone only, so EX can answer
 *   "summarise my notifications" / "missed WhatsApp messages" / "important
 *   notifications today". Banking/OTP items are never stored.
 * - For WhatsApp DMs, drafts a reply and shows the reply card. Never auto-sends.
 *   Groups are skipped unless enabled. OTP and bank alerts are ignored.
 */
class WhatsAppListenerService : NotificationListenerService() {

    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())
    private var lastKey: String? = null
    private var lastAt = 0L

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            if (sbn == null) return
            val pkg = sbn.packageName ?: return
            if (pkg == packageName) return

            val extras = sbn.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            if (title.isEmpty() && text.isEmpty()) return

            val settings = SettingsStore(this)
            val appLabel = Util.appLabel(this, pkg) ?: pkg

            // 1) Local store (on-device only) for notification summaries.
            val sensitive = SafetyFilter.isOtpOrBankMessage(title) ||
                SafetyFilter.isOtpOrBankMessage(text) ||
                SafetyFilter.isBlockedPackage(pkg, appLabel)
            if (!sensitive) {
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            ExtrasRepository(ExDatabase.get(applicationContext)).storeNotification(
                                pkg = pkg,
                                appLabel = appLabel,
                                title = title,
                                text = text,
                                postedAt = sbn.postTime
                            )
                        }
                    } catch (e: Exception) {
                        CrashLog.log(e)
                    }
                }
            }

            // 2) WhatsApp draft replies only.
            if (pkg != WHATSAPP && pkg != WHATSAPP_BUSINESS) return
            if (!settings.watching) return
            if (sensitive) return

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
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun postDraftNotification(sender: String, message: String, draft: String) {
        try {
            val pi = PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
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
            CrashLog.log(e)
        }
    }

    companion object {
        private const val WHATSAPP = "com.whatsapp"
        private const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"
        private const val DEDUPE_MS = 4000L

        fun hasContactsPermission(): Boolean = false // placeholder kept out of runtime paths
    }

    // Contacts permission is checked by callers (chat commands) before dialing.
    @Suppress("unused")
    private fun contactsGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    @Suppress("unused")
    private fun requiresPostNotifications(): Boolean = Build.VERSION.SDK_INT >= 33
}

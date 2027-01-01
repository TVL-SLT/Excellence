package com.excellence.assistant.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.ExtrasRepository
import com.excellence.assistant.memory.MemoryRepository
import com.excellence.assistant.memory.SkillEntity
import com.excellence.assistant.tools.AppLauncher
import com.excellence.assistant.tools.CalendarHelper
import com.excellence.assistant.tools.DeviceInfo
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.util.CrashLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Runs a saved Skill. Skills are saved instructions/workflows EX follows —
 * they are data on the phone, not new app code, and the UI says so honestly.
 *
 * Step mini-language (workflow skills):
 *   open_app:<name>            open a real app
 *   read_clipboard             put clipboard text into context
 *   rewrite:<mode>             AI rewrite of current context
 *   calendar_today             today's real calendar events
 *   summarise_notifications    grouped recent notifications (on-device)
 *   battery                    battery/storage/Android status
 *   ai:<instruction>           AI step using everything collected so far
 *   copy_result                copy final text back to clipboard
 *   share_result               share final text via Android share sheet
 */
object SkillRunner {

    suspend fun run(
        context: Context,
        skill: SkillEntity,
        input: String,
        ai: AiController
    ): String {
        return try {
            when (skill.type.lowercase()) {
                "workflow" -> runWorkflow(context, skill, input, ai)
                else -> runPrompt(context, skill, input, ai)
            }
        } catch (e: Exception) {
            CrashLog.log(e)
            "Skill “${skill.name}” hit a problem: ${e.message}"
        }
    }

    private suspend fun runPrompt(
        context: Context,
        skill: SkillEntity,
        input: String,
        ai: AiController
    ): String {
        val clipboard = clipboardText(context)
        val effectiveInput = when {
            input.isNotBlank() -> input
            clipboard.isNotBlank() -> clipboard
            else -> return "Give me something to work with for “${skill.name}”: type it here, " +
                "copy it first, or attach an image."
        }
        val systemExtra = buildString {
            append("You are running the user's saved EX skill “${skill.name}”.")
            if (skill.prompt.isNotBlank()) append('\n').append(skill.prompt)
        }
        val result = ai.simpleAsk(
            systemExtra = systemExtra,
            userText = effectiveInput.take(6000)
        )
        return when {
            result.error != null -> "Error: ${result.error}"
            result.text.isNullOrBlank() -> "Skill “${skill.name}” returned no text."
            result.modelUsed.isNullOrBlank() -> result.text
            else -> result.text + "\n— via ${result.modelUsed}"
        }
    }

    private suspend fun runWorkflow(
        context: Context,
        skill: SkillEntity,
        input: String,
        ai: AiController
    ): String {
        val steps = ExtrasRepository.parseSteps(skill.steps)
        if (steps.isEmpty()) return runPrompt(context, skill, input, ai)

        val settings = SettingsStore(context)
        val extras = ExtrasRepository(ExDatabase.get(context))
        val contextParts = mutableListOf<String>()
        if (input.isNotBlank()) contextParts.add("User input: $input")
        val outputs = mutableListOf<String>()
        var lastAiText = ""

        for (step in steps) {
            val trimmed = step.trim()
            val head = trimmed.substringBefore(":").lowercase()
            val arg = trimmed.substringAfter(":", "").trim()
            try {
                when (head) {
                    "open_app", "open" -> {
                        val msg = AppLauncher.openAppByName(context, arg)
                        outputs.add(msg)
                    }
                    "read_clipboard", "clipboard" -> {
                        val clip = clipboardText(context)
                        if (clip.isBlank()) {
                            outputs.add("Clipboard is empty — copy something first.")
                        } else {
                            contextParts.add("Clipboard text:\n$clip")
                        }
                    }
                    "calendar_today", "calendar" -> {
                        contextParts.add("Calendar today:\n" + CalendarHelper.daySummary(context, 0))
                    }
                    "summarise_notifications", "notifications" -> {
                        contextParts.add(notificationsSummary(context, extras))
                    }
                    "battery", "phone_status", "device" -> {
                        contextParts.add(DeviceInfo.phoneSummary(context, settings))
                    }
                    "rewrite" -> {
                        val mode = arg.lowercase().ifBlank { "professional" }
                        val source = contextParts.joinToString("\n").ifBlank { input }
                        val result = ai.simpleAsk(
                            systemExtra = "Rewrite the given text: $mode. Reply only with the rewritten text.",
                            userText = source.take(6000)
                        )
                        if (result.error != null) {
                            outputs.add("Rewrite failed: ${result.error}")
                        } else if (!result.text.isNullOrBlank()) {
                            lastAiText = result.text
                            contextParts.add("Rewritten ($mode):\n${result.text}")
                        }
                    }
                    "ai" -> {
                        val result = ai.simpleAsk(
                            systemExtra = arg.ifBlank { skill.prompt },
                            userText = contextParts.joinToString("\n").ifBlank { input }
                                .ifBlank { "No extra input." }
                                .take(8000)
                        )
                        if (result.error != null) {
                            outputs.add("AI step failed: ${result.error}")
                        } else if (!result.text.isNullOrBlank()) {
                            lastAiText = result.text
                            contextParts.add(result.text)
                            outputs.add(result.text)
                        }
                    }
                    "copy_result", "copy" -> {
                        val toCopy = lastAiText.ifBlank { outputs.joinToString("\n") }
                        if (toCopy.isNotBlank()) {
                            setClipboardText(context, toCopy)
                            outputs.add("Copied to clipboard.")
                        }
                    }
                    "share_result", "share" -> {
                        val toShare = lastAiText.ifBlank { outputs.joinToString("\n") }
                        if (toShare.isNotBlank()) shareText(context, toShare)
                    }
                    else -> {
                        // Unknown step: treat it as an AI instruction so user-written workflows still do something sensible.
                        val result = ai.simpleAsk(
                            systemExtra = "Follow this workflow step: $trimmed",
                            userText = contextParts.joinToString("\n").ifBlank { input }.take(6000)
                        )
                        if (!result.text.isNullOrBlank()) {
                            lastAiText = result.text
                            outputs.add(result.text)
                        }
                    }
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                outputs.add("Step “$trimmed” failed: ${e.message}")
            }
        }

        val collected = outputs.filter { it.isNotBlank() }
        val finalText = when {
            collected.isNotEmpty() -> collected.joinToString("\n\n")
            lastAiText.isNotBlank() -> lastAiText
            contextParts.isNotEmpty() -> contextParts.joinToString("\n\n")
            else -> "Skill “${skill.name}” finished with nothing to show."
        }
        return if (skill.name.equals("Daily Plan", ignoreCase = true)) {
            finalText
        } else {
            finalText
        }
    }

    /** Grouped-by-app local summary. Shared with chat notification commands. */
    suspend fun notificationsSummary(context: Context, extras: ExtrasRepository): String {
        val recent = extras.recentNotifications(80)
        if (recent.isEmpty()) {
            return "No recent notifications stored on this phone. " +
                "If you want these summaries, turn on Notification Access in EX Settings."
        }
        val grouped = recent.groupBy { it.appLabel.ifBlank { it.pkg } }
        val sb = StringBuilder("Recent notifications (on this phone, newest first):\n")
        grouped.entries.take(8).forEach { (app, items) ->
            sb.append("\n").append(app).append(" (").append(items.size).append(")\n")
            items.take(4).forEach { n ->
                val time = SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(n.postedAt))
                sb.append("• [").append(time).append("] ")
                if (n.title.isNotBlank()) sb.append(n.title).append(": ")
                sb.append(n.text.take(160)).append('\n')
            }
        }
        return sb.toString().trim()
    }

    fun todayNotificationsSummary(context: Context, extras: ExtrasRepository, list: List<com.excellence.assistant.memory.NotificationEntity>): String {
        if (list.isEmpty()) return "No notifications stored for today yet."
        val grouped = list.groupBy { it.appLabel.ifBlank { it.pkg } }
        val sb = StringBuilder()
        grouped.entries.forEach { (app, items) ->
            sb.append(app).append(" (").append(items.size).append("):\n")
            items.take(5).forEach { n ->
                sb.append("• ")
                if (n.title.isNotBlank()) sb.append(n.title).append(": ")
                sb.append(n.text.take(160)).append('\n')
            }
        }
        return sb.toString().trim()
    }

    private fun clipboardText(context: Context): String {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip ?: return ""
            if (clip.itemCount == 0) return ""
            clip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
        } catch (e: Exception) {
            CrashLog.log(e)
            ""
        }
    }

    private fun setClipboardText(context: Context, text: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("EX", text))
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun shareText(context: Context, text: String) {
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Share from EX"))
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    /** Convenience used by Daily Plan when steps were hand-edited away. */
    suspend fun dailyPlanFallback(context: Context, ai: AiController): String {
        val extras = ExtrasRepository(ExDatabase.get(context))
        val calendar = CalendarHelper.daySummary(context, 0)
        val notifs = notificationsSummary(context, extras)
        val device = DeviceInfo.phoneSummary(context, SettingsStore(context))
        val memories = MemoryRepository(ExDatabase.get(context)).recentMemories(5)
            .joinToString("\n") { "- ${it.text}" }
        val result = ai.simpleAsk(
            systemExtra = "Make a short practical plan for today in a friendly Nigerian tone. " +
                "Must-dos first, then one quick win. Brief bullets, no lecture.",
            userText = "Calendar:\n$calendar\n\nNotifications:\n$notifs\n\nPhone:\n$device\n\nRecent memories:\n$memories"
        )
        return result.error ?: result.text ?: "$calendar\n\n$notifs"
    }
}

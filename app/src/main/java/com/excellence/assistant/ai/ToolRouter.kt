package com.excellence.assistant.ai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import com.excellence.assistant.tools.AppLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Approved tools. Every call is confirmed by the user before it runs.
 * Safe actions only: dialer/WhatsApp open prefilled — the user presses
 * call/send themselves. There are deliberately NO in-app notes/tasks tools:
 * EX opens the user's real Notes and Calendar apps instead.
 */
object ToolRouter {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun declarations(): List<JSONObject> = listOf(
        fn(
            "web_search",
            "Search the web and return the top results with titles and links.",
            "query" to "Search query"
        ),
        fn(
            "youtube_search",
            "Search YouTube and open the results.",
            "query" to "Search query"
        ),
        fn(
            "dial_contact",
            "Open the phone dialer prefilled with a contact's number. The user presses call.",
            "name" to "Contact name"
        ),
        fn(
            "open_app",
            "Open an installed app by name (WhatsApp, Canva, Calculator, Calendar, Notes, Gallery…).",
            "name" to "App name"
        ),
        fn(
            "whatsapp_message",
            "Open a WhatsApp chat prefilled with a message. The user presses send.",
            "name" to "Contact name",
            "message" to "Message text"
        ),
        fn(
            "set_alarm",
            "Open the Clock alarm screen for a time. The user saves it there.",
            "hour" to "Hour 0-23",
            "minute" to "Minute 0-59",
            "label" to "Alarm label"
        ),
        fn(
            "set_timer",
            "Open the Clock timer screen. The user starts it there.",
            "seconds" to "Timer length in seconds",
            "label" to "Timer label"
        )
    )

    suspend fun execute(context: Context, call: FunctionCall): String = withContext(Dispatchers.IO) {
        val args = call.args
        try {
            when (call.name) {
                "web_search" -> webSearch(args.optString("query"))
                "youtube_search" -> {
                    val q = URLEncoder.encode(args.optString("query"), "UTF-8")
                    val intent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.youtube.com/results?search_query=$q")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    "Opened YouTube search for “${args.optString("query")}”."
                }
                "dial_contact" -> dialContact(context, args.optString("name"))
                "open_app" -> AppLauncher.openAppByName(context, args.optString("name"))
                "whatsapp_message" -> whatsappMessage(
                    context,
                    args.optString("name"),
                    args.optString("message")
                )
                "set_alarm" -> {
                    val hour = args.optString("hour").toIntOrNull() ?: 7
                    val minute = args.optString("minute").toIntOrNull() ?: 0
                    AppLauncher.openAlarm(context, hour.coerceIn(0, 23), minute.coerceIn(0, 59), args.optString("label"))
                }
                "set_timer" -> {
                    val secs = args.optString("seconds").toIntOrNull() ?: 300
                    AppLauncher.openTimer(context, secs.coerceAtLeast(10), args.optString("label"))
                }
                else -> "Unknown tool “${call.name}”."
            }
        } catch (e: Exception) {
            "Tool failed: ${e.message}"
        }
    }

    private fun fn(name: String, description: String, vararg props: Pair<String, String>): JSONObject {
        val properties = JSONObject()
        val required = JSONArray()
        props.forEach { (key, desc) ->
            properties.put(key, JSONObject().put("type", "string").put("description", desc))
            required.put(key)
        }
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put(
                "parameters",
                JSONObject()
                    .put("type", "object")
                    .put("properties", properties)
                    .put("required", required)
            )
    }

    private fun webSearch(query: String): String {
        val url = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36")
            .build()
        client.newCall(request).execute().use { response ->
            val html = response.body?.string() ?: return "Search failed."
            val pattern = Regex(
                "<a[^>]*class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>",
                RegexOption.DOT_MATCHES_ALL
            )
            val results = pattern.findAll(html).take(5).map { m ->
                val link = m.groupValues[1]
                val title = m.groupValues[2].replace(Regex("<[^>]+>"), "").trim()
                title to link
            }.toList()
            if (results.isEmpty()) return "No results for “$query”."
            return results.mapIndexed { i, (title, link) -> "${i + 1}. $title\n$link" }
                .joinToString("\n")
        }
    }

    private fun dialContact(context: Context, name: String): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return "Contacts permission is off. Grant it in EX Settings > Permissions, then ask me to call again."
        }
        val hit = AppLauncher.findContact(context, name)
            ?: return "Contact “$name” not found."
        if (hit.number.isBlank()) {
            return "“${hit.name}” is in contacts but has no phone number saved. I opened the dialer instead."
        }
        return AppLauncher.openDialer(context, hit.number)
    }

    private fun whatsappMessage(context: Context, name: String, message: String): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return "Contacts permission is off. Grant it in EX Settings > Permissions, then ask me again."
        }
        val hit = AppLauncher.findContact(context, name)
        return if (hit == null) {
            AppLauncher.openAppByName(context, "WhatsApp") +
                " (“$name” wasn't found in contacts, so open the chat there.)"
        } else {
            AppLauncher.openWhatsAppMessage(context, hit.number, message)
        }
    }
}

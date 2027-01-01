package com.excellence.assistant.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.MemoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Approved tools. Every call is confirmed in the EX card before it runs.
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
            "Open the phone dialer for a contact by name.",
            "name" to "Contact name"
        ),
        fn(
            "open_app",
            "Open an installed app by name.",
            "name" to "App name"
        ),
        fn(
            "create_note",
            "Save a note in the user's notes list.",
            "title" to "Note title",
            "body" to "Note body"
        ),
        fn(
            "create_task",
            "Create a task or reminder.",
            "title" to "Task title",
            "due" to "Due date text like 'tomorrow', optional"
        ),
        fn(
            "set_timer",
            "Set a timer or alarm using the clock app.",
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
                "open_app" -> openApp(context, args.optString("name"))
                "create_note" -> {
                    val repo = MemoryRepository(ExDatabase.get(context))
                    repo.addNote(args.optString("title"), args.optString("body"))
                    "Saved note “${args.optString("title")}”."
                }
                "create_task" -> {
                    val repo = MemoryRepository(ExDatabase.get(context))
                    repo.addTask(args.optString("title"), parseDue(args.optString("due")))
                    "Created task “${args.optString("title")}”."
                }
                "set_timer" -> {
                    val secs = args.optString("seconds").toIntOrNull() ?: 300
                    val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, secs)
                        putExtra(AlarmClock.EXTRA_MESSAGE, args.optString("label"))
                        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    "Timer set for ${secs / 60} min."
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
        val filterUri = Uri.withAppendedPath(
            ContactsContract.Contacts.CONTENT_FILTER_URI,
            Uri.encode(name)
        )
        context.contentResolver.query(
            filterUri,
            arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.DISPLAY_NAME
            ),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getString(0)
                val displayName = cursor.getString(1)
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID + " = ?",
                    arrayOf(id),
                    null
                )?.use { phones ->
                    if (phones.moveToFirst()) {
                        val number = phones.getString(0)
                        context.startActivity(
                            Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                        return "Dialing $displayName ($number)."
                    }
                }
                context.startActivity(
                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return "Opened dialer for $displayName."
            }
        }
        return "Contact “$name” not found."
    }

    private fun openApp(context: Context, name: String): String {
        val pm = context.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(query, 0)
        val target = apps.firstOrNull {
            it.loadLabel(pm).toString().contains(name, ignoreCase = true)
        } ?: return "App “$name” not found."
        val launch = pm.getLaunchIntentForPackage(target.activityInfo.packageName)
            ?: return "App “$name” cannot be opened."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return "Opened ${target.loadLabel(pm)}."
    }

    private fun parseDue(text: String): Long? {
        val t = text.trim().lowercase()
        if (t.isEmpty()) return null
        if (t.startsWith("tomorrow")) return MemoryRepository.daysFromNow(1)
        if (t.startsWith("today")) return System.currentTimeMillis()
        val days = Regex("(\\d+)\\s*day").find(t)?.groupValues?.get(1)?.toIntOrNull()
        if (days != null) return MemoryRepository.daysFromNow(days)
        return null
    }
}

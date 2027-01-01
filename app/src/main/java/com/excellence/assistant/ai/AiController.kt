package com.excellence.assistant.ai

import android.content.Context
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.MemoryRepository
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.util.CrashLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class ScreenContext(
    val appPackage: String?,
    val appLabel: String?,
    val screenText: String?,
    val editableText: String?,
    val screenshotBase64: String?
)

interface AiUi {
    fun onAnswer(text: String)
    fun onToolCall(call: FunctionCall)
    fun onError(message: String)
}

/**
 * Orchestrates Gemini: persona + memories + screen context + tools.
 */
class AiController(private val appContext: Context) {

    private val settings = SettingsStore(appContext)
    private val gemini = GeminiClient(settings)
    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())

    fun ask(userText: String, screen: ScreenContext?, ui: AiUi) {
        if (!settings.hasApiKey) {
            ui.onError("Add your Gemini API key in Settings first.")
            return
        }
        scope.launch {
            val repo = MemoryRepository(ExDatabase.get(appContext))
            val memories = repo.relevantMemories(userText)
            val history = repo.chatHistory(10)
            val system = ExSystem.systemPrompt(settings.mode, memories)

            val contents = mutableListOf<GeminiContent>()
            history.forEach {
                contents.add(GeminiContent(it.role, listOf(GeminiPart(text = it.text))))
            }

            val parts = mutableListOf<GeminiPart>()
            val message = buildString {
                if (screen != null) {
                    append("Current app: ").append(screen.appLabel ?: screen.appPackage ?: "unknown")
                    append('\n')
                    if (!screen.screenText.isNullOrBlank()) {
                        append("Visible screen text:\n").append(screen.screenText.take(4000)).append('\n')
                    }
                    if (!screen.editableText.isNullOrBlank()) {
                        append("Text in the focused input: ").append(screen.editableText).append('\n')
                    }
                }
                append(userText)
            }
            parts.add(GeminiPart(text = message))
            if (screen?.screenshotBase64 != null) {
                parts.add(GeminiPart(inlineData = InlineData("image/jpeg", screen.screenshotBase64)))
            }
            contents.add(GeminiContent("user", parts))

            val response = withContext(Dispatchers.IO) {
                gemini.generate(system, contents, ToolRouter.declarations())
            }
            if (response.error != null) {
                ui.onError(response.error)
                return@launch
            }
            val call = response.functionCall
            if (call != null) {
                ui.onToolCall(call)
                return@launch
            }
            val text = response.text ?: "…"
            repo.saveChat("user", userText)
            repo.saveChat("model", text)
            ui.onAnswer(text)
        }
    }

    fun executeApproved(call: FunctionCall, ui: AiUi) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { ToolRouter.execute(appContext, call) }
            ui.onAnswer(result)
        }
    }

    fun draftReply(sender: String, message: String, onDone: (String?) -> Unit) {
        if (!settings.hasApiKey) {
            onDone(null)
            return
        }
        scope.launch {
            val system = ExSystem.systemPrompt(settings.mode, emptyList())
            val user = "Draft a short WhatsApp reply to $sender. Their message: \"$message\". " +
                "Reply only with the reply text, in the user's tone, in their language."
            val response = withContext(Dispatchers.IO) {
                gemini.generate(
                    system,
                    listOf(GeminiContent("user", listOf(GeminiPart(text = user))))
                )
            }
            onDone(response.text?.trim()?.trim('"'))
        }
    }

    fun captionImage(base64: String, onDone: (String, String) -> Unit) {
        scope.launch {
            val (caption, keywords) = captionImageSuspend(base64)
            onDone(caption, keywords)
        }
    }

    suspend fun captionImageSuspend(base64: String): Pair<String, String> =
        withContext(Dispatchers.IO) {
            if (!settings.hasApiKey) return@withContext "photo" to ""
            val prompt = "Describe this image in at most 12 words and list 5 keywords. " +
                "Reply as JSON: {\"caption\": \"...\", \"keywords\": [\"a\", \"b\"]}"
            val response = gemini.generate(
                "You caption photos for a personal gallery.",
                listOf(
                    GeminiContent(
                        "user",
                        listOf(
                            GeminiPart(text = prompt),
                            GeminiPart(inlineData = InlineData("image/jpeg", base64))
                        )
                    )
                )
            )
            parseCaption(response)
        }

    suspend fun expandQuerySuspend(query: String): String = withContext(Dispatchers.IO) {
        if (!settings.hasApiKey) return@withContext query
        val response = gemini.generate(
            "You help search a photo gallery.",
            listOf(
                GeminiContent(
                    "user",
                    listOf(
                        GeminiPart(
                            text = "Give 6 short keywords for finding photos about: $query. " +
                                "Reply with keywords only, separated by spaces."
                        )
                    )
                )
            )
        )
        val expanded = response.text?.trim()
        if (expanded.isNullOrBlank()) query else "$query $expanded"
    }

    private fun parseCaption(response: GeminiResponse): Pair<String, String> {
        val text = response.text ?: ""
        val json = extractJson(text)
        return if (json != null) {
            val caption = json.optString("caption", "photo").ifBlank { "photo" }
            val keywords = json.optJSONArray("keywords")?.let { arr ->
                (0 until arr.length()).joinToString(" ") { arr.optString(it) }
            } ?: ""
            caption to keywords
        } else {
            text.ifBlank { "photo" }.take(60) to ""
        }
    }

    fun expandQuery(query: String, onDone: (String) -> Unit) {
        scope.launch {
            if (!settings.hasApiKey) {
                onDone(query)
                return@launch
            }
            val response = withContext(Dispatchers.IO) {
                gemini.generate(
                    "You help search a photo gallery.",
                    listOf(
                        GeminiContent(
                            "user",
                            listOf(
                                GeminiPart(
                                    text = "Give 6 short keywords for finding photos about: $query. " +
                                        "Reply with keywords only, separated by spaces."
                                )
                            )
                        )
                    )
                )
            }
            val expanded = response.text?.trim()
            onDone(if (expanded.isNullOrBlank()) query else "$query $expanded")
        }
    }

    fun testConnection(onDone: (String) -> Unit) {
        if (!settings.hasApiKey) {
            onDone("No API key set")
            return
        }
        scope.launch {
            val response = withContext(Dispatchers.IO) {
                gemini.generate(
                    "You are EX.",
                    listOf(GeminiContent("user", listOf(GeminiPart(text = "Reply with exactly: EX online"))))
                )
            }
            onDone(response.error ?: ("OK: " + (response.text ?: "no text")))
        }
    }

    private fun extractJson(text: String): JSONObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            JSONObject(text.substring(start, end + 1))
        } catch (e: Exception) {
            null
        }
    }
}

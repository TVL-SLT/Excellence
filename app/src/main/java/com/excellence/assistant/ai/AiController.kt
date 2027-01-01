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

data class AiResult(
    val text: String? = null,
    val error: String? = null,
    val modelUsed: String? = null
)

interface AiUi {
    fun onAnswer(text: String)

    /** [modelUsed] tells the user which model answered (after a 429 fallback). */
    fun onAnswer(text: String, modelUsed: String?) {
        onAnswer(text)
    }

    fun onToolCall(call: FunctionCall)
    fun onError(message: String)
}

/**
 * Orchestrates Gemini: persona + profile + memories + screen context + tools.
 * Text uses the Settings model; anything with a screenshot/image uses
 * gemini-3.8-flash. The key is only ever read from the encrypted store.
 */
class AiController(private val appContext: Context) {

    private val settings = SettingsStore(appContext)
    private val gemini = GeminiClient(settings)
    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())

    fun ask(
        userText: String,
        screen: ScreenContext?,
        ui: AiUi,
        conversationId: String = "default",
        systemExtra: String? = null,
        saveHistory: Boolean = true
    ) {
        if (!settings.hasApiKey) {
            ui.onError("Add your Gemini API key in Settings first (it stays on this phone).")
            return
        }
        scope.launch {
            try {
                val repo = MemoryRepository(ExDatabase.get(appContext))
                val memories = repo.relevantMemories(userText)
                val history = if (saveHistory) repo.chatHistory(conversationId, 10) else emptyList()
                val system = buildString {
                    append(ExSystem.systemPrompt(settings.mode, memories, settings.profileSummary()))
                    if (!systemExtra.isNullOrBlank()) {
                        append("\n\nExtra instructions for this request:\n").append(systemExtra)
                    }
                }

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

                val isVision = screen?.screenshotBase64 != null
                val response = withContext(Dispatchers.IO) {
                    gemini.generate(
                        system,
                        contents,
                        ToolRouter.declarations(),
                        preferredModel = if (isVision) SettingsStore.VISION_MODEL else null
                    )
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
                if (saveHistory) {
                    repo.saveChat("user", userText, conversationId)
                    repo.saveChat("model", text, conversationId)
                }
                ui.onAnswer(text, response.modelUsed)
            } catch (e: Exception) {
                CrashLog.log(e)
                ui.onError(e.message ?: "EX hit an error. See Settings > Crash Log.")
            }
        }
    }

    /**
     * One-shot text/image ask used by chat attachments, Tools and Skills.
     * Returns the exact API error on failure so the UI can show it.
     */
    suspend fun simpleAsk(
        systemExtra: String?,
        userText: String,
        imageBase64: String? = null,
        preferredModel: String? = null,
        includeMemories: Boolean = true
    ): AiResult = withContext(Dispatchers.IO) {
        if (!settings.hasApiKey) {
            return@withContext AiResult(error = "No Gemini API key set. Add it in Settings (it stays on this phone).")
        }
        val repo = MemoryRepository(ExDatabase.get(appContext))
        val memories = if (includeMemories) repo.relevantMemories(userText, 5) else emptyList()
        val system = buildString {
            append(ExSystem.systemPrompt(settings.mode, memories, settings.profileSummary()))
            if (!systemExtra.isNullOrBlank()) {
                append("\n\nExtra instructions for this request:\n").append(systemExtra)
            }
        }
        val parts = mutableListOf<GeminiPart>(GeminiPart(text = userText))
        if (imageBase64 != null) {
            parts.add(GeminiPart(inlineData = InlineData("image/jpeg", imageBase64)))
        }
        val response = gemini.generate(
            system,
            listOf(GeminiContent("user", parts)),
            preferredModel = preferredModel
                ?: if (imageBase64 != null) SettingsStore.VISION_MODEL else null
        )
        AiResult(text = response.text, error = response.error, modelUsed = response.modelUsed)
    }

    fun executeApproved(call: FunctionCall, ui: AiUi) {
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { ToolRouter.execute(appContext, call) }
                ui.onAnswer(result)
            } catch (e: Exception) {
                CrashLog.log(e)
                ui.onError(e.message ?: "Tool failed.")
            }
        }
    }

    fun draftReply(sender: String, message: String, onDone: (String?) -> Unit) {
        if (!settings.hasApiKey) {
            onDone(null)
            return
        }
        scope.launch {
            try {
                val system = ExSystem.systemPrompt(
                    settings.mode, emptyList(), settings.profileSummary()
                )
                val user = "Draft a short WhatsApp reply to $sender. Their message: \"$message\". " +
                    "Reply only with the reply text, in the user's tone, in their language."
                val response = withContext(Dispatchers.IO) {
                    gemini.generate(
                        system,
                        listOf(GeminiContent("user", listOf(GeminiPart(text = user))))
                    )
                }
                onDone(response.text?.trim()?.trim('"'))
            } catch (e: Exception) {
                CrashLog.log(e)
                onDone(null)
            }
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
                ),
                preferredModel = SettingsStore.VISION_MODEL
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

    /** Shows the exact success line or the exact API error — nothing hidden. */
    fun testConnection(onDone: (String) -> Unit) {
        if (!settings.hasApiKey) {
            onDone("No API key set — tap Set Key first.")
            return
        }
        scope.launch {
            try {
                val response = withContext(Dispatchers.IO) {
                    gemini.generate(
                        "You are EX.",
                        listOf(GeminiContent("user", listOf(GeminiPart(text = "Reply with exactly: EX online"))))
                    )
                }
                onDone(
                    if (response.error != null) {
                        "Failed via ${response.modelUsed ?: settings.model}: ${response.error}"
                    } else {
                        "Connected — ${response.modelUsed ?: settings.model} answered: ${response.text ?: "no text"}"
                    }
                )
            } catch (e: Exception) {
                onDone("Failed: ${e.message ?: e.toString()}")
            }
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

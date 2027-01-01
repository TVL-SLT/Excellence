package com.excellence.assistant.ai

import com.excellence.assistant.settings.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class InlineData(val mimeType: String, val data: String)

data class FunctionCall(val name: String, val args: JSONObject)

data class GeminiPart(
    val text: String? = null,
    val inlineData: InlineData? = null,
    val functionCall: FunctionCall? = null
)

data class GeminiContent(val role: String, val parts: List<GeminiPart>)

data class GeminiResponse(
    val text: String? = null,
    val functionCall: FunctionCall? = null,
    val error: String? = null
)

/**
 * Minimal Gemini REST client (v1beta). Plain OkHttp + org.json, no heavy SDK.
 */
class GeminiClient(private val settings: SettingsStore) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    suspend fun generate(
        system: String,
        contents: List<GeminiContent>,
        tools: List<JSONObject> = emptyList()
    ): GeminiResponse = withContext(Dispatchers.IO) {
        val key = settings.apiKey
        if (key.isEmpty()) return@withContext GeminiResponse(error = "No Gemini API key set")
        val model = settings.model.ifEmpty { SettingsStore.DEFAULT_MODEL }
        val url =
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key"
        val body = buildRequest(system, contents, tools)
        val request = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string()
                    ?: return@withContext GeminiResponse(error = "Empty response from Gemini")
                parse(raw)
            }
        } catch (e: Exception) {
            GeminiResponse(error = e.message ?: "Network error")
        }
    }

    private fun buildRequest(
        system: String,
        contents: List<GeminiContent>,
        tools: List<JSONObject>
    ): JSONObject {
        val root = JSONObject()
        if (system.isNotEmpty()) {
            root.put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
            )
        }
        val arr = JSONArray()
        contents.forEach { content ->
            val parts = JSONArray()
            content.parts.forEach { part ->
                val o = JSONObject()
                part.text?.let { o.put("text", it) }
                part.inlineData?.let {
                    o.put(
                        "inline_data",
                        JSONObject().put("mime_type", it.mimeType).put("data", it.data)
                    )
                }
                parts.put(o)
            }
            arr.put(JSONObject().put("role", content.role).put("parts", parts))
        }
        root.put("contents", arr)
        if (tools.isNotEmpty()) {
            root.put(
                "tools",
                JSONArray().put(JSONObject().put("function_declarations", JSONArray(tools)))
            )
        }
        root.put(
            "generation_config",
            JSONObject().put("temperature", 0.4).put("max_output_tokens", 1024)
        )
        return root
    }

    private fun parse(raw: String): GeminiResponse {
        return try {
            val root = JSONObject(raw)
            if (root.has("error")) {
                val msg = root.optJSONObject("error")?.optString("message") ?: "Unknown API error"
                return GeminiResponse(error = msg)
            }
            val candidates = root.optJSONArray("candidates")
                ?: return GeminiResponse(error = "No candidates in response")
            val content = candidates.optJSONObject(0)?.optJSONObject("content")
                ?: return GeminiResponse(error = "Empty candidate")
            val parts = content.optJSONArray("parts") ?: JSONArray()
            val sb = StringBuilder()
            var call: FunctionCall? = null
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                if (part.has("text") && !part.isNull("text")) {
                    sb.append(part.getString("text"))
                }
                val fc = part.optJSONObject("functionCall")
                if (fc != null) {
                    call = FunctionCall(
                        fc.optString("name"),
                        fc.optJSONObject("args") ?: JSONObject()
                    )
                }
            }
            GeminiResponse(text = sb.toString().ifEmpty { null }, functionCall = call)
        } catch (e: Exception) {
            GeminiResponse(error = e.message ?: "Parse error")
        }
    }
}

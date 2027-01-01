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
    val error: String? = null,
    /** Model that actually answered — surfaced in the UI after a 429 fallback. */
    val modelUsed: String? = null,
    val httpCode: Int = 0
)

/**
 * Minimal Gemini REST client (v1beta). Plain OkHttp + org.json, no heavy SDK.
 *
 * Model policy:
 * - text/chat uses the model picked in Settings (default gemini-3.5-flash-lite)
 * - screenshot/design/image work passes preferredModel = gemini-3.8-flash
 * - on HTTP 429 (rate limit/quota), 404 (model not found) or 503 (overloaded)
 *   it automatically tries the next model in SettingsStore.MODELS and reports
 *   which model answered via [GeminiResponse.modelUsed].
 *
 * The API key is sent in a header (never in a URL) and only ever read from
 * the encrypted on-device SettingsStore.
 */
class GeminiClient(private val settings: SettingsStore) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    suspend fun generate(
        system: String,
        contents: List<GeminiContent>,
        tools: List<JSONObject> = emptyList(),
        preferredModel: String? = null
    ): GeminiResponse = withContext(Dispatchers.IO) {
        val key = settings.apiKey
        if (key.isEmpty()) {
            return@withContext GeminiResponse(error = "No Gemini API key set. Add it in Settings.")
        }

        val body = buildRequest(system, contents, tools)
        val attemptOrder = modelOrder(preferredModel)
        var lastFailure: GeminiResponse = GeminiResponse(error = "No model answered.")

        for (model in attemptOrder) {
            val url =
                "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            val request = Request.Builder()
                .url(url)
                .header("x-goog-api-key", key)
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val raw = response.body?.string() ?: ""
                    val parsed = parse(raw).copy(
                        httpCode = response.code,
                        modelUsed = model
                    )
                    if (parsed.error == null) {
                        settings.lastModelUsed = model
                        return@withContext parsed
                    }
                    lastFailure = parsed
                    if (!isFallbackWorthy(parsed)) {
                        return@withContext parsed
                    }
                    // 429 / 404 / 503 → try the next model in the list.
                }
            } catch (e: Exception) {
                lastFailure = GeminiResponse(
                    error = "Network error (${model}): ${e.message ?: e.toString()}",
                    modelUsed = model
                )
            }
        }
        lastFailure
    }

    /** Preferred model first, then every dropdown model in list order (deduped). */
    private fun modelOrder(preferredModel: String?): List<String> {
        val first = when {
            !preferredModel.isNullOrBlank() -> preferredModel
            else -> settings.model
        }
        val out = mutableListOf<String>()
        fun add(m: String) {
            if (m.isNotBlank() && !out.contains(m)) out.add(m)
        }
        add(first)
        SettingsStore.MODELS.forEach { add(it) }
        return out
    }

    private fun isFallbackWorthy(response: GeminiResponse): Boolean {
        if (response.httpCode == 429 || response.httpCode == 404 || response.httpCode == 503) {
            return true
        }
        val e = response.error?.lowercase() ?: return false
        return e.contains("429") || e.contains("resource_exhausted") ||
            e.contains("resource exhausted") || e.contains("rate limit") ||
            e.contains("quota") || e.contains("overloaded") || e.contains("not found")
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
            JSONObject().put("temperature", 0.4).put("max_output_tokens", 1536)
        )
        return root
    }

    private fun parse(raw: String): GeminiResponse {
        if (raw.isBlank()) {
            return GeminiResponse(error = "Empty response from Gemini (HTTP 0: no body)")
        }
        return try {
            val root = JSONObject(raw)
            if (root.has("error")) {
                val err = root.optJSONObject("error")
                val msg = err?.optString("message") ?: "Unknown API error"
                val status = err?.optString("status") ?: ""
                val code = err?.optInt("code", 0) ?: 0
                val prefix = when {
                    code > 0 -> "HTTP $code"
                    status.isNotBlank() -> status
                    else -> "API error"
                }
                return GeminiResponse(error = "$prefix: $msg")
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
            GeminiResponse(error = "Parse error: ${e.message ?: e.toString()}")
        }
    }
}

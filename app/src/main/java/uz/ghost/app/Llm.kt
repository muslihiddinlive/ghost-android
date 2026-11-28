package uz.ghost.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

object Http {
    private val client = OkHttpClient.Builder().callTimeout(40, TimeUnit.SECONDS).build()
    private val JSON = "application/json".toMediaType()

    suspend fun post(url: String, headers: Map<String, String>, body: String): String =
        withContext(Dispatchers.IO) {
            val rb = Request.Builder().url(url).post(body.toRequestBody(JSON))
            headers.forEach { (k, v) -> rb.header(k, v) }
            client.newCall(rb.build()).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}: ${text.take(140)}")
                text
            }
        }
}

interface LlmProvider {
    suspend fun chat(system: String, user: String): String
}

/** Groq va har qanday OpenAI-compatible API uchun. */
class OpenAiCompatProvider(
    private val baseUrl: String,
    private val key: String,
    private val model: String
) : LlmProvider {
    override suspend fun chat(system: String, user: String): String {
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.9)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user)))
            .toString()
        val res = Http.post(
            "$baseUrl/chat/completions",
            mapOf("Authorization" to "Bearer $key"),
            body
        )
        return JSONObject(res).getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    }
}

class GeminiProvider(private val key: String, private val model: String) : LlmProvider {
    override suspend fun chat(system: String, user: String): String {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts",
                JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", user)))))
            .put("generationConfig", JSONObject()
                .put("temperature", 0.9)
                .put("responseMimeType", "application/json"))
            .toString()
        val res = Http.post(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            mapOf("x-goog-api-key" to key),
            body
        )
        return JSONObject(res).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
    }
}

fun createProvider(p: Prefs): LlmProvider = when (p.provider) {
    "gemini" -> GeminiProvider(p.apiKey, p.effectiveModel())
    "custom" -> OpenAiCompatProvider(p.baseUrl, p.apiKey, p.effectiveModel())
    else -> OpenAiCompatProvider("https://api.groq.com/openai/v1", p.apiKey, p.effectiveModel())
}

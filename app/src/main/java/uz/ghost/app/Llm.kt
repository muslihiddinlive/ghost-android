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

    private fun run(rb: Request.Builder, headers: Map<String, String>): String {
        headers.forEach { (k, v) -> rb.header(k, v) }
        client.newCall(rb.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}: ${text.take(140)}")
            return text
        }
    }

    suspend fun post(url: String, headers: Map<String, String>, body: String): String =
        withContext(Dispatchers.IO) {
            run(Request.Builder().url(url).post(body.toRequestBody(JSON)), headers)
        }

    suspend fun get(url: String, headers: Map<String, String>): String =
        withContext(Dispatchers.IO) {
            run(Request.Builder().url(url).get(), headers)
        }
}

interface LlmProvider {
    suspend fun chat(system: String, user: String): String
    /** Provayderdagi hozirgi modellar ro'yxati. */
    suspend fun listModels(): List<String>
    /** Ro'yxatdan suhbat uchun eng mos modelni tanlaydi. */
    fun pickModel(ids: List<String>): String?
}

/** Groq va har qanday OpenAI-compatible API uchun. */
class OpenAiCompatProvider(
    private val baseUrl: String,
    private val key: String,
    private val model: String
) : LlmProvider {

    private val auth get() = mapOf("Authorization" to "Bearer $key")

    override suspend fun chat(system: String, user: String): String {
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.9)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user)))
            .toString()
        val res = Http.post("$baseUrl/chat/completions", auth, body)
        return JSONObject(res).getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    }

    override suspend fun listModels(): List<String> {
        val arr = JSONObject(Http.get("$baseUrl/models", auth)).getJSONArray("data")
        return (0 until arr.length()).map { arr.getJSONObject(it).getString("id") }
    }

    override fun pickModel(ids: List<String>): String? {
        val bad = listOf(
            "whisper", "guard", "tts", "orpheus", "embed", "compound",
            "safeguard", "playai", "transcribe", "image", "vision"
        )
        val ok = ids.filter { id -> bad.none { id.contains(it, true) } }
        val want = listOf(
            "llama-3.3-70b", "gpt-oss-120b", "llama-4-maverick", "gpt-oss-20b",
            "kimi", "qwen", "llama-3.1-8b", "llama"
        )
        for (w in want) ok.firstOrNull { it.contains(w, true) }?.let { return it }
        return ok.firstOrNull()
    }
}

class GeminiProvider(private val key: String, private val model: String) : LlmProvider {

    private val auth get() = mapOf("x-goog-api-key" to key)
    private val root = "https://generativelanguage.googleapis.com/v1beta"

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
        val res = Http.post("$root/models/$model:generateContent", auth, body)
        return JSONObject(res).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
    }

    override suspend fun listModels(): List<String> {
        val arr = JSONObject(Http.get("$root/models?pageSize=200", auth)).getJSONArray("models")
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
            val can = (0 until methods.length()).any { methods.getString(it) == "generateContent" }
            if (can) out.add(m.getString("name").removePrefix("models/"))
        }
        return out
    }

    override fun pickModel(ids: List<String>): String? {
        val bad = listOf("image", "tts", "live", "embed", "vision", "audio", "robotics", "computer", "thinking")
        val ok = ids.filter { id -> bad.none { id.contains(it, true) } }
        val stable = ok.filter { !it.contains("preview") && !it.contains("exp") }
        for (pool in listOf(stable, ok)) {
            pool.filter { it.contains("flash") && !it.contains("lite") }
                .maxOrNull()?.let { return it }
            pool.filter { it.contains("flash") }.maxOrNull()?.let { return it }
        }
        return ok.firstOrNull()
    }
}

fun createProvider(p: Prefs): LlmProvider = when (p.provider) {
    "gemini" -> GeminiProvider(p.apiKey, p.effectiveModel())
    "custom" -> OpenAiCompatProvider(p.baseUrl, p.apiKey, p.effectiveModel())
    else -> OpenAiCompatProvider("https://api.groq.com/openai/v1", p.apiKey, p.effectiveModel())
}

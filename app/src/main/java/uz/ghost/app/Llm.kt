package uz.ghost.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** role: "user" yoki "assistant". imageB64: JPEG base64 (ixtiyoriy). */
data class Msg(val role: String, val text: String, val imageB64: String? = null)

object Http {
    private val client = OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).build()
    private val dl = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    private val JSON = "application/json".toMediaType()

    private fun exec(rb: Request.Builder, headers: Map<String, String>): String {
        headers.forEach { (k, v) -> rb.header(k, v) }
        client.newCall(rb.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}: ${text.take(220)}")
            return text
        }
    }

    suspend fun post(url: String, headers: Map<String, String>, body: String): String =
        withContext(Dispatchers.IO) {
            exec(Request.Builder().url(url).post(body.toRequestBody(JSON)), headers)
        }

    suspend fun get(url: String, headers: Map<String, String>): String =
        withContext(Dispatchers.IO) {
            exec(Request.Builder().url(url).get(), headers)
        }

    suspend fun download(url: String, dest: File) {
        withContext(Dispatchers.IO) {
            dl.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                dest.parentFile?.mkdirs()
                r.body!!.byteStream().use { input ->
                    dest.outputStream().use { out -> input.copyTo(out) }
                }
            }
        }
    }
}

interface LlmProvider {
    suspend fun chat(system: String, msgs: List<Msg>): String
    suspend fun listModels(): List<String>
    fun pickModel(ids: List<String>): String?
    fun pickVisionModel(ids: List<String>): String?
}

/** Groq va har qanday OpenAI-compatible API uchun. */
class OpenAiCompatProvider(
    private val baseUrl: String,
    private val key: String,
    private val model: String
) : LlmProvider {

    private val auth get() = mapOf("Authorization" to "Bearer $key")

    override suspend fun chat(system: String, msgs: List<Msg>): String {
        val arr = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        for (m in msgs) {
            val o = JSONObject().put("role", m.role)
            if (m.imageB64 != null) {
                val content = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", m.text))
                    .put(JSONObject().put("type", "image_url").put("image_url",
                        JSONObject().put("url", "data:image/jpeg;base64," + m.imageB64)))
                o.put("content", content)
            } else {
                o.put("content", m.text)
            }
            arr.put(o)
        }
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.8)
            .put("max_tokens", 700)
            .put("messages", arr)
            .toString()
        val res = Http.post("$baseUrl/chat/completions", auth, body)
        return JSONObject(res).getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    }

    override suspend fun listModels(): List<String> {
        val arr = JSONObject(Http.get("$baseUrl/models", auth)).getJSONArray("data")
        return (0 until arr.length()).map { arr.getJSONObject(it).getString("id") }
    }

    private val notChat = listOf(
        "whisper", "guard", "tts", "orpheus", "embed", "compound",
        "safeguard", "playai", "transcribe"
    )

    override fun pickModel(ids: List<String>): String? {
        val ok = ids.filter { id -> notChat.none { id.contains(it, true) } && !id.contains("vision", true) }
        val want = listOf(
            "llama-3.3-70b", "gpt-oss-120b", "llama-4-maverick", "gpt-oss-20b",
            "kimi", "qwen", "llama-3.1-8b", "llama"
        )
        for (w in want) ok.firstOrNull { it.contains(w, true) }?.let { return it }
        return ok.firstOrNull()
    }

    override fun pickVisionModel(ids: List<String>): String? {
        val ok = ids.filter { id -> notChat.none { id.contains(it, true) } }
        val want = listOf("llama-4-scout", "llama-4-maverick", "qwen3.6", "-vl", "vision")
        for (w in want) ok.firstOrNull { it.contains(w, true) }?.let { return it }
        return null
    }
}

class GeminiProvider(private val key: String, private val model: String) : LlmProvider {

    private val auth get() = mapOf("x-goog-api-key" to key)
    private val root = "https://generativelanguage.googleapis.com/v1beta"

    override suspend fun chat(system: String, msgs: List<Msg>): String {
        val contents = JSONArray()
        for (m in msgs) {
            val parts = JSONArray().put(JSONObject().put("text", m.text))
            if (m.imageB64 != null) {
                parts.put(JSONObject().put("inline_data",
                    JSONObject().put("mime_type", "image/jpeg").put("data", m.imageB64)))
            }
            contents.put(JSONObject()
                .put("role", if (m.role == "assistant") "model" else "user")
                .put("parts", parts))
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts",
                JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.8))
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
            pool.filter { it.contains("flash") && !it.contains("lite") }.maxOrNull()?.let { return it }
            pool.filter { it.contains("flash") }.maxOrNull()?.let { return it }
        }
        return ok.firstOrNull()
    }

    override fun pickVisionModel(ids: List<String>): String? = pickModel(ids)
}

fun createProvider(p: Prefs, vision: Boolean = false): LlmProvider {
    val model = if (vision) p.effectiveVisionModel() else p.effectiveModel()
    return when (p.provider) {
        "gemini" -> GeminiProvider(p.apiKey, model)
        "custom" -> OpenAiCompatProvider(p.baseUrl, p.apiKey, model)
        else -> OpenAiCompatProvider("https://api.groq.com/openai/v1", p.apiKey, model)
    }
}

/**
 * Hamma AI chaqiruvlari shu yerdan o'tadi:
 * - bir vaqtda faqat bitta so'rov (arvoh fonda ishlayotganda ham chat limitga urilmaydi),
 * - 429 (limit) bo'lsa, serverning "try again in ..." vaqtigacha kutib qayta uriniladi,
 * - model topilmasa o'zi tuzatadi.
 */
object Ai {
    private val lock = Mutex()
    private var lastCall = 0L

    suspend fun chat(prefs: Prefs, system: String, msgs: List<Msg>, vision: Boolean = false): String =
        lock.withLock {
            val gap = System.currentTimeMillis() - lastCall
            if (gap < 1200) delay(1200 - gap)
            try {
                call(prefs, system, msgs, vision)
            } finally {
                lastCall = System.currentTimeMillis()
            }
        }

    private fun waitMs(msg: String): Long {
        val i = msg.indexOf("try again in ")
        if (i < 0) return 8000L
        val t = msg.substring(i + 13).takeWhile { it.isLetterOrDigit() || it == '.' }
        var total = 0.0
        for (m in Regex("([0-9]+(?:[.][0-9]+)?)(ms|m|s)").findAll(t)) {
            val v = m.groupValues[1].toDouble()
            total += when (m.groupValues[2]) {
                "ms" -> v
                "m" -> v * 60000.0
                else -> v * 1000.0
            }
        }
        return if (total <= 0.0) 8000L else (total + 500.0).toLong()
    }

    private suspend fun call(prefs: Prefs, system: String, msgs: List<Msg>, vision: Boolean): String {
        var provider = createProvider(prefs, vision)
        var rateTries = 0
        var modelFixed = false
        while (true) {
            try {
                return provider.chat(system, msgs)
            } catch (e: IOException) {
                val m = e.message.orEmpty()
                if (m.contains("HTTP 429") && rateTries < 3) {
                    rateTries++
                    delay(waitMs(m).coerceIn(2000L, 25000L))
                    continue
                }
                val modelProblem = m.contains("HTTP 404") ||
                    m.contains("decommissioned", true) ||
                    m.contains("model_not_found", true) ||
                    m.contains("does not exist", true)
                if (!modelProblem || modelFixed) throw e
                modelFixed = true
                val ids = provider.listModels()
                val best = (if (vision) provider.pickVisionModel(ids) else provider.pickModel(ids))
                    ?: throw IOException("Mos model topilmadi. Sozlamalarda modelni qo'lda yozing.")
                if (vision) prefs.visionModel = best else prefs.model = best
                provider = createProvider(prefs, vision)
            }
        }
    }
}

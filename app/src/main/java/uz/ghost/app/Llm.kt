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

/** Groq, OpenRouter, Mistral va har qanday OpenAI-compatible API uchun. */
class OpenAiCompatProvider(
    private val baseUrl: String,
    private val key: String,
    private val model: String
) : LlmProvider {

    private val auth get() = mapOf("Authorization" to "Bearer $key")
    private var visionIds: Set<String> = emptySet()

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
        val ids = ArrayList<String>()
        val vis = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.getString("id")
            ids.add(id)
            // OpenRouter: architecture.input_modalities, Mistral: capabilities.vision
            val mods = o.optJSONObject("architecture")?.optJSONArray("input_modalities")
            if (mods != null) {
                for (k in 0 until mods.length()) if (mods.getString(k) == "image") vis.add(id)
            }
            if (o.optJSONObject("capabilities")?.optBoolean("vision", false) == true) vis.add(id)
        }
        visionIds = vis
        return ids
    }

    private val notChat = listOf(
        "whisper", "guard", "tts", "orpheus", "embed", "compound",
        "safeguard", "playai", "transcribe", "moderation", "ocr"
    )

    override fun pickModel(ids: List<String>): String? {
        var ok = ids.filter { id -> notChat.none { id.contains(it, true) } && !id.contains("vision", true) }
        if (baseUrl.contains("openrouter")) {
            val free = ok.filter { it.endsWith(":free") }
            if (free.isNotEmpty()) ok = free
        }
        val want = listOf(
            "llama-3.3-70b", "gpt-oss-120b", "mistral-small", "mistral-large", "llama-4-maverick",
            "gpt-oss-20b", "kimi", "qwen", "llama-3.1-8b", "llama"
        )
        for (w in want) ok.firstOrNull { it.contains(w, true) }?.let { return it }
        return ok.firstOrNull()
    }

    override fun pickVisionModel(ids: List<String>): String? {
        val ok = ids.filter { id -> notChat.none { id.contains(it, true) } }
        var pool = ok.filter { it in visionIds }
        if (baseUrl.contains("openrouter")) {
            val free = pool.filter { it.endsWith(":free") }
            if (free.isNotEmpty()) pool = free
        }
        val want = listOf(
            "llama-4-scout", "pixtral-large", "pixtral", "llama-4-maverick", "gemini", "qwen", "-vl", "vision"
        )
        for (w in want) pool.firstOrNull { it.contains(w, true) }?.let { return it }
        pool.firstOrNull()?.let { return it }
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

fun createProvider(p: Prefs, provider: String, key: String, vision: Boolean = false): LlmProvider {
    val model = if (vision) p.effectiveVisionModel(provider) else p.effectiveModel(provider)
    return when (provider) {
        "gemini" -> GeminiProvider(key, model)
        "openrouter" -> OpenAiCompatProvider("https://openrouter.ai/api/v1", key, model)
        "mistral" -> OpenAiCompatProvider("https://api.mistral.ai/v1", key, model)
        "custom" -> OpenAiCompatProvider(p.baseUrl, key, model)
        else -> OpenAiCompatProvider("https://api.groq.com/openai/v1", key, model)
    }
}

/**
 * Hamma AI chaqiruvlari shu yerdan o'tadi:
 * - bir vaqtda faqat bitta so'rov;
 * - bir nechta kalit: navbat bilan ishlatiladi, biri limitga (429) yetsa yoki yaroqsiz (401/403) bo'lsa keyingisiga o'tadi;
 * - asosiy provayder tugasa, boshqa provayderga (kaliti bo'lsa) o'tadi;
 * - model topilmasa o'zi tuzatadi.
 */
object Ai {
    private val lock = Mutex()
    private var lastCall = 0L
    private var rr = 0
    private val cooldown = HashMap<String, Long>()

    private class Cand(val provider: String, val key: String)

    suspend fun chat(prefs: Prefs, system: String, msgs: List<Msg>, vision: Boolean = false): String =
        lock.withLock {
            val gap = System.currentTimeMillis() - lastCall
            if (gap < 1000) delay(1000 - gap)
            try {
                call(prefs, system, msgs, vision)
            } finally {
                lastCall = System.currentTimeMillis()
            }
        }

    private fun candidates(prefs: Prefs): List<Cand> {
        val primary = prefs.provider
        val primaryHas = prefs.keys(primary).isNotEmpty()
        val out = mutableListOf<Cand>()
        for (p in listOf(primary) + PROVIDERS.filter { it != primary }) {
            if (p != primary && primaryHas && !prefs.fallback) continue
            if (p == "custom" && prefs.baseUrl.isBlank()) continue
            val ks = prefs.keys(p)
            if (ks.isEmpty()) continue
            val start = rr % ks.size
            for (i in ks.indices) out.add(Cand(p, ks[(start + i) % ks.size]))
        }
        rr++
        return out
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

    private suspend fun attempt(prefs: Prefs, c: Cand, system: String, msgs: List<Msg>, vision: Boolean): String {
        var provider = createProvider(prefs, c.provider, c.key, vision)
        try {
            return provider.chat(system, msgs)
        } catch (e: IOException) {
            val m = e.message.orEmpty()
            val modelProblem = m.contains("HTTP 404") ||
                m.contains("decommissioned", true) ||
                m.contains("model_not_found", true) ||
                m.contains("does not exist", true) ||
                m.contains("not a valid model", true) ||
                m.contains("No endpoints", true) ||
                m.contains("invalid model", true)
            if (!modelProblem) throw e
            val ids = provider.listModels()
            val best = (if (vision) provider.pickVisionModel(ids) else provider.pickModel(ids))
                ?: throw IOException("Mos model topilmadi. Sozlamalarda modelni qo'lda yozing.")
            if (vision) prefs.setVisionOf(c.provider, best) else prefs.setModelOf(c.provider, best)
            provider = createProvider(prefs, c.provider, c.key, vision)
            return provider.chat(system, msgs)
        }
    }

    private suspend fun call(prefs: Prefs, system: String, msgs: List<Msg>, vision: Boolean): String {
        val cands = candidates(prefs)
        if (cands.isEmpty()) throw IOException("API kalit kiritilmagan")
        var lastErr: IOException? = null
        for (round in 0..1) {
            var soonest = Long.MAX_VALUE
            for (c in cands) {
                val until = cooldown[c.key] ?: 0L
                if (until > System.currentTimeMillis()) {
                    soonest = minOf(soonest, until)
                    continue
                }
                try {
                    return attempt(prefs, c, system, msgs, vision)
                } catch (e: IOException) {
                    lastErr = e
                    val m = e.message.orEmpty()
                    if (m.contains("HTTP 429")) {
                        val u = System.currentTimeMillis() + waitMs(m).coerceIn(5000L, 60000L)
                        cooldown[c.key] = u
                        soonest = minOf(soonest, u)
                    } else if (m.contains("HTTP 401") || m.contains("HTTP 403")) {
                        cooldown[c.key] = System.currentTimeMillis() + 600_000L
                    }
                }
            }
            if (round == 0 && soonest != Long.MAX_VALUE) {
                delay((soonest - System.currentTimeMillis()).coerceIn(1000L, 20000L))
            } else break
        }
        throw lastErr ?: IOException("Barcha kalitlar limitda yoki yaroqsiz. Biroz kuting yoki yana kalit qo'shing.")
    }
}

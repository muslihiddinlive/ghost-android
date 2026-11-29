package uz.ghost.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

val PROVIDERS = listOf("groq", "gemini", "openrouter", "mistral", "custom")

/** API kalitlar va sozlamalar shifrlangan holda saqlanadi. */
class Prefs(ctx: Context) {
    private val sp = EncryptedSharedPreferences.create(
        ctx, "ghost_secure",
        MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    private fun str(k: String, d: String = ""): String = sp.getString(k, d) ?: d
    private fun put(k: String, v: String) = sp.edit().putString(k, v).apply()

    init {
        // eng eski (bitta) kalitni ko'p-kalitli omborga ko'chirish
        val old = (sp.getString("apiKey", "") ?: "").trim()
        if (old.isNotEmpty()) {
            if (PROVIDERS.all { keys(it).isEmpty() }) put("keys_" + provider, old)
            sp.edit().remove("apiKey").apply()
        }
    }

    var provider: String   // asosiy provayder
        get() = str("provider", "groq")
        set(v) = put("provider", v)

    // ---- Kalitlar (har provayder uchun bir nechta) ----
    fun keys(p: String): List<String> =
        str("keys_$p").split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun keysText(p: String): String = keys(p).joinToString("\n")

    fun parseKeys(text: String): List<String> =
        text.split('\n', ',', ';', ' ', '\t').map { it.trim() }.filter { it.length >= 8 }.distinct()

    fun setKeysText(p: String, text: String) = put("keys_$p", parseKeys(text).joinToString("\n"))

    /** Kamida bitta kalit bormi (qaysi provayderda bo'lishidan qat'i nazar). */
    val apiKey: String
        get() = (listOf(provider) + PROVIDERS).flatMap { keys(it) }.firstOrNull() ?: ""

    var fallback: Boolean   // asosiy provayder limitda bo'lsa, boshqasiga o'tish
        get() = sp.getBoolean("fallback", true)
        set(v) = sp.edit().putBoolean("fallback", v).apply()

    /** Skrinshot rejimi: auto = rasm modeli, bo'lmasa OCR; vision = faqat rasm modeli; ocr = faqat telefonda OCR. */
    var shotMode: String
        get() = str("shotMode", "auto")
        set(v) = put("shotMode", v)

    // ---- Modellar (har provayder uchun alohida) ----
    fun modelOf(p: String): String = str("model_$p")
    fun setModelOf(p: String, v: String) = put("model_$p", v.trim())
    fun visionOf(p: String): String = str("vision_$p")
    fun setVisionOf(p: String, v: String) = put("vision_$p", v.trim())

    var baseUrl: String    // faqat "Boshqa" (OpenAI-compatible) uchun
        get() = str("baseUrl")
        set(v) = put("baseUrl", v.trim().trimEnd('/'))
    var interval: Int      // soniya
        get() = sp.getInt("interval", 40)
        set(v) = sp.edit().putInt("interval", v).apply()
    var firstRunDone: Boolean
        get() = sp.getBoolean("firstRunDone", false)
        set(v) = sp.edit().putBoolean("firstRunDone", v).apply()
    var autoTasks: Boolean
        get() = sp.getBoolean("autoTasks", true)
        set(v) = sp.edit().putBoolean("autoTasks", v).apply()
    var contextWatch: Boolean   // foydalanuvchi nima qilayotganini ko'rib yordam berish
        get() = sp.getBoolean("contextWatch", true)
        set(v) = sp.edit().putBoolean("contextWatch", v).apply()
    var lastNotifiedBuild: Int
        get() = sp.getInt("lastNotifiedBuild", 0)
        set(v) = sp.edit().putInt("lastNotifiedBuild", v).apply()
    var taskLog: String
        get() = str("taskLog")
        set(v) = put("taskLog", v)

    fun recentTasks(): List<String> = taskLog.split('|').filter { it.isNotBlank() }

    fun addTask(goal: String) {
        val l = (recentTasks() + goal.replace('|', ' ').take(90)).takeLast(10)
        taskLog = l.joinToString("|")
    }

    fun effectiveModel(p: String = provider): String = modelOf(p).ifBlank {
        when (p) {
            "gemini" -> "gemini-2.5-flash"
            "openrouter" -> "openrouter/free"
            "mistral" -> "mistral-small-latest"
            else -> "llama-3.3-70b-versatile"
        }
    }

    /** Rasm ko'ra oladigan model. */
    fun effectiveVisionModel(p: String = provider): String = visionOf(p).ifBlank {
        when (p) {
            "groq" -> "meta-llama/llama-4-scout-17b-16e-instruct"
            "mistral" -> "pixtral-large-latest"
            else -> effectiveModel(p)
        }
    }
}

package uz.ghost.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** API kalitlar va sozlamalar shifrlangan holda saqlanadi. */
class Prefs(ctx: Context) {
    private val sp = EncryptedSharedPreferences.create(
        ctx, "ghost_secure",
        MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    private val provs = listOf("groq", "gemini", "custom")

    private fun str(k: String, d: String = ""): String = sp.getString(k, d) ?: d
    private fun put(k: String, v: String) = sp.edit().putString(k, v).apply()

    init {
        // eski (bitta) kalitni yangi ko'p-kalitli omborga ko'chirish
        val old = (sp.getString("apiKey", "") ?: "").trim()
        if (old.isNotEmpty()) {
            if (provs.all { keys(it).isEmpty() }) {
                val c = classify(old)
                put("keys_" + (if (c == "custom") provider else c), old)
            }
            sp.edit().remove("apiKey").apply()
        }
    }

    var provider: String   // asosiy provayder: groq | gemini | custom
        get() = str("provider", "groq")
        set(v) = put("provider", v)

    // ---- Kalitlar (har provayder uchun bir nechta) ----
    fun keys(p: String): List<String> =
        str("keys_$p").split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    /** Kamida bitta kalit bormi (qaysi provayderda bo'lishidan qat'i nazar). */
    val apiKey: String
        get() = (listOf(provider) + provs).flatMap { keys(it) }.firstOrNull() ?: ""

    fun allKeysText(): String = provs.flatMap { keys(it) }.joinToString("\n")

    /** Kalit turini boshlanishidan aniqlaydi: gsk_ = Groq, AIza = Gemini, qolgani = boshqa. */
    fun classify(key: String): String = when {
        key.startsWith("gsk_") -> "groq"
        key.startsWith("AIza") -> "gemini"
        else -> "custom"
    }

    fun parseKeys(text: String): List<String> =
        text.split('\n', ',', ';', ' ', '\t').map { it.trim() }.filter { it.length >= 8 }.distinct()

    fun setAllKeys(text: String) {
        val all = parseKeys(text)
        for (p in provs) put("keys_$p", all.filter { classify(it) == p }.joinToString("\n"))
    }

    var fallback: Boolean   // asosiy provayder limitda bo'lsa, boshqasiga o'tish
        get() = sp.getBoolean("fallback", true)
        set(v) = sp.edit().putBoolean("fallback", v).apply()

    // ---- Modellar (har provayder uchun alohida) ----
    fun modelOf(p: String): String = str("model_$p")
    fun setModelOf(p: String, v: String) = put("model_$p", v.trim())
    fun visionOf(p: String): String = str("vision_$p")
    fun setVisionOf(p: String, v: String) = put("vision_$p", v.trim())

    var model: String
        get() = modelOf(provider)
        set(v) = setModelOf(provider, v)
    var visionModel: String
        get() = visionOf(provider)
        set(v) = setVisionOf(provider, v)

    var baseUrl: String    // faqat custom (OpenAI-compatible) uchun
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
            else -> "llama-3.3-70b-versatile"
        }
    }

    /** Rasm ko'ra oladigan model. Gemini'ning flash modellari rasm ko'radi. */
    fun effectiveVisionModel(p: String = provider): String = visionOf(p).ifBlank {
        when (p) {
            "groq" -> "meta-llama/llama-4-scout-17b-16e-instruct"
            else -> effectiveModel(p)
        }
    }
}

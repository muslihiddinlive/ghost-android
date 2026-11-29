package uz.ghost.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** API kalit va sozlamalar shifrlangan holda saqlanadi. */
class Prefs(ctx: Context) {
    private val sp = EncryptedSharedPreferences.create(
        ctx, "ghost_secure",
        MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    private fun str(k: String, d: String = ""): String = sp.getString(k, d) ?: d
    private fun put(k: String, v: String) = sp.edit().putString(k, v).apply()

    var provider: String   // groq | gemini | custom
        get() = str("provider", "groq")
        set(v) = put("provider", v)
    var apiKey: String
        get() = str("apiKey")
        set(v) = put("apiKey", v.trim())
    var model: String
        get() = str("model")
        set(v) = put("model", v.trim())
    var visionModel: String
        get() = str("visionModel")
        set(v) = put("visionModel", v.trim())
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

    fun effectiveModel(): String = model.ifBlank {
        when (provider) {
            "gemini" -> "gemini-2.5-flash"
            else -> "llama-3.3-70b-versatile"
        }
    }

    /** Rasm ko'ra oladigan model. Gemini'ning flash modellari rasm ko'radi. */
    fun effectiveVisionModel(): String = visionModel.ifBlank {
        when (provider) {
            "groq" -> "meta-llama/llama-4-scout-17b-16e-instruct"
            else -> effectiveModel()
        }
    }
}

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

    var provider: String   // groq | gemini | custom
        get() = sp.getString("provider", "groq")!!
        set(v) = sp.edit().putString("provider", v).apply()
    var apiKey: String
        get() = sp.getString("apiKey", "")!!
        set(v) = sp.edit().putString("apiKey", v.trim()).apply()
    var model: String
        get() = sp.getString("model", "")!!
        set(v) = sp.edit().putString("model", v.trim()).apply()
    var baseUrl: String    // faqat custom (OpenAI-compatible) uchun
        get() = sp.getString("baseUrl", "")!!
        set(v) = sp.edit().putString("baseUrl", v.trim().trimEnd('/')).apply()
    var interval: Int      // soniya
        get() = sp.getInt("interval", 40)
        set(v) = sp.edit().putInt("interval", v).apply()

    fun effectiveModel(): String = model.ifBlank {
        when (provider) {
            "gemini" -> "gemini-2.5-flash"
            else -> "llama-3.3-70b-versatile"
        }
    }
}

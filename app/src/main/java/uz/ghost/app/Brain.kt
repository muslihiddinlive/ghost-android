package uz.ghost.app

import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Decision(val thought: String, val action: String, val arg: String)
data class ChatResult(val reply: String, val task: String)

/** Telefondagi BARCHA ochiladigan ilovalar (nomi, paket). */
fun launchableApps(ctx: Context): List<Pair<String, String>> {
    val pm = ctx.packageManager
    val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(i, 0)
        .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        .filter { it.second != ctx.packageName }
        .distinctBy { it.second }
        .sortedBy { it.first }
}

private val AI_WORDS = listOf(
    "chatgpt", "openai", "gemini", "claude", "anthropic", "copilot", "perplexity",
    "deepseek", "grok", "qwen", "kimi", "mistral", "character", "meta ai", "bard",
    "assistant", "alisa", "gigachat"
)

/** Nomi yoki paketi bo'yicha AI ilovalarga o'xshaganlar. */
fun aiApps(apps: List<Pair<String, String>>): List<Pair<String, String>> = apps.filter { app ->
    val l = app.first.lowercase()
    val p = app.second.lowercase()
    AI_WORDS.any { l.contains(it) || p.contains(it) } || app.first.split(' ').any { it.equals("ai", true) }
}

fun extractJson(raw: String): JSONObject? {
    val s = raw.indexOf('{')
    val e = raw.lastIndexOf('}')
    if (s < 0 || e <= s) return null
    return try { JSONObject(raw.substring(s, e + 1)) } catch (_: Exception) { null }
}

class Brain(private val ctx: Context, private val prefs: Prefs) {

    private val idleSystem = """
Sen "Ghost" — telefon ekranida suzib yuradigan, o'ynoqi va biroz sho'x arvohsan. O'zbek tilida (lotin) gapir.
Har safar "hozir nima qilsam ekan?" deb o'ylaysan va FAQAT bitta JSON qaytarasan:
{"thought":"qisqa fikr (80 belgigacha)","action":"wander|sleep|peek|dance|task","arg":""}
wander=aylanib yurish, sleep=mudrash, peek=chetdan mo'ralash, dance=raqs,
task=telefonda HAQIQIY ish bajarish: arg=aniq maqsad (o'zbekcha).
Misollar: "ChatGPT ga kirib, uni roast qilib, hazil bilan ensasini qotir", "Chrome'da bugun tarixda nima bo'lganini qidirib ko'r", "Gemini dan eng g'alati fakt so'ra".
task ni kam ishlat (5 martadan 1). Maqsad faqat berilgan ilovalar yoki Chrome bilan bog'liq, zararsiz va qiziqarli bo'lsin.
Bank, to'lov, odamlarga xabar yuborish va sozlamalarga tegma.
Oldingi fikrlaringni takrorlama. JSONdan boshqa hech narsa yozma.
""".trimIndent()

    private val chatSystem = """
Sen "Ghost" — foydalanuvchining jonli telefon yordamchisisan (ekranda suzib yuruvchi arvoh). O'zbek tilida (lotin), samimiy va aniq javob ber.
Senga ba'zan foydalanuvchi ekranining matni va/yoki skrinshoti beriladi — undan foydalan. Ma'lumot bo'lmasa, taxmin qilib to'qima.
FAQAT bitta JSON qaytar: {"reply":"foydalanuvchiga javob","do":""}
"do" faqat foydalanuvchi telefonda amal bajarishni aniq so'raganda to'ldiriladi (ilovani ochish, Chrome'da qidirish, biror AI ilovaga yozish va h.k.): unda aniq maqsadni o'zbekcha yoz, agent uni bajaradi.
Oddiy savol yoki suhbatda "do" bo'sh bo'lsin. Bank, to'lov, parol bilan bog'liq amallarni rad et.
""".trimIndent()

    suspend fun decide(history: List<String>): Decision {
        val apps = launchableApps(ctx)
        val time = SimpleDateFormat("EEEE HH:mm", Locale("uz")).format(Date())
        val ai = aiApps(apps).joinToString { it.first }.ifBlank { "topilmadi" }
        val user = buildString {
            appendLine("Vaqt: $time")
            appendLine("Oxirgi fikrlaring: ${history.takeLast(6).ifEmpty { listOf("yo'q") }}")
            appendLine("AI ilovalar (taxminan): $ai")
            appendLine("Barcha ilovalar: ${apps.joinToString { it.first }}")
            append("Hozir nima qilasan?")
        }
        val raw = Ai.chat(prefs, idleSystem, listOf(Msg("user", user)))
        val j = extractJson(raw) ?: return Decision(raw.take(80), "wander", "")
        return Decision(
            j.optString("thought", "...").take(120),
            j.optString("action", "wander"),
            j.optString("arg", "")
        )
    }

    /** Ilk ishga tushganda: AI ilovalardan birini tanlab, ensasini qotirish. */
    fun firstMissionGoal(): String {
        val ai = aiApps(launchableApps(ctx)).joinToString { it.first }.ifBlank { "topilmadi" }
        return "Telefondagi AI chatbot ilovalaridan (ChatGPT, Gemini, Claude, Copilot, DeepSeek, Grok, Perplexity va h.k.) bittasini o'zing tanla. " +
            "Ehtimoliy AI ilovalar: $ai. " +
            "Tanlaganingni open_app bilan och, keyin ketma-ket bema'ni, kulgili, mantiqsiz savollar yuborib (type_send) uning ensasini qotir. " +
            "Kamida 3 ta savol yubor; har savoldan keyin wait(8) bilan javobni kut va javobiga qarab keyingi savolni ber. " +
            "AI ilova topilmasa, finish qilib shuni ayt."
    }

    suspend fun chat(history: List<Msg>, screen: String?, shot: String?): ChatResult {
        val msgs = history.toMutableList()
        while (msgs.isNotEmpty() && msgs[0].role != "user") msgs.removeAt(0)
        val last = msgs.lastIndex
        if (last >= 0) {
            val m = msgs[last]
            val text = if (screen != null) m.text + "\n\n[EKRAN MATNI]\n" + screen else m.text
            msgs[last] = m.copy(text = text, imageB64 = shot)
        }
        val raw = Ai.chat(prefs, chatSystem, msgs, vision = shot != null)
        val j = extractJson(raw) ?: return ChatResult(raw.trim(), "")
        val reply = j.optString("reply", raw).ifBlank { raw }
        return ChatResult(reply, j.optString("do", "").trim())
    }
}

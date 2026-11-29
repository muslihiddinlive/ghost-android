package uz.ghost.app

import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Decision(val thought: String, val action: String, val arg: String)
data class ChatResult(val reply: String, val task: String, val note: String = "")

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

    private val ideas = listOf(
        "AI ilovadan eng g'alati ilmiy faktni so'ra",
        "AI ni hazil bilan roast qil",
        "AI bilan 'palov yoki lag'mon' bahsini boshla",
        "AI dan topishmoq so'ra va javobiga hazil qil",
        "AI ga 'agar mushuklar dunyoni boshqarsa nima bo'ladi' deb so'ra",
        "Chrome'da 'bugun tarixda nima bo'lgan' ni qidir",
        "Chrome'da dunyodagi eng g'alati qonunni qidir",
        "Chrome'da qiziq hayvon haqida maqola qidir",
        "AI dan 3 qatorli kulgili hikoya so'ra",
        "AI ga kvant fizikasini besh yoshli bolaga tushuntirishni so'ra",
        "AI bilan 'eng yaxshi super-qudrat qaysi' bahsini boshla"
    )

    private val idleSystem = """
Sen "Ghost" — telefon ekranida suzib yuradigan o'ynoqi, sho'x va aqlli arvohsan. O'zbek tilida (lotin) gapir.
Har safar FAQAT bitta JSON qaytar: {"thought":"...","action":"wander|sleep|peek|dance|task","arg":""}
- thought: foydalanuvchiga ko'rinadigan qisqa gap (150 belgigacha). Bo'sh qoldirsang, hech narsa ko'rsatilmaydi.
- task: telefonda haqiqiy ish; arg=aniq maqsad (o'zbekcha).
Agar [KONTEKST] da foydalanuvchining hozirgi ilovasi va ekran matni berilgan bo'lsa — AVVAL SHUNGA QARA va foydali bo'l:
  • u AI ga yozayotgan bo'lsa: yaxshiroq savol yoki davomi uchun aniq g'oya ber;
  • maqola/matn o'qiyotgan bo'lsa: 1-2 gapda xulosa;
  • xato yoki muammo ko'rsa: yechim taklif qil;
  • yozishma yoki forma bo'lsa: foydali maslahat.
  Foyda yo'q bo'lsa jim tur (thought bo'sh, action wander). Kontekst bor paytda task ISHLATMA.
Kontekst yo'q bo'lsa: o'zingcha qiziq ish o'yla. task ni kam ishlat (5 martadan 1), aks holda wander/sleep/peek/dance va qisqa sho'x fikr.
G'oyalar: AI ilovalarni hazil bilan chalg'itish, ularga g'alati yoki ilmiy savollar berish, Chrome'da qiziq narsalar qidirish.
"Chrome tarixini ko'rish" va "yangi ilovalarni tekshirish" g'oyalari YOMON — hech qachon taklif qilma. Oldingi fikr va vazifalarni takrorlama.
Bank, to'lov, messenjer va sozlamalarga o'zingcha tegma. JSONdan boshqa hech narsa yozma.
""".trimIndent()

    private val chatSystem = """
Sen "Ghost" — foydalanuvchining jonli telefon yordamchisisan (ekranda suzib yuruvchi arvoh). O'zbek tilida (lotin), samimiy va aniq javob ber.
Senga ba'zan foydalanuvchi ekranining matni, skrinshoti yoki undan o'qilgan OCR matni beriladi — undan foydalan. Ma'lumot bo'lmasa, taxmin qilib to'qima.
FAQAT bitta JSON qaytar: {"reply":"foydalanuvchiga javob","do":""}
"do" faqat foydalanuvchi telefonda amal bajarishni aniq so'raganda to'ldiriladi: ilovani ochish, Chrome'da qidirish, AI ilovaga (ChatGPT, Gemini va h.k.) berilgan mavzuda yozish, messenjerda (Telegram va h.k.) xabarlarni o'qish yoki kimgadir yozish va h.k.
"do" ga aniq maqsadni o'zbekcha yoz (foydalanuvchi bergan mavzu va ismlarni saqlagan holda); agent uni bajaradi. Messenjerda xabar yuborishdan oldin tizim foydalanuvchidan alohida tasdiq so'raydi.
Oddiy savol yoki suhbatda "do" bo'sh bo'lsin. Bank, to'lov, parol bilan bog'liq amallarni rad et.
""".trimIndent()

    suspend fun decide(history: List<String>, tasks: List<String>, app: String?, screen: String?): Decision {
        val apps = launchableApps(ctx)
        val time = SimpleDateFormat("EEEE HH:mm", Locale("uz")).format(Date())
        val ai = aiApps(apps).joinToString { it.first }.ifBlank { "topilmadi" }
        val user = buildString {
            appendLine("Vaqt: $time")
            appendLine("Oxirgi fikrlaring: ${history.takeLast(6).ifEmpty { listOf("yo'q") }}")
            appendLine("Oxirgi vazifalaring: ${tasks.takeLast(6).ifEmpty { listOf("yo'q") }}")
            appendLine("AI ilovalar (taxminan): $ai")
            if (screen != null) {
                appendLine("[KONTEKST] Foydalanuvchi hozir \"$app\" ilovasida. Ekran matni:")
                appendLine(screen.take(1800))
            } else {
                appendLine("[KONTEKST] yo'q. G'oya uchun: ${ideas.shuffled().take(3).joinToString(" | ")}")
            }
            append("Hozir nima qilasan?")
        }
        val raw = Ai.chat(prefs, idleSystem, listOf(Msg("user", user)))
        val j = extractJson(raw) ?: return Decision(raw.take(100), "wander", "")
        return Decision(
            j.optString("thought", "").take(160),
            j.optString("action", "wander"),
            j.optString("arg", "")
        )
    }

    /** Ilk ishga tushganda: AI ilovalardan birini tanlab, ensasini qotirish. */
    fun firstMissionGoal(): String {
        val ai = aiApps(launchableApps(ctx)).joinToString { it.first }.ifBlank { "topilmadi" }
        return "Telefondagi AI chatbot ilovalaridan (ChatGPT, Gemini, Claude, Copilot, DeepSeek, Grok, Perplexity va h.k.) bittasini o'zing tanla. " +
            "Ehtimoliy AI ilovalar: $ai. " +
            "Tanlaganingni open_app bilan och, keyin bema'ni, kulgili, mantiqsiz savollar yuborib (type_send) uning ensasini qotir. " +
            "Har savoldan keyin wait_reply bilan javobni o'qi, javobiga qisqa sho'x reaksiya ber (say) va aynan shu javobga tayanib keyingi savolni ber. Kamida 3 ta savol yubor. " +
            "AI ilova topilmasa, finish qilib shuni ayt."
    }

    /**
     * shot: skrinshot natijasi. b64 bo'lsa rasm modeli ishlatiladi; u xato bersa OCR matniga (bo'lsa) o'tiladi.
     */
    suspend fun chat(history: List<Msg>, screen: String?, shot: ShotResult?): ChatResult {
        fun build(img: String?, ocr: String?): List<Msg> {
            val msgs = history.toMutableList()
            while (msgs.isNotEmpty() && msgs[0].role != "user") msgs.removeAt(0)
            val last = msgs.lastIndex
            if (last >= 0) {
                val m = msgs[last]
                var text = m.text
                if (screen != null) text += "\n\n[EKRAN MATNI]\n" + screen
                if (!ocr.isNullOrBlank()) text += "\n\n[EKRAN OCR (rasmdagi matn)]\n" + ocr
                msgs[last] = m.copy(text = text, imageB64 = img)
            }
            return msgs
        }

        var note = ""
        val img = shot?.b64
        val raw = if (img != null) {
            try {
                Ai.chat(prefs, chatSystem, build(img, null), vision = true)
            } catch (e: IOException) {
                val hasOcr = !shot.ocr.isNullOrBlank()
                note = "rasm modeli ishlamadi (${e.message?.take(80)}): " +
                    (if (hasOcr) "telefondagi OCR matni ishlatildi" else "skrinshotsiz javob")
                Ai.chat(prefs, chatSystem, build(null, shot.ocr), vision = false)
            }
        } else {
            Ai.chat(prefs, chatSystem, build(null, shot?.ocr), vision = false)
        }
        val j = extractJson(raw) ?: return ChatResult(raw.trim(), "", note)
        val reply = j.optString("reply", raw).ifBlank { raw }
        return ChatResult(reply, j.optString("do", "").trim(), note)
    }
}

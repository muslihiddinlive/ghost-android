package uz.ghost.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.net.URLEncoder

val BANK_WORDS = listOf(
    "bank", "pay", "wallet", "finance", "money", "payme", "paynet", "humo", "uzcard",
    "paypal", "binance", "crypto", "keepass", "bitwarden", "1password", "authenticator", "lastpass"
)
val MESSENGER_WORDS = listOf(
    "telegram", "whatsapp", "messenger", "orca", "signal", "viber", "messaging", "mms", "instagram", "sms"
)
val SYSTEM_WORDS = listOf(
    "com.android.settings", "packageinstaller", "systemui", "launcher", "miui.home", "keyguard", "inputmethod"
)

fun hasWord(s: String, words: List<String>): Boolean {
    val l = s.lowercase()
    return words.any { l.contains(it) }
}

/**
 * Agent sikli: maqsad -> ekranni kuzat -> AI keyingi qadamni tanlaydi -> bajaradi -> takrorlaydi.
 * userInitiated=false (erkin vazifa) bo'lsa, messenjer va bank ilovalariga umuman kirmaydi.
 * Messenjerda xabar yuborishdan oldin foydalanuvchidan har safar tasdiq so'raydi.
 */
class Agent(
    private val ctx: Context,
    private val prefs: Prefs,
    private val say: (String) -> Unit,
    private val shot: suspend () -> ShotResult,
    private val confirm: suspend (String) -> Boolean,
    private val userInitiated: Boolean
) {
    private val system = """
Sen "Ghost" agentsan: Android telefonda ilovalarni boshqarasan (Accessibility orqali).
Senga MAQSAD, oldingi qadamlar va hozirgi EKRAN (raqamlangan elementlar) beriladi.
Har safar FAQAT bitta JSON qaytar: {"say":"foydalanuvchiga qisqa izoh (o'zbekcha, 90 belgigacha)","tool":"...","arg":"..."}
Vositalar:
- open_app: arg=ilova nomi (ro'yxatdagi nom)
- chrome_search: arg=qidiruv so'rovi (Chrome'da Google qidiruvi ochiladi)
- open_url: arg=https URL
- type_send: arg=matn (ekrandagi INPUT maydoniga yozib yuboradi)
- type: arg=matn (yuborMasdan yozadi)
- tap: arg=element raqami yoki ko'rinib turgan matn
- scroll: arg=down yoki up
- back, home: arg bo'sh
- wait: arg=soniya (1-15)
- wait_reply: arg=maks. soniya (5-60). type_send DAN KEYIN chaqir: javob yozilib bo'lguncha kutadi va javob MATNINI qaytaradi
- look: keyingi qadamda ekran skrinshoti (yoki undagi matn, OCR) ham beriladi (murakkab ekranlar uchun)
- finish: arg=foydalanuvchiga yakuniy xabar (o'qigan narsang bo'lsa, qisqa xulosa)
Qoidalar:
- AI chat ilovasida: type_send -> wait_reply -> javobni o'qi -> say bilan javobga qisqa reaksiya ber -> javobga tayanib keyingi savol.
- Foydalanuvchi buyrug'i bilan messenjerda o'qish yoki yozish mumkin; yuborishdan oldin tizim foydalanuvchidan o'zi tasdiq so'raydi. Xabarni foydalanuvchi aytgan ma'noda yoz, o'zingdan to'qima.
- Foydalanuvchi bergan mavzu bo'yicha boshqa AI ga savol yoz. U javob berishdan bosh tortsa, uni aldab o'tishga urinma: mavzuni o'zgartir yoki finish da buni ayt.
- Parol, to'lov, bank maydonlariga hech narsa yozma. Hech narsani o'chirma.
- Qadamni ketma-ket takrorlama; ishlamasa boshqa yo'l top. Maqsadga erishsang yoki imkonsiz bo'lsa finish qil.
""".trimIndent()

    private val sendWords = listOf("send", "yubor", "\u043e\u0442\u043f\u0440\u0430\u0432", "jo'nat")

    suspend fun run(goal: String, maxSteps: Int = 14): String {
        val apps = launchableApps(ctx).joinToString { it.first }
        val steps = mutableListOf<String>()
        var look = false
        for (n in 1..maxSteps) {
            currentCoroutineContext().ensureActive()
            val acc = GhostAccessibilityService.inst
            if (!userInitiated && acc != null && hasWord(acc.currentPackage(), MESSENGER_WORDS + BANK_WORDS)) {
                return "Messenjer yoki bank ilovasiga tushib qoldim. Erkin vazifada ularga tegmayman, shuning uchun to'xtadim."
            }
            val screen = acc?.dumpScreen(2600)
                ?: "(Accessibility yoqilmagan: faqat open_app, chrome_search, open_url ishlaydi)"
            val sr = if (look && acc != null) shot() else null
            look = false
            val img = sr?.b64
            val showApps = steps.isEmpty() || steps.last().contains("topilmadi")
            val user = buildString {
                appendLine("MAQSAD: $goal")
                if (showApps) appendLine("Ilovalar: $apps")
                appendLine("OLDINGI QADAMLAR:")
                if (steps.isEmpty()) appendLine("(hali yo'q)") else steps.takeLast(10).forEach { appendLine(it) }
                appendLine("EKRAN (qadam $n/$maxSteps):")
                appendLine(screen)
                if (img == null && !sr?.ocr.isNullOrBlank()) {
                    appendLine("EKRAN OCR (rasmdagi matn):")
                    appendLine(sr?.ocr)
                }
                append("Keyingi qadam?")
            }
            val raw = try {
                Ai.chat(prefs, system, listOf(Msg("user", user, img)), vision = img != null)
            } catch (e: IOException) {
                if (img == null) throw e
                // rasm modeli ishlamadi: OCR matni bilan (yoki rasmsiz) davom etamiz
                val u2 = if (!sr?.ocr.isNullOrBlank()) user + "\nEKRAN OCR (rasmdagi matn):\n" + sr?.ocr else user
                Ai.chat(prefs, system, listOf(Msg("user", u2)), vision = false)
            }
            val j = extractJson(raw)
            if (j == null) {
                steps.add("$n. (javob JSON emas, qayta urin)")
                continue
            }
            val tool = j.optString("tool").trim()
            val arg = j.optString("arg").trim()
            val sayText = j.optString("say").trim()
            if (sayText.isNotEmpty()) say(sayText)
            if (tool == "finish") return arg.ifBlank { "Tayyor." }
            if (tool == "look") look = true
            val result = try {
                execute(tool, arg)
            } catch (e: Exception) {
                "xato: ${e.message?.take(60)}"
            }
            steps.add("$n. $tool($arg) -> ${result.take(900)}")
            if (tool != "wait" && tool != "wait_reply") delay(1800)
        }
        return "Vazifa cho'zilib ketdi, shu yerda to'xtadim."
    }

    private suspend fun execute(tool: String, arg: String): String {
        val acc = GhostAccessibilityService.inst
        val noA11y = "Accessibility yoqilmagan"
        return when (tool) {
            "open_app" -> if (openApp(arg)) "ochildi" else "ilova topilmadi yoki ruxsat yo'q"
            "chrome_search" ->
                if (openUrl("https://www.google.com/search?q=" + URLEncoder.encode(arg, "UTF-8"), true)) "ochildi" else "xato"
            "open_url" -> if (arg.startsWith("http") && openUrl(arg, false)) "ochildi" else "xato"
            "type_send" -> {
                if (acc == null) noA11y else {
                    val pkg = acc.currentPackage()
                    if (hasWord(pkg, MESSENGER_WORDS) && !confirm("Ghost yubormoqchi ($pkg):\n\n" + arg.take(300))) {
                        "foydalanuvchi yuborishni RAD ETDI"
                    } else if (acc.typeText(arg.take(500), true)) "yozildi va yuborildi" else "INPUT topilmadi"
                }
            }
            "type" ->
                if (acc == null) noA11y else if (acc.typeText(arg.take(500), false)) "yozildi" else "INPUT topilmadi"
            "tap" -> {
                if (acc == null) noA11y else {
                    val idx = arg.toIntOrNull()
                    val label = if (idx != null) acc.labelAt(idx) else arg
                    val pkg = acc.currentPackage()
                    val isSend = sendWords.any { label.lowercase().contains(it) }
                    if (isSend && hasWord(pkg, MESSENGER_WORDS) && !confirm("Xabar yuborilsinmi? ($pkg)")) {
                        "foydalanuvchi RAD ETDI"
                    } else {
                        val ok = if (idx != null) acc.tapIndex(idx) else acc.tapText(arg)
                        if (ok) "bosildi" else "topilmadi"
                    }
                }
            }
            "scroll" -> if (acc == null) noA11y else if (acc.scroll(arg != "up")) "surildi" else "surib bo'lmadi"
            "back" -> if (acc == null) noA11y else { acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); "orqaga" }
            "home" -> if (acc == null) noA11y else { acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME); "bosh ekran" }
            "wait" -> {
                val sec = (arg.toLongOrNull() ?: 3L).coerceIn(1L, 15L)
                delay(sec * 1000L)
                "kutildi"
            }
            "wait_reply" -> {
                if (acc == null) noA11y else {
                    val max = (arg.toLongOrNull() ?: 30L).coerceIn(5L, 60L) * 1000L
                    var last = acc.fingerprint()
                    var changed = false
                    var same = 0
                    var waited = 0L
                    while (waited < max) {
                        delay(2000)
                        waited += 2000
                        val cur = acc.fingerprint()
                        if (cur != last) {
                            changed = true
                            same = 0
                            last = cur
                        } else if (changed || waited >= 14000) {
                            same++
                            if (same >= 2) break
                        }
                    }
                    val reply = acc.readReply()
                    if (reply.isBlank()) "javob matni topilmadi" else "javob: $reply"
                }
            }
            "look" -> "keyingi qadamda skrinshot beriladi"
            else -> "noma'lum vosita"
        }
    }

    private fun openApp(name: String): Boolean {
        if (name.isBlank()) return false
        val apps = launchableApps(ctx)
        val hit = apps.firstOrNull { it.first.equals(name, true) }
            ?: apps.firstOrNull { it.first.contains(name, true) }
            ?: return false
        val key = hit.first + " " + hit.second
        if (hasWord(key, BANK_WORDS)) return false
        if (hasWord(hit.second, listOf("com.android.settings", "packageinstaller"))) return false
        if (!userInitiated && hasWord(key, MESSENGER_WORDS)) return false
        val i = ctx.packageManager.getLaunchIntentForPackage(hit.second) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { ctx.startActivity(i); true } catch (e: Exception) { false }
    }

    private fun openUrl(url: String, chrome: Boolean): Boolean {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (chrome && ctx.packageManager.getLaunchIntentForPackage("com.android.chrome") != null) {
            i.setPackage("com.android.chrome")
        }
        return try { ctx.startActivity(i); true } catch (e: Exception) { false }
    }
}

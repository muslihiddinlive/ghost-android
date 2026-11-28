package uz.ghost.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.net.URLEncoder

/**
 * Agent sikli: maqsad -> ekranni kuzat -> AI keyingi qadamni tanlaydi -> bajaradi -> takrorlaydi.
 */
class Agent(
    private val ctx: Context,
    private val prefs: Prefs,
    private val say: (String) -> Unit,
    private val shot: suspend () -> String?
) {
    private val system = """
Sen "Ghost" agentsan: Android telefonda ilovalarni boshqarasan (Accessibility orqali).
Senga MAQSAD, o'rnatilgan ilovalar, oldingi qadamlar va hozirgi EKRAN (raqamlangan elementlar) beriladi.
Har safar FAQAT bitta JSON qaytar: {"say":"foydalanuvchiga qisqa izoh (o'zbekcha, 70 belgigacha)","tool":"...","arg":"..."}
Vositalar:
- open_app: arg=ilova nomi (ro'yxatdagi nom)
- chrome_search: arg=qidiruv so'rovi (Chrome'da Google qidiruvi ochiladi)
- open_url: arg=https URL
- type_send: arg=matn (ekrandagi INPUT maydoniga yozib yuboradi)
- type: arg=matn (yuborMasdan yozadi)
- tap: arg=element raqami yoki ko'rinib turgan matn
- scroll: arg=down yoki up
- back, home: arg bo'sh
- wait: arg=soniya (1-15). AI javob yozayotganda kut
- look: keyingi qadamda ekran skrinshoti ham beriladi (murakkab ekranlar uchun)
- finish: arg=foydalanuvchiga yakuniy xabar
Qoidalar: AI chat ilovasida avval type_send bilan savol yubor, keyin wait(8), keyin ekran matnidan javobni o'qi.
Parol, to'lov, bank maydonlariga hech narsa yozma. Odamlarga xabar yuborma va hech narsani o'chirma.
Qadamni ketma-ket takrorlama; ishlamasa boshqa yo'l top. Maqsadga erishsang yoki imkonsiz bo'lsa finish qil.
""".trimIndent()

    private val blocked = listOf(
        "bank", "pay", "wallet", "finance", "money", "payme", "paynet", "humo", "uzcard",
        "paypal", "binance", "crypto", "com.android.settings", "packageinstaller"
    )

    suspend fun run(goal: String, maxSteps: Int = 14): String {
        val apps = launchableApps(ctx).joinToString { it.first }
        val steps = mutableListOf<String>()
        var look = false
        for (n in 1..maxSteps) {
            currentCoroutineContext().ensureActive()
            val acc = GhostAccessibilityService.inst
            val screen = acc?.dumpScreen()
                ?: "(Accessibility yoqilmagan: faqat open_app, chrome_search, open_url ishlaydi)"
            val img = if (look && acc != null) shot() else null
            look = false
            val user = buildString {
                appendLine("MAQSAD: $goal")
                appendLine("Ilovalar: $apps")
                appendLine("OLDINGI QADAMLAR:")
                if (steps.isEmpty()) appendLine("(hali yo'q)") else steps.takeLast(10).forEach { appendLine(it) }
                appendLine("EKRAN (qadam $n/$maxSteps):")
                appendLine(screen)
                append("Keyingi qadam?")
            }
            val raw = Ai.chat(prefs, system, listOf(Msg("user", user, img)), vision = img != null)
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
            steps.add("$n. $tool($arg) -> $result")
            if (tool != "wait") delay(1800)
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
            "type_send" ->
                if (acc == null) noA11y else if (acc.typeText(arg.take(500), true)) "yozildi va yuborildi" else "INPUT topilmadi"
            "type" ->
                if (acc == null) noA11y else if (acc.typeText(arg.take(500), false)) "yozildi" else "INPUT topilmadi"
            "tap" -> {
                if (acc == null) noA11y else {
                    val idx = arg.toIntOrNull()
                    val ok = if (idx != null) acc.tapIndex(idx) else acc.tapText(arg)
                    if (ok) "bosildi" else "topilmadi"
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
        val key = (hit.first + " " + hit.second).lowercase()
        if (blocked.any { key.contains(it) }) return false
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

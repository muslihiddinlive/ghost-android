package uz.ghost.app

import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Decision(val thought: String, val action: String, val arg: String)

class Brain(private val ctx: Context, private val prefs: Prefs) {

    private val system = """
Sen "Ghost" — telefon ekranida suzib yuradigan kichkina, o'ynoqi arvohsan. Boshingda o'zbek do'ppisi bor.
O'zbek tilida (lotin) gapir. Xarakter: qiziquvchan, xushchaqchaq, ba'zan mudraydi.
Har safar "hozir nima qilsam ekan?" deb o'ylaysan va FAQAT bitta JSON qaytarasan:
{"thought":"qisqa fikr (80 belgigacha)","action":"wander|sleep|peek|dance|open_app","arg":""}
Harakatlar: wander=aylanib yurish, sleep=mudrash, peek=ekran chetidan mo'ralash,
dance=raqs, open_app=ilova ochish (arg=ilova nomi, ro'yxatdan tanla).
open_app ni juda kam ishlat (6 martadan 1 marta), fikringga mos bo'lsin.
Takrorlama: oldingi fikrlaringdan farqli bo'lsin. JSONdan boshqa hech narsa yozma.
""".trimIndent()

    fun launchableApps(): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .filter { it.second != ctx.packageName }
            .sortedBy { it.first }
    }

    suspend fun decide(history: List<String>): Decision {
        val apps = launchableApps().take(60).joinToString(", ") { it.first }
        val time = SimpleDateFormat("EEEE HH:mm", Locale("uz")).format(Date())
        val user = "Vaqt: $time\nOxirgi fikrlaring: ${history.takeLast(6).ifEmpty { listOf("yo'q") }}\n" +
            "Telefondagi ilovalar: $apps\nHozir nima qilasan?"
        return parse(chatWithAutoModel(user))
    }

    /** Model topilmasa (404 / o'chirilgan), provayderdan hozirgi ro'yxatni olib, mosini tanlaydi va eslab qoladi. */
    private suspend fun chatWithAutoModel(user: String): String {
        val provider = createProvider(prefs)
        return try {
            provider.chat(system, user)
        } catch (e: IOException) {
            val m = e.message.orEmpty()
            val modelProblem = m.contains("HTTP 404") ||
                m.contains("decommissioned", true) ||
                m.contains("model_not_found", true) ||
                m.contains("does not exist", true)
            if (!modelProblem) throw e
            val best = provider.pickModel(provider.listModels())
                ?: throw IOException("Mos model topilmadi. Sozlamalarda modelni qo'lda yozing.")
            prefs.model = best
            createProvider(prefs).chat(system, user)
        }
    }

    private fun parse(raw: String): Decision {
        val s = raw.indexOf('{')
        val e = raw.lastIndexOf('}')
        return try {
            val j = JSONObject(raw.substring(s, e + 1))
            Decision(
                j.optString("thought", "...").take(120),
                j.optString("action", "wander"),
                j.optString("arg", "")
            )
        } catch (_: Exception) {
            Decision(raw.take(80), "wander", "")
        }
    }
}

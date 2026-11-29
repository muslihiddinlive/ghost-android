package uz.ghost.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/**
 * Arvohning "ko'zi va qo'li": ekranni o'qiydi, bosadi, yozadi, skrinshot oladi.
 * Parol maydonlari o'qilmaydi va yozilmaydi.
 */
class GhostAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var inst: GhostAccessibilityService? = null
    }

    private var nodes: List<AccessibilityNodeInfo> = emptyList()

    override fun onServiceConnected() { super.onServiceConnected(); inst = this }
    override fun onUnbind(intent: Intent?): Boolean { inst = null; return super.onUnbind(intent) }
    override fun onDestroy() { inst = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    /** Foydalanuvchi ko'rib turgan ilova oynasi (arvohning o'z oynalarini hisobga olmaydi). */
    private fun targetRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && active.packageName?.toString() != packageName) return active
        for (w in windows) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val r = w.root ?: continue
            if (r.packageName?.toString() != packageName) return r
        }
        return active
    }

    private fun findFirst(n: AccessibilityNodeInfo?, pred: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (n == null) return null
        if (pred(n)) return n
        for (i in 0 until n.childCount) {
            val r = findFirst(n.getChild(i), pred)
            if (r != null) return r
        }
        return null
    }

    fun currentPackage(): String = targetRoot()?.packageName?.toString() ?: ""

    /**
     * Ekranni matn ko'rinishida qaytaradi; muhim elementlar raqamlanadi.
     * Uzun bo'lsa, boshidan bir qismi va OXIRGI qismi saqlanadi (chatlarda yangi xabarlar pastda).
     */
    fun dumpScreen(maxChars: Int = 2800): String {
        val root = targetRoot() ?: return "(ekran o'qilmadi)"
        val list = mutableListOf<AccessibilityNodeInfo>()
        val lines = mutableListOf<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || list.size > 300 || depth > 40) return
            if (n.isVisibleToUser && !n.isPassword) {
                val txt = (n.text ?: n.contentDescription)?.toString()?.replace('\n', ' ')?.take(500)
                val interesting = n.isClickable || n.isEditable || n.isScrollable || !txt.isNullOrBlank()
                if (interesting) {
                    val sb = StringBuilder()
                    sb.append('[').append(list.size).append("] ")
                    list.add(n)
                    if (n.isEditable) sb.append("INPUT ") else if (n.isClickable) sb.append("BTN ")
                    if (n.isScrollable) sb.append("SCROLL ")
                    if (!txt.isNullOrBlank()) sb.append(txt)
                    lines.add(sb.toString())
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        nodes = list
        var body = lines.joinToString("\n")
        if (body.length > maxChars) {
            val keepHead = maxChars / 4
            body = body.take(keepHead) + "\n...\n" + body.takeLast(maxChars - keepHead)
        }
        return "Ilova: " + root.packageName + "\n" + body
    }

    /** Ekran o'zgarganini bilish uchun (AI javobi yozilib bo'lganini kutishda). */
    fun fingerprint(): Int = dumpScreen(100000).hashCode()

    fun labelAt(i: Int): String {
        val n = nodes.getOrNull(i) ?: return ""
        return (n.text ?: n.contentDescription)?.toString() ?: ""
    }

    /** Ekrandagi eng pastki (eng yangi) matnlar: odatda AI javobi yoki oxirgi xabarlar. */
    fun readReply(maxChars: Int = 1800): String {
        val root = targetRoot() ?: return ""
        val items = mutableListOf<Pair<Int, String>>()
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 40) return
            if (n.isVisibleToUser && !n.isPassword && !n.isEditable && n.childCount == 0) {
                val t = (n.text ?: n.contentDescription)?.toString()?.trim()
                if (!t.isNullOrEmpty() && !(n.isClickable && t.length < 15)) {
                    val r = Rect()
                    n.getBoundsInScreen(r)
                    items.add(Pair(r.top, t))
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), d + 1)
        }
        walk(root, 0)
        items.sortBy { it.first }
        val sb = StringBuilder()
        for (p in items.asReversed()) {
            if (sb.length + p.second.length > maxChars) break
            sb.insert(0, p.second + " ")
        }
        return sb.toString().trim()
    }

    private fun clickNode(n: AccessibilityNodeInfo): Boolean {
        var c: AccessibilityNodeInfo? = n
        var d = 0
        while (c != null && d < 6) {
            if (c.isClickable) return c.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            c = c.parent
            d++
        }
        return false
    }

    fun tapIndex(i: Int): Boolean {
        val n = nodes.getOrNull(i) ?: return false
        return clickNode(n)
    }

    fun tapText(t: String): Boolean {
        val root = targetRoot() ?: return false
        val hit = root.findAccessibilityNodeInfosByText(t).firstOrNull { it.isVisibleToUser } ?: return false
        return clickNode(hit)
    }

    fun scroll(forward: Boolean): Boolean {
        val root = targetRoot() ?: return false
        val s = findFirst(root) { it.isScrollable && it.isVisibleToUser } ?: return false
        return s.performAction(
            if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        )
    }

    /** Ekrandagi yozish maydoniga matn yozadi; submit bo'lsa yuboradi. */
    suspend fun typeText(text: String, submit: Boolean): Boolean {
        val root = targetRoot() ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val target = (if (focused != null && focused.isEditable) focused else null)
            ?: findFirst(root) { it.isEditable && it.isVisibleToUser }
            ?: return false
        if (target.isPassword) return false
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (ok && submit) {
            delay(600)
            val fresh = targetRoot()
            val sent = if (fresh != null) clickSend(fresh) else false
            if (!sent && Build.VERSION.SDK_INT >= 30) {
                target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
        }
        return ok
    }

    private fun clickSend(root: AccessibilityNodeInfo): Boolean {
        val words = listOf("send", "yubor", "\u043e\u0442\u043f\u0440\u0430\u0432", "jo'nat", "submit")
        val n = findFirst(root) { x ->
            val label = (x.contentDescription ?: x.text)?.toString()?.lowercase()
            x.isVisibleToUser && !x.isEditable && label != null && label.length <= 24 &&
                words.any { label.contains(it) }
        } ?: return false
        return clickNode(n)
    }

    /** Skrinshot (Android 11+): JPEG base64, uzun tomoni 1024 px gacha. */
    suspend fun screenshotB64(): String? = suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT < 30) {
            cont.resume(null)
        } else {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    try {
                        val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        result.hardwareBuffer.close()
                        if (bmp == null) { cont.resume(null); return }
                        val sc = min(1f, 1024f / max(bmp.width, bmp.height).toFloat())
                        val small = Bitmap.createScaledBitmap(
                            bmp, (bmp.width * sc).toInt(), (bmp.height * sc).toInt(), true
                        )
                        val out = ByteArrayOutputStream()
                        small.compress(Bitmap.CompressFormat.JPEG, 70, out)
                        cont.resume(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                    } catch (e: Exception) {
                        cont.resume(null)
                    }
                }

                override fun onFailure(errorCode: Int) {
                    cont.resume(null)
                }
            })
        }
    }
}

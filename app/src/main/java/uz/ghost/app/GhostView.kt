package uz.ghost.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/**
 * Burchakli (low-poly) arvoh, boshida Chust do'ppisi.
 * Hamma koordinatalar 166x218 "dizayn" fazosida, canvas.scale bilan moslanadi.
 */
class GhostView(context: Context) : View(context) {

    enum class Mood { IDLE, SLEEP, DANCE }

    var mood: Mood = Mood.IDLE
    private var t = 0f
    private val d = resources.displayMetrics.density

    private fun fill(c: Long) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.toInt() }
    private fun stroke(c: Long, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = c.toInt(); style = Paint.Style.STROKE; strokeWidth = w
        strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
    }

    private val pBody = fill(0xFFE9E9F6)
    private val pShadow = fill(0xFF555A6B)
    private val pEye = fill(0xFF05060A)
    private val pEyeLine = stroke(0xFF05060A, 3.2f)
    private val pFront = fill(0xFF171A22)
    private val pSide = fill(0xFF0E1015)
    private val pWhite = fill(0xFFF5F5FA)
    private val pPipe = stroke(0xFFF5F5FA, 1.5f)
    private val pZ = fill(0xFFB8C7FF).apply { textSize = 18f; isFakeBoldText = true }
    private val path = Path()

    private val anim = ValueAnimator.ofFloat(0f, (2 * PI).toFloat()).apply {
        duration = 2400
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension((100 * d).toInt(), (132 * d).toInt())

    private fun poly(vararg p: Float): Path {
        path.reset()
        path.moveTo(p[0], p[1])
        var i = 2
        while (i < p.size) { path.lineTo(p[i], p[i + 1]); i += 2 }
        path.close()
        return path
    }

    private fun almond(c: Canvas, cx: Float, cy: Float, k: Float, hh: Float, rot: Float, p: Paint) {
        c.save()
        c.rotate(rot, cx, cy)
        path.reset()
        path.moveTo(cx, cy - hh)
        path.quadTo(cx + k, cy, cx, cy + hh)
        path.quadTo(cx - k, cy, cx, cy - hh)
        path.close()
        c.drawPath(path, p)
        c.restore()
    }

    override fun onDraw(c: Canvas) {
        val s = min(width / 166f, height / 218f)
        val ox = (width - 166f * s) / 2f
        val oy = (height - 218f * s) / 2f

        c.save()
        c.translate(ox, oy)
        c.scale(s, s)
        c.translate(-100f, -44f)

        val dance = mood == Mood.DANCE
        val bob = if (dance) -abs(sin(t * 3)) * 9f else sin(t) * 4f
        c.translate(0f, bob)
        if (dance) c.rotate(sin(t * 3) * 9f, 188f, 150f)

        fun w(i: Int) = sin(t * 2 + i) * 3f
        val tail = sin(t) * 3f

        // tana (zig-zag tagi jonli to'lqinlanadi)
        path.reset()
        path.moveTo(162f, 78f); path.lineTo(222f, 78f); path.lineTo(255f, 119f)
        path.lineTo(255f, 196f); path.lineTo(234f, 228f + w(0))
        path.lineTo(217f, 202f + w(1) * 0.5f); path.lineTo(198f, 230f + w(2))
        path.lineTo(182f, 204f + w(3) * 0.5f); path.lineTo(160f, 228f + w(4))
        path.lineTo(149f, 202f + w(5) * 0.5f); path.lineTo(101f + tail, 251f + w(6))
        path.lineTo(120f, 190f); path.lineTo(121f, 119f); path.close()
        val body = Path(path)
        c.save(); c.translate(10f, 9f); c.drawPath(body, pShadow); c.restore()
        c.drawPath(body, pBody)

        // ko'zlar
        if (mood == Mood.SLEEP) {
            c.drawLine(143f, 150f, 183f, 161f, pEyeLine)
            c.drawLine(238f, 150f, 199f, 161f, pEyeLine)
            val ph = t / (2 * PI).toFloat()
            c.drawText("z", 244f, 82f - ph * 16f, pZ)
            c.drawText("Z", 252f, 64f - ph * 12f, pZ)
        } else {
            val blink = if (sin(t * 5) > 0.985f) 0.15f else 1f
            c.save(); c.scale(1f, blink, 0f, 153f)
            c.drawPath(poly(142f, 135f, 185f, 154f, 181f, 171f, 144f, 155f), pEye)
            c.drawPath(poly(239f, 134f, 198f, 155f, 202f, 171f, 238f, 155f), pEye)
            c.restore()
        }

        // Chust do'ppisi
        val dy = if (dance) sin(t * 6) * 1.5f else 0f
        c.save(); c.translate(0f, dy)
        c.drawPath(poly(162f, 48f, 174f, 48f, 162f, 94f, 148f, 94f), pSide)
        c.drawPath(poly(210f, 48f, 222f, 48f, 236f, 94f, 222f, 94f), pSide)
        c.drawPath(poly(174f, 48f, 210f, 48f, 222f, 94f, 162f, 94f), pFront)
        c.drawPath(poly(164f, 86f, 220f, 86f, 222f, 94f, 162f, 94f), pSide)

        path.reset()
        path.moveTo(148f, 94f); path.lineTo(162f, 48f); path.lineTo(222f, 48f)
        path.lineTo(236f, 94f); path.lineTo(148f, 94f)
        c.drawPath(path, pPipe)
        c.drawLine(174f, 48f, 162f, 94f, pPipe)
        c.drawLine(210f, 48f, 222f, 94f, pPipe)
        c.drawLine(164f, 86f, 220f, 86f, pPipe)

        // bodom naqshlar
        almond(c, 192f, 67f, 14f, 14f, 0f, pWhite)
        almond(c, 192f, 67f, 7f, 8f, 0f, pFront)
        c.drawCircle(192f, 67f, 1.6f, pWhite)
        almond(c, 177f, 72f, 5f, 7f, -22f, pWhite)
        almond(c, 207f, 72f, 5f, 7f, 22f, pWhite)
        almond(c, 162f, 70f, 3.5f, 7f, -8f, pWhite)
        almond(c, 222f, 70f, 3.5f, 7f, 8f, pWhite)
        var x = 168f
        while (x <= 216f) { c.drawCircle(x, 90.2f, 1.5f, pWhite); x += 8f }
        c.restore()

        c.restore()
    }
}

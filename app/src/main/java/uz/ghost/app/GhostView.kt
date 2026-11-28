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
 * Burchakli (low-poly) arvoh. Koordinatalar 166x206 "dizayn" fazosida,
 * canvas.scale bilan ekranga moslanadi.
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
        setMeasuredDimension((100 * d).toInt(), (124 * d).toInt())

    private fun poly(vararg p: Float): Path {
        path.reset()
        path.moveTo(p[0], p[1])
        var i = 2
        while (i < p.size) { path.lineTo(p[i], p[i + 1]); i += 2 }
        path.close()
        return path
    }

    override fun onDraw(c: Canvas) {
        val s = min(width / 166f, height / 206f)
        val ox = (width - 166f * s) / 2f
        val oy = (height - 206f * s) / 2f

        c.save()
        c.translate(ox, oy)
        c.scale(s, s)
        c.translate(-100f, -56f)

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
            c.drawText("z", 236f, 78f - ph * 14f, pZ)
            c.drawText("Z", 247f, 68f - ph * 10f, pZ)
        } else {
            val blink = if (sin(t * 5) > 0.985f) 0.15f else 1f
            c.save(); c.scale(1f, blink, 0f, 153f)
            c.drawPath(poly(142f, 135f, 185f, 154f, 181f, 171f, 144f, 155f), pEye)
            c.drawPath(poly(239f, 134f, 198f, 155f, 202f, 171f, 238f, 155f), pEye)
            c.restore()
        }

        c.restore()
    }
}

package uz.ghost.app

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class GhostOverlayService : Service() {

    companion object {
        @Volatile var running = false
        const val ACTION_STOP = "uz.ghost.app.STOP"
        private const val CHANNEL = "ghost"
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private lateinit var brain: Brain
    private lateinit var ghost: GhostView
    private lateinit var bubble: TextView
    private lateinit var lp: WindowManager.LayoutParams
    private lateinit var blp: WindowManager.LayoutParams

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var moveAnim: ValueAnimator? = null
    private var hideJob: Job? = null
    private var moodJob: Job? = null
    private var bubbleShown = false
    private var thinking = false
    private val history = ArrayDeque<String>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val gw get() = dp(100)
    private val gh get() = dp(132)
    private val sw get() = resources.displayMetrics.widthPixels
    private val sh get() = resources.displayMetrics.heightPixels

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        running = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = Prefs(this)
        brain = Brain(this, prefs)
        buildViews()
        startLoops()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        moveAnim?.cancel()
        if (::wm.isInitialized) {
            runCatching { wm.removeView(ghost) }
            runCatching { if (bubbleShown) wm.removeView(bubble) }
        }
        super.onDestroy()
    }

    // ---------- Foreground bildirishnoma ----------
    private fun startAsForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Ghost", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, GhostOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Ghost ishlayapti")
            .setContentText("Arvoh ekranda yuribdi")
            .setOngoing(true)
            .addAction(0, "To'xtatish", stop)
            .build()
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    // ---------- Oynalar ----------
    private fun overlayParams(touchable: Boolean) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun buildViews() {
        ghost = GhostView(this)
        lp = overlayParams(true).apply { x = sw / 2 - gw / 2; y = sh / 3 }

        bubble = TextView(this).apply {
            setTextColor(0xFF1B1F3B.toInt())
            textSize = 13f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            maxWidth = dp(230)
            background = GradientDrawable().apply {
                setColor(0xF5FFFFFF.toInt())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0x33000000)
            }
        }
        blp = overlayParams(false)

        var dx = 0f; var dy = 0f; var downX = 0f; var downY = 0f; var moved = false
        ghost.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    moveAnim?.cancel()
                    dx = lp.x - e.rawX; dy = lp.y - e.rawY
                    downX = e.rawX; downY = e.rawY; moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - downX) > dp(8) || abs(e.rawY - downY) > dp(8)) moved = true
                    if (moved) setPos((e.rawX + dx).toInt(), (e.rawY + dy).toInt())
                }
                MotionEvent.ACTION_UP -> if (!moved) scope.launch { think() }
            }
            true
        }
        wm.addView(ghost, lp)
    }

    private fun setPos(x: Int, y: Int) {
        lp.x = x.coerceIn(-gw / 2, sw - gw / 2)
        lp.y = y.coerceIn(dp(30), sh - gh - dp(60))
        runCatching { wm.updateViewLayout(ghost, lp) }
        positionBubble()
    }

    private fun positionBubble() {
        if (!bubbleShown) return
        bubble.measure(0, 0)
        val bw = bubble.measuredWidth
        val bh = bubble.measuredHeight
        blp.x = (lp.x + gw / 2 - bw / 2).coerceIn(0, maxOf(0, sw - bw))
        blp.y = (lp.y - bh - dp(2)).let { if (it < 0) lp.y + gh + dp(2) else it }
        runCatching { wm.updateViewLayout(bubble, blp) }
    }

    private fun say(text: String, ms: Long = 7000) {
        bubble.text = text
        if (!bubbleShown) {
            blp.x = 0; blp.y = 0
            wm.addView(bubble, blp)
            bubbleShown = true
        }
        positionBubble()
        hideJob?.cancel()
        hideJob = scope.launch {
            delay(ms)
            runCatching { wm.removeView(bubble) }
            bubbleShown = false
        }
    }

    // ---------- Harakat ----------
    private fun moveTo(tx: Int, ty: Int) {
        moveAnim?.cancel()
        val sx = lp.x; val sy = lp.y
        val dist = hypot((tx - sx).toFloat(), (ty - sy).toFloat())
        moveAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = (1800 + dist * 1.4f).toLong().coerceAtMost(6000)
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                setPos((sx + (tx - sx) * f).toInt(), (sy + (ty - sy) * f).toInt())
            }
            start()
        }
    }

    private fun wander() = moveTo(
        Random.nextInt(0, maxOf(1, sw - gw)),
        Random.nextInt(dp(80), maxOf(dp(81), sh - gh - dp(120)))
    )

    private fun setMood(m: GhostView.Mood, ms: Long) {
        ghost.mood = m
        moodJob?.cancel()
        moodJob = scope.launch { delay(ms); ghost.mood = GhostView.Mood.IDLE }
    }

    private fun apply(d: Decision) {
        say(d.thought)
        when (d.action) {
            "sleep" -> setMood(GhostView.Mood.SLEEP, 25_000)
            "dance" -> setMood(GhostView.Mood.DANCE, 7_000)
            "peek" -> moveTo(
                if (Random.nextBoolean()) -gw / 3 else sw - gw * 2 / 3,
                Random.nextInt(dp(120), maxOf(dp(121), sh - gh - dp(160)))
            )
            "open_app" -> openApp(d.arg)
            else -> wander()
        }
    }

    private fun openApp(name: String) {
        if (name.isBlank()) return
        val hit = brain.launchableApps()
            .firstOrNull { it.first.equals(name, true) }
            ?: brain.launchableApps().firstOrNull { it.first.contains(name, true) }
            ?: return
        scope.launch {
            delay(2500) // foydalanuvchi pufakchani o'qib ulgursin
            packageManager.getLaunchIntentForPackage(hit.second)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(it) }
            }
        }
    }

    // ---------- Miya sikli ----------
    private fun startLoops() {
        // Arzon, AI'siz "jonli" yurish
        scope.launch {
            while (isActive) {
                delay(Random.nextLong(7000, 15000))
                if (ghost.mood == GhostView.Mood.IDLE && moveAnim?.isRunning != true) wander()
            }
        }
        // AI qarorlari
        scope.launch {
            delay(2500)
            while (isActive) {
                think()
                delay(prefs.interval.coerceAtLeast(10) * 1000L)
            }
        }
    }

    private suspend fun think() {
        if (thinking) return
        thinking = true
        try {
            if (prefs.apiKey.isBlank()) {
                say("API kalit kiritilmagan. Ilovada sozlang")
                return
            }
            val d = brain.decide(history)
            history.addLast(d.thought)
            if (history.size > 12) history.removeFirst()
            apply(d)
        } catch (e: Exception) {
            say("Miyam ishlamadi: ${e.message?.take(70)}", 6000)
        } finally {
            thinking = false
        }
    }
}

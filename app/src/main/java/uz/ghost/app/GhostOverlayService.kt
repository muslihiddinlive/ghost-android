package uz.ghost.app

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class GhostOverlayService : Service() {

    companion object {
        @Volatile var running = false
        @Volatile var sleeping = false
        const val ACTION_STOP = "uz.ghost.app.STOP"
        const val ACTION_SLEEP = "uz.ghost.app.SLEEP"
        const val ACTION_WAKE = "uz.ghost.app.WAKE"
        const val ACTION_CANCEL = "uz.ghost.app.CANCEL"
        const val ACTION_UPDATE = "uz.ghost.app.UPDATE"
        private const val CH = "ghost"
        private const val CH_UPD = "ghost_update"
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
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
    private var taskJob: Job? = null
    private var bubbleShown = false
    private var thinking = false
    private var lastAutoTask = 0L
    private var lastCtxHash = 0
    private var contextBusy = false
    private val history = ArrayDeque<String>()

    // jonli yordamchi (chat) holati
    private var chatView: LinearLayout? = null
    private var chatList: LinearLayout? = null
    private var chatScroll: ScrollView? = null
    private val chatMsgs = mutableListOf<Msg>()
    private var chatBusy = false
    private var eyeOn = true

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val gw get() = dp(100)
    private val gh get() = dp(124)
    private val sw get() = resources.displayMetrics.widthPixels
    private val sh get() = resources.displayMetrics.heightPixels

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        running = true
        sleeping = false
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = Prefs(this)
        brain = Brain(this, prefs)
        buildViews()
        startLoops()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!running) return START_NOT_STICKY
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_SLEEP -> goToSleep()
            ACTION_WAKE -> wakeUp()
            ACTION_CANCEL -> cancelTask()
            ACTION_UPDATE -> doUpdate()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        sleeping = false
        scope.cancel()
        moveAnim?.cancel()
        if (::wm.isInitialized) {
            runCatching { wm.removeView(ghost) }
            runCatching { if (bubbleShown) wm.removeView(bubble) }
            chatView?.let { v -> runCatching { wm.removeView(v) } }
        }
        super.onDestroy()
    }

    // ---------- Foreground bildirishnoma ----------
    private fun startAsForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH, "Ghost", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_UPD, "Yangilanishlar", NotificationManager.IMPORTANCE_DEFAULT))
        val n: Notification = NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Ghost ishlayapti")
            .setContentText("Arvoh ekranda yuribdi")
            .setOngoing(true)
            .addAction(0, "Vazifani to'xtat", servicePi(ACTION_CANCEL))
            .addAction(0, "O'chirish", servicePi(ACTION_STOP))
            .build()
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    private fun servicePi(action: String): PendingIntent = PendingIntent.getService(
        this, action.hashCode(),
        Intent(this, GhostOverlayService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    // ---------- Oynalar ----------
    private fun overlayParams(touchable: Boolean) = WindowManager.LayoutParams(
        WRAP, WRAP,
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
            maxWidth = dp(250)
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
                MotionEvent.ACTION_UP -> if (!moved) onGhostTap()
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

    private fun hideBubble() {
        hideJob?.cancel()
        if (bubbleShown) {
            runCatching { wm.removeView(bubble) }
            bubbleShown = false
        }
    }

    private fun say(text: String, ms: Long = 7000) {
        if (chatView != null || text.isBlank()) return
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

    private fun goToSleep() {
        sleeping = true
        cancelTask()
        moodJob?.cancel()
        ghost.mood = GhostView.Mood.SLEEP
        say("Uxlayapman... zzz", 3000)
    }

    private fun wakeUp() {
        sleeping = false
        moodJob?.cancel()
        ghost.mood = GhostView.Mood.IDLE
        say("Uyg'ondim! Nima qilamiz?", 4000)
    }

    private fun onGhostTap() {
        when {
            sleeping -> wakeUp()
            taskJob?.isActive == true -> cancelTask()
            chatView != null -> closeChat()
            else -> openChat()
        }
    }

    // ---------- AI qarorlari ----------
    private fun perform(d: Decision, hasCtx: Boolean) {
        val ms = (6000L + d.thought.length * 60L).coerceAtMost(14000L)
        if (hasCtx) {
            // foydalanuvchining ishiga aralashmaymiz: faqat maslahat beramiz, joyidan qimirlamaymiz
            say(d.thought, ms)
            return
        }
        when (d.action) {
            "sleep" -> { say(d.thought, ms); setMood(GhostView.Mood.SLEEP, 25_000) }
            "dance" -> { say(d.thought, ms); setMood(GhostView.Mood.DANCE, 7_000) }
            "peek" -> {
                say(d.thought, ms)
                moveTo(
                    if (Random.nextBoolean()) -gw / 3 else sw - gw * 2 / 3,
                    Random.nextInt(dp(120), maxOf(dp(121), sh - gh - dp(160)))
                )
            }
            "task" -> {
                say(d.thought, ms)
                val allowed = prefs.autoTasks && unlocked() &&
                    System.currentTimeMillis() - lastAutoTask > 12 * 60_000L && d.arg.isNotBlank()
                if (allowed) {
                    lastAutoTask = System.currentTimeMillis()
                    scope.launch { delay(2500); startTask(d.arg) }
                } else wander()
            }
            else -> { say(d.thought, ms); wander() }
        }
    }

    private fun screenOn() = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
    private fun unlocked() = !(getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    /** Kontekst yordamchisi faqat oddiy ilovalarda ishlaydi: bank, messenjer, sozlamalar, bosh ekranda emas. */
    private fun contextAllowed(pkg: String): Boolean =
        pkg.isNotBlank() && pkg != packageName &&
            !hasWord(pkg, BANK_WORDS) && !hasWord(pkg, MESSENGER_WORDS) && !hasWord(pkg, SYSTEM_WORDS)

    private fun startLoops() {
        // Arzon, AI'siz "jonli" yurish
        scope.launch {
            while (isActive) {
                delay(Random.nextLong(7000, 15000))
                if (!sleeping && ghost.mood == GhostView.Mood.IDLE && moveAnim?.isRunning != true &&
                    taskJob?.isActive != true && chatView == null && !contextBusy) wander()
            }
        }
        // AI qarorlari
        scope.launch {
            delay(2500)
            while (isActive) {
                if (!sleeping && taskJob?.isActive != true && chatView == null && screenOn()) {
                    if (!maybeFirstMission()) think()
                }
                delay(prefs.interval.coerceAtLeast(10) * 1000L)
            }
        }
        // Yangilanishlarni tekshirish
        scope.launch {
            delay(20_000)
            while (isActive) {
                checkUpdate()
                delay(6 * 3600_000L)
            }
        }
    }

    /** Ilk ishga tushish: AI ilovalardan biriga kirib, ensasini qotirish. true = bu safar think() kerak emas. */
    private fun maybeFirstMission(): Boolean {
        if (prefs.firstRunDone || prefs.apiKey.isBlank()) return false
        if (GhostAccessibilityService.inst == null) {
            say("Menga ko'z kerak: ilovada 'Maxsus imkoniyatlar'ni yoqing. Keyin AI ilovalarning ensasini qotiraman!", 9000)
            return true
        }
        prefs.firstRunDone = true
        startTask(brain.firstMissionGoal(), 18)
        return true
    }

    private suspend fun think() {
        if (thinking) return
        thinking = true
        try {
            if (prefs.apiKey.isBlank()) {
                say("API kalit kiritilmagan. Ilovada sozlang")
                return
            }
            // Foydalanuvchi hozir nima qilayotganini ko'rish (faqat ruxsat etilgan ilovalarda)
            var app: String? = null
            var screen: String? = null
            val acc = GhostAccessibilityService.inst
            if (prefs.contextWatch && acc != null && unlocked()) {
                val pkg = acc.currentPackage()
                if (contextAllowed(pkg)) {
                    val t = acc.dumpScreen(1800)
                    val h = t.hashCode()
                    if (h != lastCtxHash) {
                        lastCtxHash = h
                        app = launchableApps(this).firstOrNull { it.second == pkg }?.first ?: pkg
                        screen = t
                    }
                }
            }
            contextBusy = screen != null
            val d = brain.decide(history, prefs.recentTasks(), app, screen)
            if (d.thought.isNotBlank()) {
                history.addLast(d.thought)
                if (history.size > 12) history.removeFirst()
            }
            perform(d, screen != null)
        } catch (e: Exception) {
            say("Miyam ishlamadi: ${e.message?.take(120)}", 7000)
        } finally {
            thinking = false
        }
    }

    // ---------- Vazifalar (agent) ----------
    private fun startTask(goal: String, steps: Int = 14, user: Boolean = false) {
        if (taskJob?.isActive == true) { say("Hozir boshqa ish bilan bandman", 3000); return }
        closeChat()
        moveTo(sw - gw, dp(48))
        prefs.addTask(goal)
        taskJob = scope.launch {
            say("Boshladim: " + goal.take(70), 4000)
            val result = try {
                Agent(
                    applicationContext, prefs,
                    { t -> say(t, 6000) },
                    { lookClean() },
                    { q -> confirmUi(q) },
                    user
                ).run(goal, steps)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Xato: " + e.message?.take(120)
            }
            say(result, 12000)
            chatMsgs.add(Msg("assistant", "[Vazifa natijasi] $result"))
        }
    }

    private fun cancelTask() {
        if (taskJob?.isActive == true) {
            taskJob?.cancel()
            say("To'xtatdim", 3000)
        }
    }

    /** Xabar yuborishdan oldin foydalanuvchidan tasdiq so'raydi (Ha / Yo'q). */
    private suspend fun confirmUi(text: String): Boolean {
        val done = CompletableDeferred<Boolean>()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(14), dp(16), dp(12))
        box.background = GradientDrawable().apply {
            setColor(0xF51A1D2E.toInt())
            cornerRadius = dp(18).toFloat()
        }
        val msg = TextView(this)
        msg.text = text
        msg.setTextColor(Color.WHITE)
        msg.textSize = 14f
        box.addView(msg)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.END
        fun btn(label: String, color: Int, value: Boolean): TextView {
            val b = TextView(this)
            b.text = label
            b.setTextColor(Color.WHITE)
            b.textSize = 15f
            b.setPadding(dp(16), dp(10), dp(16), dp(10))
            b.background = GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(12).toFloat()
            }
            b.setOnClickListener { done.complete(value) }
            val p = LinearLayout.LayoutParams(WRAP, WRAP)
            p.leftMargin = dp(10)
            p.topMargin = dp(12)
            row.addView(b, p)
            return b
        }
        btn("Yo'q", 0xFF8A3B3B.toInt(), false)
        btn("Ha, yubor", 0xFF2F7D4F.toInt(), true)
        box.addView(row)
        val p = WindowManager.LayoutParams(
            sw - dp(40), WRAP,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.CENTER
        wm.addView(box, p)
        try {
            return withTimeoutOrNull(60_000L) { done.await() } ?: false
        } finally {
            runCatching { wm.removeView(box) }
        }
    }

    /**
     * Arvoh va oynalarini yashirib, toza skrinshot oladi va rejimga qarab tayyorlaydi:
     * auto = rasm (b64) + OCR (zaxira), vision = faqat rasm, ocr = faqat telefonda o'qilgan matn.
     */
    private suspend fun lookClean(): ShotResult {
        val acc = GhostAccessibilityService.inst ?: return ShotResult(null, null)
        val views: List<View> = listOfNotNull<View>(ghost, if (bubbleShown) bubble else null, chatView)
        views.forEach { it.visibility = View.INVISIBLE }
        delay(250)
        val bmp = try {
            acc.screenshotBitmap()
        } finally {
            views.forEach { it.visibility = View.VISIBLE }
        }
        if (bmp == null) return ShotResult(null, null)
        val mode = prefs.shotMode
        val b64 = if (mode != "ocr") Shots.toB64(bmp) else null
        val ocr = if (mode != "vision") Ocr.read(bmp) else null
        return ShotResult(b64, ocr)
    }

    // ---------- Jonli yordamchi (chat) ----------
    private fun addMsg(text: String, user: Boolean): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.setTextColor(Color.WHITE)
        tv.textSize = 14f
        tv.setPadding(dp(10), dp(6), dp(10), dp(6))
        tv.background = GradientDrawable().apply {
            setColor(if (user) 0xFF3B4A8C.toInt() else 0xFF2A2E45.toInt())
            cornerRadius = dp(12).toFloat()
        }
        val params = LinearLayout.LayoutParams(WRAP, WRAP)
        params.topMargin = dp(4)
        params.gravity = if (user) Gravity.END else Gravity.START
        chatList?.addView(tv, params)
        chatScroll?.post { chatScroll?.fullScroll(View.FOCUS_DOWN) }
        return tv
    }

    private fun openChat() {
        if (chatView != null) return
        hideBubble()

        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(dp(10), dp(8), dp(10), dp(8))
        panel.background = GradientDrawable().apply {
            setColor(0xF01A1D2E.toInt())
            cornerRadius = dp(18).toFloat()
        }

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val title = TextView(this)
        title.text = "Ghost"
        title.setTextColor(Color.WHITE)
        title.textSize = 15f
        title.setTypeface(title.typeface, Typeface.BOLD)
        head.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
        val close = TextView(this)
        close.text = "✕"
        close.setTextColor(Color.WHITE)
        close.textSize = 18f
        close.setPadding(dp(12), dp(4), dp(4), dp(4))
        close.setOnClickListener { closeChat() }
        head.addView(close)
        panel.addView(head)

        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(this)
        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(MATCH, dp(200)))
        chatList = list
        chatScroll = scroll

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val eye = TextView(this)
        eye.text = "👁"
        eye.textSize = 20f
        eye.setPadding(dp(4), dp(6), dp(10), dp(6))
        eye.alpha = if (eyeOn) 1f else 0.35f
        eye.setOnClickListener {
            eyeOn = !eyeOn
            eye.alpha = if (eyeOn) 1f else 0.35f
        }
        row.addView(eye)
        val input = EditText(this)
        input.hint = "Arvohga yozing..."
        input.setHintTextColor(0x99FFFFFF.toInt())
        input.setTextColor(Color.WHITE)
        input.textSize = 15f
        input.maxLines = 4
        input.setBackgroundColor(0x22FFFFFF)
        input.setPadding(dp(10), dp(8), dp(10), dp(8))
        row.addView(input, LinearLayout.LayoutParams(0, WRAP, 1f))
        val send = TextView(this)
        send.text = "➤"
        send.textSize = 22f
        send.setTextColor(0xFF8FB0FF.toInt())
        send.setPadding(dp(12), dp(6), dp(6), dp(6))
        row.addView(send)
        panel.addView(row)

        fun doSend() {
            val t = input.text.toString().trim()
            if (t.isNotEmpty()) {
                input.setText("")
                sendChat(t)
            }
        }
        send.setOnClickListener { doSend() }
        input.setOnKeyListener { _, code, ev ->
            if (code == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) {
                closeChat()
                true
            } else false
        }

        val cp = WindowManager.LayoutParams(
            sw - dp(16), WRAP,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        cp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        cp.y = dp(8)
        cp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        wm.addView(panel, cp)
        chatView = panel

        if (chatMsgs.isEmpty()) addMsg("Salom! Men Ghost. Savol bering yoki \"Chrome'da ob-havoni qidir\" kabi buyruq yozing.", false)
        else chatMsgs.takeLast(6).forEach { addMsg(it.text, it.role == "user") }

        input.requestFocus()
        input.postDelayed({
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 250)
    }

    private fun closeChat() {
        chatView?.let { v -> runCatching { wm.removeView(v) } }
        chatView = null
        chatList = null
        chatScroll = null
    }

    private fun sendChat(text: String) {
        if (chatBusy) return
        chatBusy = true
        addMsg(text, true)
        chatMsgs.add(Msg("user", text))
        scope.launch {
            val tv = addMsg("...", false)
            try {
                if (prefs.apiKey.isBlank()) throw IllegalStateException("API kalit kiritilmagan")
                val acc = GhostAccessibilityService.inst
                val screen = acc?.dumpScreen(3000)
                val shot = if (eyeOn && acc != null) lookClean() else null
                val r = brain.chat(chatMsgs.takeLast(12), screen, shot)
                tv.text = if (r.note.isNotEmpty()) r.reply + "\n\n(" + r.note + ")" else r.reply
                chatMsgs.add(Msg("assistant", r.reply))
                if (r.task.isNotBlank()) startTask(r.task, 18, true)
            } catch (e: Exception) {
                tv.text = "Xato: " + e.message?.take(220)
            } finally {
                chatBusy = false
            }
        }
    }

    // ---------- Yangilanishlar ----------
    private suspend fun checkUpdate() {
        try {
            val u = Updater.latest() ?: return
            if (u.build > Updater.currentBuild(this) && prefs.lastNotifiedBuild < u.build) {
                prefs.lastNotifiedBuild = u.build
                val n = NotificationCompat.Builder(this, CH_UPD)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Ghost yangilanishi bor")
                    .setContentText("Yangi versiya (build ${u.build}). Yangilash uchun bosing.")
                    .setAutoCancel(true)
                    .setContentIntent(servicePi(ACTION_UPDATE))
                    .addAction(0, "Yangilash", servicePi(ACTION_UPDATE))
                    .build()
                (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(2, n)
                say("Yangilanish chiqdi (build ${u.build})! Bildirishnomadan yangilang.", 10000)
            }
        } catch (_: Exception) {
        }
    }

    private fun doUpdate() {
        scope.launch {
            try {
                val u = Updater.latest()
                if (u == null) { say("Yangilanish topilmadi"); return@launch }
                if (u.build <= Updater.currentBuild(applicationContext)) {
                    say("Eng yangi versiya o'rnatilgan"); return@launch
                }
                if (!Updater.canInstall(applicationContext)) {
                    say("Avval 'noma'lum ilovalarni o'rnatish' ruxsatini bering", 9000)
                    startActivity(Updater.unknownSourcesIntent(applicationContext))
                    return@launch
                }
                say("Yangilanishni yuklayapman...", 20000)
                val f = Updater.download(applicationContext, u)
                say("Tayyor! O'rnatish oynasida 'Yangilash'ni bosing", 8000)
                Updater.install(applicationContext, f)
            } catch (e: Exception) {
                say("Yangilab bo'lmadi: " + e.message?.take(60))
            }
        }
    }
}

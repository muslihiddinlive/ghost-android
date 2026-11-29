package uz.ghost.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var tick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { SettingsScreen(tick) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        tick++
    }
}

private fun a11yEnabledInSettings(ctx: Context): Boolean {
    val s = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?: return false
    return s.split(':').any { it.contains(ctx.packageName) && it.contains("GhostAccessibilityService") }
}

private fun appDetails(ctx: Context) {
    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
}

@Composable
private fun SettingsScreen(tick: Int) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()

    var provider by remember { mutableStateOf(prefs.provider) }
    var keysText by remember { mutableStateOf(prefs.allKeysText()) }
    var model by remember(provider) { mutableStateOf(prefs.modelOf(provider)) }
    var baseUrl by remember { mutableStateOf(prefs.baseUrl) }
    var interval by remember { mutableFloatStateOf(prefs.interval.toFloat()) }
    var autoTasks by remember { mutableStateOf(prefs.autoTasks) }
    var ctxWatch by remember { mutableStateOf(prefs.contextWatch) }
    var fallback by remember { mutableStateOf(prefs.fallback) }
    var saved by remember { mutableStateOf(false) }

    var poll by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); poll++ } }
    val overlayOk = remember(tick, poll) { Settings.canDrawOverlays(ctx) }
    val a11yOk = remember(tick, poll) { GhostAccessibilityService.inst != null }
    val a11yEnabled = remember(tick, poll) { a11yEnabledInSettings(ctx) }
    val notifOk = remember(tick, poll) { NotificationManagerCompat.from(ctx).areNotificationsEnabled() }
    val installOk = remember(tick, poll) { Updater.canInstall(ctx) }
    val running = remember(tick, poll) { GhostOverlayService.running }
    val sleeping = remember(tick, poll) { GhostOverlayService.sleeping }

    val cur = remember { Updater.currentBuild(ctx) }
    var upd by remember { mutableStateOf<UpdateInfo?>(null) }
    var updMsg by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { try { upd = Updater.latest() } catch (_: Exception) { } }

    val parsed = prefs.parseKeys(keysText)
    val nGroq = parsed.count { prefs.classify(it) == "groq" }
    val nGemini = parsed.count { prefs.classify(it) == "gemini" }
    val nOther = parsed.count { prefs.classify(it) == "custom" }

    val diag = remember(tick, poll) {
        buildString {
            appendLine("build $cur, Android ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("overlay=$overlayOk, a11yYoqilgan=$a11yEnabled, a11yUlangan=$a11yOk, bildirishnoma=$notifOk")
            appendLine("arvoh ishlayapti=$running, uxlayapti=$sleeping")
            appendLine("kalitlar: groq=${prefs.keys("groq").size}, gemini=${prefs.keys("gemini").size}, boshqa=${prefs.keys("custom").size}")
            appendLine("jarayon yoshi: ${(System.currentTimeMillis() - GhostApp.startedAt) / 1000} soniya")
            val f = GhostApp.crashFile(ctx)
            if (f.exists()) {
                appendLine("OXIRGI QULASH:")
                appendLine(f.readText().take(1500))
            } else appendLine("qulash yozuvi: yo'q")
        }
    }

    fun save() {
        prefs.setAllKeys(keysText)
        keysText = prefs.allKeysText()
        prefs.provider = provider
        prefs.setModelOf(provider, model)
        prefs.baseUrl = baseUrl
        prefs.interval = interval.toInt()
        prefs.autoTasks = autoTasks
        prefs.contextWatch = ctxWatch
        prefs.fallback = fallback
        saved = true
    }

    fun svc(action: String) = Intent(ctx, GhostOverlayService::class.java).setAction(action)

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Ghost", style = MaterialTheme.typography.headlineMedium)
        Text(
            when {
                !running -> "Arvoh o'chiq"
                sleeping -> "Arvoh uxlayapti"
                else -> "Arvoh uyg'oq"
            } + "  ·  build $cur",
            style = MaterialTheme.typography.bodyMedium
        )

        // --- Boshqaruv ---
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    save()
                    if (!GhostOverlayService.running) {
                        ContextCompat.startForegroundService(ctx, svc(GhostOverlayService.ACTION_WAKE))
                    } else ctx.startService(svc(GhostOverlayService.ACTION_WAKE))
                },
                enabled = overlayOk,
                modifier = Modifier.weight(1f)
            ) { Text("Uyg'otish") }
            OutlinedButton(
                onClick = { ctx.startService(svc(GhostOverlayService.ACTION_SLEEP)) },
                enabled = running && !sleeping,
                modifier = Modifier.weight(1f)
            ) { Text("Uxlatish") }
            OutlinedButton(
                onClick = { ctx.startService(svc(GhostOverlayService.ACTION_STOP)) },
                enabled = running,
                modifier = Modifier.weight(1f)
            ) { Text("O'chirish") }
        }

        // --- Yangilanish ---
        val u = upd
        if (u != null && u.build > cur) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Yangilanish bor: build ${u.build}", style = MaterialTheme.typography.titleSmall)
                    Button(onClick = {
                        scope.launch {
                            if (!Updater.canInstall(ctx)) {
                                updMsg = "Avval 'noma'lum ilovalarni o'rnatish' ruxsatini bering"
                                ctx.startActivity(Updater.unknownSourcesIntent(ctx))
                                return@launch
                            }
                            updMsg = "Yuklanmoqda..."
                            try {
                                val f = Updater.download(ctx, u)
                                updMsg = "O'rnatish oynasi ochilmoqda"
                                Updater.install(ctx, f)
                            } catch (e: Exception) {
                                updMsg = "Xato: " + e.message
                            }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Yangilash") }
                    if (updMsg.isNotEmpty()) Text(updMsg, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        HorizontalDivider()
        Text("AI provayder va kalitlar", style = MaterialTheme.typography.titleSmall)
        Text("Asosiy provayder:", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("groq" to "Groq", "gemini" to "Gemini", "custom" to "Boshqa").forEach { (id, label) ->
                FilterChip(
                    selected = provider == id,
                    onClick = {
                        prefs.setModelOf(provider, model)
                        provider = id
                        saved = false
                    },
                    label = { Text(label) }
                )
            }
        }
        OutlinedTextField(
            value = keysText, onValueChange = { keysText = it; saved = false },
            label = { Text("API kalitlar (har qatorga bittadan)") },
            minLines = 3,
            maxLines = 8,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            "Kalitlar: Groq $nGroq  ·  Gemini $nGemini  ·  Boshqa $nOther. Istagancha kalit qo'shing: biri limitga yetsa, avtomatik keyingisiga o'tadi. Groq (gsk_...) va Gemini (AIza...) kalitlarini aralash yozsangiz ham o'zi ajratadi.",
            style = MaterialTheme.typography.bodySmall
        )
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Zaxira: asosiy provayder limitga yetsa, boshqasiga o'tish", modifier = Modifier.weight(1f))
            Switch(checked = fallback, onCheckedChange = { fallback = it; saved = false })
        }
        OutlinedTextField(
            value = model, onValueChange = { model = it; saved = false },
            label = { Text("Asosiy provayder modeli (bo'sh = avtomatik)") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        if (nOther > 0 || provider == "custom") {
            OutlinedTextField(
                value = baseUrl, onValueChange = { baseUrl = it; saved = false },
                label = { Text("Base URL (OpenAI-compatible, masalan https://.../v1)") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
        }
        Text("Arvoh har ${interval.toInt()} soniyada o'ylaydi", style = MaterialTheme.typography.titleSmall)
        Slider(value = interval, onValueChange = { interval = it; saved = false }, valueRange = 15f..180f)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Erkin vazifalar (o'zi ilovalarga kiradi)", modifier = Modifier.weight(1f))
            Switch(checked = autoTasks, onCheckedChange = { autoTasks = it; saved = false })
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Kontekstni kuzatish: nima qilayotganingizni ko'rib yordam beradi (ekran matni AI ga yuboriladi; bank, messenjer, sozlamalar o'qilmaydi)", modifier = Modifier.weight(1f))
            Switch(checked = ctxWatch, onCheckedChange = { ctxWatch = it; saved = false })
        }
        Button(onClick = { save() }, modifier = Modifier.fillMaxWidth()) {
            Text(if (saved) "Saqlandi" else "Saqlash")
        }

        HorizontalDivider()
        Text("Ruxsatlar", style = MaterialTheme.typography.titleSmall)
        OutlinedButton(
            onClick = {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))
                )
            },
            enabled = !overlayOk,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (overlayOk) "Ekran ustida ko'rsatish: berilgan" else "Ekran ustida ko'rsatishga ruxsat") }

        val a11yLabel = when {
            a11yOk -> "Maxsus imkoniyatlar: ISHLAYAPTI"
            a11yEnabled -> "Maxsus imkoniyatlar: yoqilgan, lekin ULANMAGAN"
            else -> "Maxsus imkoniyatlarni yoqish (ko'z va qo'l)"
        }
        OutlinedButton(
            onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            modifier = Modifier.fillMaxWidth()
        ) { Text(a11yLabel) }
        if (a11yEnabled && !a11yOk) {
            Text(
                "Android bu xizmatni 'xato ishlayapti' deb belgilagan. Tuzatish: 1) Maxsus imkoniyatlarda Ghost ko'zlarini O'CHIRING. 2) Pastdagi 'Avto-ishga tushirish' va 'Batareya' tugmalarini bosib ruxsat bering. 3) Ghost'ni 'Uyg'otish' bilan ishga tushiring. 4) Maxsus imkoniyatlarda qayta YOQING.",
                style = MaterialTheme.typography.bodySmall
            )
        } else if (!a11yEnabled) {
            Text(
                "Yoqib bo'lmasa (Android 13+): 'Ilova sozlamalari' > yuqoridagi ⋮ > 'Cheklangan sozlamalarga ruxsat berish', so'ng qayta urining.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        OutlinedButton(
            onClick = {
                ctx.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                )
            },
            enabled = !notifOk,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (notifOk) "Bildirishnoma: berilgan" else "Bildirishnomaga ruxsat") }
        OutlinedButton(
            onClick = { ctx.startActivity(Updater.unknownSourcesIntent(ctx)) },
            enabled = !installOk,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (installOk) "Yangilanishlarni o'rnatish: berilgan" else "Yangilanishlarni o'rnatishga ruxsat") }

        HorizontalDivider()
        Text("Fonda ishlashi (Xiaomi uchun muhim)", style = MaterialTheme.typography.titleSmall)
        OutlinedButton(
            onClick = {
                try {
                    ctx.startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))
                    )
                } catch (e: Exception) { appDetails(ctx) }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Batareya cheklovini olib tashlash") }
        OutlinedButton(
            onClick = {
                try {
                    ctx.startActivity(
                        Intent().setComponent(
                            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
                        )
                    )
                } catch (e: Exception) { appDetails(ctx) }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Avto-ishga tushirish (Xiaomi)") }
        OutlinedButton(onClick = { appDetails(ctx) }, modifier = Modifier.fillMaxWidth()) { Text("Ilova sozlamalari") }

        HorizontalDivider()
        Text("Diagnostika", style = MaterialTheme.typography.titleSmall)
        Text(diag, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(
            onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("ghost", diag))
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Diagnostikani nusxalash") }

        Text(
            "Eslatma: ekran matni va skrinshot AI provayderingizga (Groq/Gemini) yuboriladi. Ghost parol maydonlarini o'qimaydi.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

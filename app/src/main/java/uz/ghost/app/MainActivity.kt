package uz.ghost.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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

@Composable
private fun SettingsScreen(tick: Int) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()

    var provider by remember { mutableStateOf(prefs.provider) }
    var apiKey by remember { mutableStateOf(prefs.apiKey) }
    var model by remember { mutableStateOf(prefs.model) }
    var baseUrl by remember { mutableStateOf(prefs.baseUrl) }
    var interval by remember { mutableFloatStateOf(prefs.interval.toFloat()) }
    var autoTasks by remember { mutableStateOf(prefs.autoTasks) }
    var saved by remember { mutableStateOf(false) }

    var poll by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); poll++ } }
    val overlayOk = remember(tick, poll) { Settings.canDrawOverlays(ctx) }
    val a11yOk = remember(tick, poll) { GhostAccessibilityService.inst != null }
    val installOk = remember(tick, poll) { Updater.canInstall(ctx) }
    val running = remember(tick, poll) { GhostOverlayService.running }
    val sleeping = remember(tick, poll) { GhostOverlayService.sleeping }

    val cur = remember { Updater.currentBuild(ctx) }
    var upd by remember { mutableStateOf<UpdateInfo?>(null) }
    var updMsg by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { try { upd = Updater.latest() } catch (_: Exception) { } }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun save() {
        prefs.provider = provider
        prefs.apiKey = apiKey
        prefs.model = model
        prefs.baseUrl = baseUrl
        prefs.interval = interval.toInt()
        prefs.autoTasks = autoTasks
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
        Text("AI provayder", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("groq" to "Groq", "gemini" to "Gemini", "custom" to "Boshqa").forEach { (id, label) ->
                FilterChip(
                    selected = provider == id,
                    onClick = { provider = id; saved = false },
                    label = { Text(label) }
                )
            }
        }
        OutlinedTextField(
            value = apiKey, onValueChange = { apiKey = it; saved = false },
            label = { Text("API kalit") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = model, onValueChange = { model = it; saved = false },
            label = { Text("Model (bo'sh = avtomatik)") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        if (provider == "custom") {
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

        OutlinedButton(
            onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (a11yOk) "Maxsus imkoniyatlar (ko'z va qo'l): yoqilgan" else "Maxsus imkoniyatlarni yoqish (ko'z va qo'l)") }
        if (!a11yOk) {
            Text(
                "Android 13+ da, agar yoqib bo'lmasa: Sozlamalar > Ilovalar > Ghost > yuqoridagi ⋮ > 'Cheklangan sozlamalarga ruxsat berish', so'ng qayta urinib ko'ring.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        if (Build.VERSION.SDK_INT >= 33) {
            OutlinedButton(
                onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Bildirishnomaga ruxsat") }
        }
        OutlinedButton(
            onClick = { ctx.startActivity(Updater.unknownSourcesIntent(ctx)) },
            enabled = !installOk,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (installOk) "Yangilanishlarni o'rnatish: berilgan" else "Yangilanishlarni o'rnatishga ruxsat") }

        Text(
            "Eslatma: ekran matni va skrinshot AI provayderingizga (Groq/Gemini) yuboriladi. Ghost parol maydonlarini o'qimaydi.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

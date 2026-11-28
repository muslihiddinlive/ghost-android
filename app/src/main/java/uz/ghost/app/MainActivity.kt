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

class MainActivity : ComponentActivity() {

    private var overlayOk by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { SettingsScreen(overlayOk) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        overlayOk = Settings.canDrawOverlays(this)
    }
}

@Composable
private fun SettingsScreen(overlayOk: Boolean) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }

    var provider by remember { mutableStateOf(prefs.provider) }
    var apiKey by remember { mutableStateOf(prefs.apiKey) }
    var model by remember { mutableStateOf(prefs.model) }
    var baseUrl by remember { mutableStateOf(prefs.baseUrl) }
    var interval by remember { mutableFloatStateOf(prefs.interval.toFloat()) }
    var running by remember { mutableStateOf(GhostOverlayService.running) }
    var saved by remember { mutableStateOf(false) }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun save() {
        prefs.provider = provider
        prefs.apiKey = apiKey
        prefs.model = model
        prefs.baseUrl = baseUrl
        prefs.interval = interval.toInt()
        saved = true
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Ghost", style = MaterialTheme.typography.headlineMedium)
        Text("Ekranda yuradigan AI arvoh", style = MaterialTheme.typography.bodyMedium)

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
            label = { Text("Model (bo'sh = standart)") },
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
        Slider(
            value = interval, onValueChange = { interval = it; saved = false },
            valueRange = 15f..180f
        )

        Button(onClick = { save() }, modifier = Modifier.fillMaxWidth()) {
            Text(if (saved) "Saqlandi" else "Saqlash")
        }

        HorizontalDivider()
        Text("Ruxsatlar", style = MaterialTheme.typography.titleSmall)
        OutlinedButton(
            onClick = {
                ctx.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${ctx.packageName}")
                    )
                )
            },
            enabled = !overlayOk,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (overlayOk) "Ekran ustida ko'rsatish: ruxsat berilgan" else "Ekran ustida ko'rsatishga ruxsat") }

        if (Build.VERSION.SDK_INT >= 33) {
            OutlinedButton(
                onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Bildirishnomaga ruxsat") }
        }

        Button(
            onClick = {
                save()
                if (running) {
                    ctx.startService(
                        Intent(ctx, GhostOverlayService::class.java)
                            .setAction(GhostOverlayService.ACTION_STOP)
                    )
                    running = false
                } else {
                    ContextCompat.startForegroundService(
                        ctx, Intent(ctx, GhostOverlayService::class.java)
                    )
                    running = true
                }
            },
            enabled = overlayOk,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (running) "Arvohni to'xtatish" else "Arvohni uyg'otish") }
    }
}

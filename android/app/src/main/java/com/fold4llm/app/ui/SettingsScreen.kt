package com.fold4llm.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.fold4llm.app.engine.AppUiState
import com.fold4llm.app.engine.EngineViewModel
import com.fold4llm.app.ui.theme.AccentAmber
import com.fold4llm.app.ui.theme.AccentCyan
import com.fold4llm.app.ui.theme.AccentEmerald
import com.fold4llm.app.ui.theme.SurfaceDark
import com.fold4llm.app.ui.theme.SurfaceVariantDark
import com.fold4llm.app.ui.theme.TextSecondary
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: AppUiState,
    viewModel: EngineViewModel
) {
    val context = LocalContext.current
    val s = state.settings
    val hasHtp = state.discoveredDevices.any { it.name.contains("HTP", ignoreCase = true) }
    val hasOcl = state.discoveredDevices.any { it.name.contains("OpenCL", ignoreCase = true) }
    val mem = state.telemetry.memory
    val ignoringBattery = remember(mem.pssMb) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    var serverUrlDraft by rememberSaveable(s.externalServerUrl) { mutableStateOf(s.externalServerUrl) }
    var watchAuthDraft by rememberSaveable(s.watchAuthKey) { mutableStateOf(s.watchAuthKey) }
    val termuxInstalled = remember {
        runCatching { context.packageManager.getLaunchIntentForPackage("com.termux") != null }.getOrDefault(false)
    }

    var pendingEnableWatchBridge by rememberSaveable { mutableStateOf(false) }
    val btPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.any { it } ||
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
        if (granted) {
            viewModel.refreshWatchDevices()
            if (pendingEnableWatchBridge) {
                pendingEnableWatchBridge = false
                viewModel.setWatchBridgeEnabled(true)
            }
        } else {
            pendingEnableWatchBridge = false
            Toast.makeText(context, "Se requiere permiso Dispositivos cercanos (Bluetooth)", Toast.LENGTH_SHORT).show()
        }
    }

    val watchAudioPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.triggerWatchVoiceAsk()
        } else {
            Toast.makeText(context, "Permiso de micrófono requerido para voz en reloj", Toast.LENGTH_SHORT).show()
        }
    }

    fun requestBtAnd(enableBridgeAfter: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val hasConnect = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
            if (!hasConnect) {
                pendingEnableWatchBridge = enableBridgeAfter
                btPermLauncher.launch(
                    arrayOf(
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_ADVERTISE
                    )
                )
                return
            }
        }
        viewModel.refreshWatchDevices()
        if (enableBridgeAfter) viewModel.setWatchBridgeEnabled(true)
    }

    val wb = state.watchBridge
    val vc = state.voice

    fun copyCmd(label: String, cmd: String) {
        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cb?.setPrimaryClip(ClipData.newPlainText(label, cmd))
        Toast.makeText(context, "$label copiado al portapapeles", Toast.LENGTH_SHORT).show()
    }

    val termuxCmd = "mkdir -p ~/fold4-server && cp /sdcard/Download/Fold4Server/* ~/fold4-server/ && chmod +x ~/fold4-server/llama-server ~/fold4-server/start_server.sh && ~/fold4-server/start_server.sh cpu /sdcard/Android/data/com.fold4llm.app/files/models/granite-4.0-h-tiny-Q4_K_M.gguf"
    val adbNpuCmd = "sh /sdcard/Download/Fold4Server/start_server.sh npu /sdcard/Android/data/com.fold4llm.app/files/models/Qwen3.5-35B-A3B-Uncensored-Aggressive.i1-IQ1_M.gguf"

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize().padding(12.dp)
    ) {
        item {
            SettingsCard("Watch Bridge Bluetooth (Redmi Watch 6 / Xiaomi Vela)") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Activar Watch Bridge Bluetooth", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Switch(
                        checked = wb.enabled,
                        onCheckedChange = { enable ->
                            if (enable) requestBtAnd(enableBridgeAfter = true)
                            else viewModel.setWatchBridgeEnabled(false)
                        }
                    )
                }

                Text(
                    "Conecta relojes Xiaomi (Redmi Watch 6 / Vela OS) por Bluetooth en 3 capas simultáneas:\n" +
                        "• Audio BT HFP/SCO: escucha tu voz por el micro del reloj y reproduce la respuesta TTS por su altavoz.\n" +
                        "• Bridge RFCOMM/SPP + BLE GATT (f41d4000): protocolo JSON bidireccional para la app del reloj (watch-app/vela-fold4-llm).\n" +
                        "• Notificación interactiva (HyperOS / Gadgetbridge): permite preguntar/responder desde el reloj al instante.",
                    color = TextSecondary,
                    fontSize = 10.sp
                )

                Text(
                    "Estado: ${wb.activePhase} · BLE=${if (wb.gattRunning) "ON" else "OFF"} · ADV=${if (wb.bleAdvertising) "ON" else "OFF"} · SPP=${if (wb.sppListening) "ON" else "OFF"}",
                    color = if (wb.enabled) AccentEmerald else AccentAmber,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )

                if (wb.selectedName.isNotBlank()) {
                    Text(
                        "Reloj vinculado: ${wb.selectedName} (${wb.selectedAddress})",
                        color = AccentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (wb.bondedDevices.isNotEmpty()) {
                    Text("Dispositivos Bluetooth emparejados:", fontSize = 11.sp, color = TextSecondary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        wb.bondedDevices.forEach { dev ->
                            val selected = dev.address == wb.selectedAddress
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.selectWatchDevice(dev.address, dev.name) },
                                label = {
                                    Text(
                                        "${if (dev.isLikelyWatch) "⌚ " else ""}${dev.name}",
                                        fontSize = 11.sp
                                    )
                                }
                            )
                        }
                    }
                } else {
                    Text(
                        if (wb.hasBtPermission) "No se detectaron dispositivos Bluetooth emparejados."
                        else "Pulsa 'Actualizar BT' o activa el interruptor para conceder permiso de Dispositivos cercanos.",
                        color = TextSecondary,
                        fontSize = 10.sp
                    )
                }

                Text("Formato de respuesta hacia el reloj:", fontSize = 11.sp, color = TextSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("BOTH" to "Texto + Audio", "TEXT" to "Solo Texto", "AUDIO" to "Solo Audio").forEach { (key, label) ->
                        FilterChip(
                            selected = s.watchReplyMode == key,
                            onClick = { viewModel.updateSettings(s.copy(watchReplyMode = key)) },
                            label = { Text(label, fontSize = 11.sp) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Usar micro y altavoz del reloj (BT HFP/SCO)", fontSize = 12.sp)
                    Switch(
                        checked = s.watchRouteAudioSco,
                        onCheckedChange = { viewModel.updateSettings(s.copy(watchRouteAudioSco = it)) }
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilledTonalButton(onClick = { requestBtAnd(enableBridgeAfter = false) }) {
                        Text("Actualizar BT", fontSize = 11.sp)
                    }
                    FilledTonalButton(onClick = {
                        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        if (hasMic) viewModel.toggleWatchVoiceCall()
                        else watchAudioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }) {
                        Text(
                            if (state.watchCall.active) "Colgar llamada IA" else "📞 Llamada IA reloj (pantalla off)",
                            fontSize = 11.sp
                        )
                    }
                    OutlinedButton(onClick = { viewModel.sendWatchInteractiveNotification() }) {
                        Text("Enviar notif. reloj", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { viewModel.sendWatchTestDelayed(5) }) {
                        Text("Probar en 5s (pantalla off)", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = {
                        runCatching {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            context.startActivity(intent)
                        }
                    }) {
                        Text("Notif. HyperOS", fontSize = 11.sp)
                    }
                    if (wb.gadgetbridgeInstalled) {
                        OutlinedButton(onClick = {
                            runCatching {
                                context.packageManager.getLaunchIntentForPackage("nodomain.freeyourgadget.gadgetbridge")?.let {
                                    context.startActivity(it)
                                }
                            }
                        }) {
                            Text("Abrir Gadgetbridge", fontSize = 11.sp)
                        }
                    }
                    OutlinedButton(onClick = {
                        copyCmd("Ruta RPK Redmi Watch 6", "/sdcard/Download/ovniAPP.rpk")
                    }) {
                        Text("Copiar ruta .rpk", fontSize = 11.sp)
                    }
                }

                OutlinedTextField(
                    value = watchAuthDraft,
                    onValueChange = {
                        watchAuthDraft = it
                        viewModel.updateSettings(s.copy(watchAuthKey = it.trim()))
                    },
                    label = { Text("Auth Key emparejamiento reloj (solo local)", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    "Si Gadgetbridge no reenvía la notificación de prueba al reloj:\n" +
                        "1. En Gadgetbridge → Ajustes → Notificaciones → activa 'ovniLLM' (lista de apps permitidas).\n" +
                        "2. Desactiva 'Solo con pantalla apagada' si pruebas con el teléfono encendido.\n" +
                        "App reloj compilada (.rpk): /sdcard/Download/ovniAPP.rpk",
                    color = TextSecondary,
                    fontSize = 10.sp
                )

                if (wb.lastExchange.isNotBlank()) {
                    Text(
                        wb.lastExchange,
                        fontSize = 10.sp,
                        color = AccentEmerald,
                        fontFamily = FontFamily.Monospace
                    )
                }

                if (wb.logs.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SurfaceVariantDark, RoundedCornerShape(8.dp))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text("Registro Bridge (últimos eventos):", fontSize = 10.sp, color = AccentCyan, fontWeight = FontWeight.Bold)
                        wb.logs.take(5).forEach { line ->
                            Text(line, fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = TextSecondary)
                        }
                    }
                }
            }
        }

        item {
            SettingsCard("Modo Voz del Chat (Dictado STT + Lectura TTS)") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Leer respuestas automáticamente en voz alta", fontSize = 12.sp)
                    Switch(
                        checked = s.voiceAutoSpeak,
                        onCheckedChange = { viewModel.updateSettings(s.copy(voiceAutoSpeak = it)) }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Enviar pregunta automáticamente al terminar dictado", fontSize = 12.sp)
                    Switch(
                        checked = s.voiceAutoSend,
                        onCheckedChange = { viewModel.updateSettings(s.copy(voiceAutoSend = it)) }
                    )
                }
                Text(
                    "Velocidad TTS: ${String.format("%.2f", s.voiceSpeechRate)}× · Motor STT: ${vc.sttEngineName.ifBlank { "sistema" }} · TTS: ${if (vc.ttsReady) "OK (${vc.ttsLocale})" else "iniciando"}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = TextSecondary
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("es-ES" to "Español (ES)", "es-MX" to "Español (LATAM)", "en-US" to "English").forEach { (tag, label) ->
                        FilterChip(
                            selected = s.voiceLanguage == tag,
                            onClick = { viewModel.updateSettings(s.copy(voiceLanguage = tag)) },
                            label = { Text(label, fontSize = 11.sp) }
                        )
                    }
                }
                Slider(
                    value = s.voiceSpeechRate,
                    onValueChange = { viewModel.updateSettings(s.copy(voiceSpeechRate = (it * 20f).roundToInt() / 20f)) },
                    valueRange = 0.75f..1.75f
                )
            }
        }

        item {
            SettingsCard("Modo Externo: Termux / Shell Local (modelos 9–35B)") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Usar llama-server local (127.0.0.1)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Switch(
                        checked = s.useExternalServer,
                        onCheckedChange = { enabled ->
                            viewModel.updateSettings(s.copy(useExternalServer = enabled, externalServerUrl = serverUrlDraft.trim()))
                        }
                    )
                }
                Text(
                    "Conecta el Chat de esta app en streaming 100% local (solo loopback 127.0.0.1) a un llama-server en Termux o shell ADB/Depuración inalámbrica:\n" +
                        "• Termux (com.termux): separa memoria UI/motor y permite flags CLI avanzados en CPU.\n" +
                        "• Shell ADB / Depuración inalámbrica (uid 2000): sin límite de 1.50 GiB DMA-BUF de apps → ejecuta MoE 35B (8.8 GiB) 100% en Hexagon NPU v75 (HTP0:0..3).",
                    color = TextSecondary,
                    fontSize = 10.sp
                )
                OutlinedTextField(
                    value = serverUrlDraft,
                    onValueChange = { serverUrlDraft = it },
                    label = { Text("URL local loopback (ej. http://127.0.0.1:8080)", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Estado: ${state.externalServer.detail}",
                    color = if (state.externalServer.reachable) AccentEmerald else AccentAmber,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalButton(onClick = {
                        viewModel.updateSettings(s.copy(externalServerUrl = serverUrlDraft.trim()))
                        viewModel.probeExternalServer()
                    }) {
                        Text("Probar conexión", fontSize = 11.sp)
                    }
                    if (termuxInstalled) {
                        FilledTonalButton(onClick = {
                            runCatching {
                                context.packageManager.getLaunchIntentForPackage("com.termux")?.let {
                                    context.startActivity(it)
                                }
                            }
                        }) {
                            Text("Abrir Termux", fontSize = 11.sp)
                        }
                    }
                    OutlinedButton(onClick = { copyCmd("Comando Termux", termuxCmd) }) {
                        Text("Copiar cmd Termux", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { copyCmd("Comando Shell ADB NPU", adbNpuCmd) }) {
                        Text("Copiar cmd NPU (ADB)", fontSize = 11.sp)
                    }
                }
            }
        }

        item {
            SettingsCard("Garantía de ejecución >1.5 GB en HyperOS 3") {
                Text(
                    "HyperOS 3 impone dos límites distintos sin root: (1) 1.50 GiB (1536 MB) de DMA-BUF (NPU/GPU) por HyperStabilitySdkService y (2) ~8.7 GB de RAM PSS por itgsa_mem_kill.",
                    color = TextSecondary,
                    fontSize = 10.sp
                )
                Text(
                    "Estado actual · DMA-BUF: ${mem.dmaBufMb} / 1536 MB · RAM PSS: ${mem.pssMb} / 8700 MB · Batería sin restricciones: ${if (ignoringBattery) "SÍ" else "NO"}",
                    color = if (ignoringBattery) AccentEmerald else AccentAmber,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    "Pasos recomendados en HyperOS para evitar cierres en modelos de 4–7 GB:\n" +
                        "1. Batería → Sin restricciones (botón abajo)\n" +
                        "2. Detalles de app → Inicio automático en segundo plano: Activado\n" +
                        "3. Vista Recientes → mantén pulsada la app → Bloquear (candado)",
                    color = TextSecondary,
                    fontSize = 10.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = {
                            runCatching {
                                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                                context.startActivity(intent)
                            }.onFailure {
                                val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                                context.startActivity(fallback)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.filledTonalButtonColors()
                    ) {
                        Text(if (ignoringBattery) "Batería OK" else "Sin restricciones", fontSize = 11.sp)
                    }
                    FilledTonalButton(
                        onClick = {
                            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(intent)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Ajustes app HyperOS", fontSize = 11.sp)
                    }
                }
            }
        }

        item {
            SettingsCard("Backend de Aceleración (requiere recargar modelo)") {
                val modes = listOf("AUTO", "HTP0", "HTP_QUAD", "OPENCL", "CPU")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    modes.forEach { m ->
                        FilterChip(
                            selected = s.backendMode == m,
                            onClick = { viewModel.updateSettings(s.copy(backendMode = m)) },
                            label = { Text(m, fontSize = 10.sp) }
                        )
                    }
                }
                Text(
                    "AUTO usa Hexagon NPU v75 (1×HTP) en modelos <=1.25 GB y CPU ARMv9 (4 núcleos grandes, 0 MB DMA-BUF) en MoE de 4–7 GB porque HyperOS 3 cierra apps que superan 1.50 GiB de DMA-BUF (HyperStabilitySdkService: 1572864 kB).",
                    color = TextSecondary,
                    fontSize = 10.sp
                )
                if (s.backendMode == "HTP_QUAD") {
                    Text(
                        "Aviso HyperOS 3: HTP_QUAD reserva >1.5 GiB de DMA-BUF en modelos de 9 GB y HyperStabilitySdkService cerrará la app sin root. Úsalo solo si has desactivado el monitor DMA-BUF o en modelos pequeños.",
                        color = AccentAmber,
                        fontSize = 10.sp
                    )
                }
                if ((s.backendMode == "HTP0" || s.backendMode == "HTP_QUAD") && !hasHtp) {
                    Text(
                        "Aviso: el runtime no detectó dispositivos HTP Hexagon en este arranque; al cargar hará fallback seguro a CPU.",
                        color = AccentAmber,
                        fontSize = 11.sp
                    )
                }
                if (s.backendMode == "OPENCL" && !hasOcl) {
                    Text(
                        "Aviso: OpenCL no detectado; hará fallback a CPU.",
                        color = AccentAmber,
                        fontSize = 11.sp
                    )
                }
                Text(
                    "Capas descargadas a NPU/GPU (n_gpu_layers): ${s.nGpuLayers}",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
                Slider(
                    value = s.nGpuLayers.toFloat(),
                    onValueChange = { viewModel.updateSettings(s.copy(nGpuLayers = it.roundToInt())) },
                    valueRange = 0f..99f
                )
            }
        }

        item {
            SettingsCard("Contexto, Memoria y Streaming UFS") {
                val ctxChoices = listOf(1024, 2048, 4096, 8192)
                Text("Ventana de contexto (n_ctx): ${s.nCtx}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ctxChoices.forEach { c ->
                        FilterChip(
                            selected = s.nCtx == c,
                            onClick = { viewModel.updateSettings(s.copy(nCtx = c)) },
                            label = { Text("$c", fontSize = 11.sp) }
                        )
                    }
                }
                if (s.nCtx >= 8192) {
                    Text("Advertencia: n_ctx >= 8192 aumenta el consumo de KV cache en RAM.", color = AccentAmber, fontSize = 11.sp)
                }

                Spacer(Modifier.height(6.dp))
                Text("Cuantización KV Cache (soportada por llama.cpp): ${s.kvQuant}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("F16", "Q8_0", "Q4_0").forEach { q ->
                        FilterChip(
                            selected = s.kvQuant == q,
                            onClick = { viewModel.updateSettings(s.copy(kvQuant = q)) },
                            label = { Text(q, fontSize = 11.sp) }
                        )
                    }
                }
                if (s.kvQuant == "Q4_0" && (s.backendMode == "AUTO" || s.backendMode.startsWith("HTP"))) {
                    Text(
                        "Aviso: Hexagon HTP Flash-Attention admite KV en F16 o Q8_0; con Q4_0 la atención caerá a CPU.",
                        color = AccentAmber,
                        fontSize = 10.sp
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text("Modo de carga desde UFS: ${s.loadMode} · Lazy PLE: ${s.lazyMode}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("MMAP", "NONE", "DIRECT_IO").forEach { lm ->
                        FilterChip(
                            selected = s.loadMode == lm,
                            onClick = { viewModel.updateSettings(s.copy(loadMode = lm)) },
                            label = { Text(lm, fontSize = 10.sp) }
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text("Hilos CPU (n_threads): ${s.nThreads} · Batch: ${s.nBatch}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Slider(
                    value = s.nThreads.toFloat(),
                    onValueChange = { viewModel.updateSettings(s.copy(nThreads = it.roundToInt())) },
                    valueRange = 1f..8f,
                    steps = 6
                )
            }
        }

        item {
            SettingsCard("Generación y Muestreo") {
                Text("Temperatura: ${"%.2f".format(s.temperature)} · Max tokens: ${s.maxTokens}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Slider(
                    value = s.temperature,
                    onValueChange = { viewModel.updateSettings(s.copy(temperature = it)) },
                    valueRange = 0f..1.5f
                )
                Slider(
                    value = s.maxTokens.toFloat(),
                    onValueChange = { viewModel.updateSettings(s.copy(maxTokens = (it / 64f).roundToInt() * 64)) },
                    valueRange = 64f..2048f
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Modo pensamiento (<think> en Qwen3/3.5/4)", fontSize = 12.sp)
                    Switch(
                        checked = s.enableThinking,
                        onCheckedChange = { viewModel.updateSettings(s.copy(enableThinking = it)) }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Cargar capas MTP (solo si el GGUF las incluye)", fontSize = 12.sp)
                    Switch(
                        checked = s.loadMtp,
                        onCheckedChange = { viewModel.updateSettings(s.copy(loadMtp = it)) }
                    )
                }
            }
        }

        item {
            val browsers = remember { com.fold4llm.app.tools.BrowserAgentHelper.listInstalledBrowsers(context) }
            SettingsCard("Agente de Navegador (Browser por defecto)") {
                Text(
                    "Selecciona el navegador que usarán los modelos ligeros y el botón web del chat para buscar o abrir pestañas.",
                    fontSize = 11.sp,
                    color = TextSecondary
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = s.preferredBrowserPkg.isBlank(),
                        onClick = { viewModel.updateSettings(s.copy(preferredBrowserPkg = "")) },
                        label = { Text("Sistema (Auto)", fontSize = 11.sp) }
                    )
                    browsers.forEach { b ->
                        FilterChip(
                            selected = s.preferredBrowserPkg == b.packageName,
                            onClick = { viewModel.updateSettings(s.copy(preferredBrowserPkg = b.packageName)) },
                            label = { Text(b.label, fontSize = 11.sp) }
                        )
                    }
                }
            }
        }

        item {
            SettingsCard("Protección Térmica en Pruebas") {
                Text(
                    "Corte automático si Skin >= ${"%.1f".format(s.maxSkinTempC)}°C o Batería >= ${"%.1f".format(s.maxBatteryTempC)}°C",
                    fontSize = 11.sp,
                    color = TextSecondary,
                    fontFamily = FontFamily.Monospace
                )
                Slider(
                    value = s.maxSkinTempC,
                    onValueChange = { viewModel.updateSettings(s.copy(maxSkinTempC = it)) },
                    valueRange = 40f..48f
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Surface(color = SurfaceDark, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = AccentCyan)
            content()
        }
    }
}

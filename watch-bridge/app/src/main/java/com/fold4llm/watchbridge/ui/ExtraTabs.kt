package com.fold4llm.watchbridge.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.projection.MediaProjectionManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.fold4llm.watchbridge.BridgeApp
import com.fold4llm.watchbridge.media.MediaTransferHelper
import com.fold4llm.watchbridge.mirror.ScreenMirrorService
import com.fold4llm.watchbridge.notifications.AppNotifEntry
import com.fold4llm.watchbridge.notifications.NotificationFilterStore
import com.fold4llm.watchbridge.protocol.XiaomiProtoCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private val BgObsidian = Color(0xFF0B0F14)
private val CardSurface = Color(0xFF131A24)
private val CardBorder = Color(0xFF233042)
private val AccentCyan = Color(0xFF38BDF8)
private val AccentEmerald = Color(0xFF10B981)
private val AccentAmber = Color(0xFFFBBF24)
private val AccentRed = Color(0xFFF87171)
private val TextPrimary = Color(0xFFF1F5F9)
private val TextMuted = Color(0xFF94A3B8)

@Composable
fun NotificationsAndMapsTab(authenticated: Boolean) {
    val ctx = LocalContext.current
    var listenerGranted by remember { mutableStateOf(NotificationFilterStore.isListenerEnabled(ctx)) }
    var allowAll by remember { mutableStateOf(NotificationFilterStore.isAllowAll(ctx)) }
    var mapsEnabled by remember { mutableStateOf(NotificationFilterStore.isMapsInterconnectEnabled(ctx)) }
    var query by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<AppNotifEntry>>(emptyList()) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { NotificationFilterStore.listInstalledUserApps(ctx) }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Notificaciones granulares y Google Maps", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)

        // Listener Permission Banner
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(if (listenerGranted) AccentEmerald.copy(alpha = 0.14f) else AccentAmber.copy(alpha = 0.14f))
                .padding(10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (listenerGranted) "Acceso a notificaciones ACTIVO" else "Falta permiso de notificaciones",
                    color = if (listenerGranted) AccentEmerald else AccentAmber,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
                Text(
                    if (listenerGranted) "ovniBridge reenvía notificaciones al reloj." else "Activa 'ovniBridge Notificaciones' en Ajustes.",
                    color = TextMuted,
                    fontSize = 11.sp
                )
            }
            OutlinedButton(
                onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                },
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(if (listenerGranted) "Revisar" else "Activar", color = AccentCyan, fontSize = 11.sp)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Indicaciones Google Maps en reloj", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text("Muestra giro, distancia y ETA en vivo", color = TextMuted, fontSize = 11.sp)
            }
            Switch(
                checked = mapsEnabled,
                onCheckedChange = {
                    mapsEnabled = it
                    NotificationFilterStore.setMapsInterconnectEnabled(ctx, it)
                },
                colors = SwitchDefaults.colors(checkedThumbColor = BgObsidian, checkedTrackColor = AccentEmerald)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Reenviar todas las apps", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text("Si está desactivado, usa la lista granular", color = TextMuted, fontSize = 11.sp)
            }
            Switch(
                checked = allowAll,
                onCheckedChange = {
                    allowAll = it
                    NotificationFilterStore.setAllowAll(ctx, it)
                },
                colors = SwitchDefaults.colors(checkedThumbColor = BgObsidian, checkedTrackColor = AccentCyan)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    listenerGranted = NotificationFilterStore.isListenerEnabled(ctx)
                    BridgeApp.instance.velaClient.sendWatchNotification(
                        packageName = BridgeApp.LLM_PACKAGE,
                        appName = "ovniLLM",
                        title = "Prueba ovniBridge",
                        body = "Las notificaciones nativas ya llegan al Redmi Watch 6."
                    )
                },
                enabled = authenticated,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Probar notif", color = AccentCyan, fontSize = 11.sp)
            }
            OutlinedButton(
                onClick = {
                    val nav = JSONObject()
                        .put("type", "maps")
                        .put("maneuver", "➡️")
                        .put("distance", "180 m")
                        .put("instruction", "Gira a la derecha hacia Gran Vía")
                        .put("eta", "12 min · 4,2 km")
                        .toString()
                    BridgeApp.instance.velaClient.sendInterconnectMessage(BridgeApp.LLM_PACKAGE, nav)
                },
                enabled = authenticated,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Probar Maps", color = AccentEmerald, fontSize = 11.sp)
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Buscar app instalada...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AccentCyan,
                unfocusedBorderColor = CardBorder,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            )
        )

        val filtered = remember(apps, query) {
            val q = query.trim()
            if (q.isBlank()) apps
            else apps.filter { it.label.contains(q, true) || it.packageName.contains(q, true) }
        }
        Text(
            "Apps instaladas (${filtered.size} de ${apps.size})",
            color = TextMuted,
            fontSize = 11.sp
        )

        filtered.forEach { app ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(BgObsidian)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(app.label, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(app.packageName, color = TextMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
                Switch(
                    checked = app.enabled,
                    onCheckedChange = { checked ->
                        NotificationFilterStore.setPackageEnabled(ctx, app.packageName, checked)
                        apps = NotificationFilterStore.listInstalledUserApps(ctx)
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = BgObsidian, checkedTrackColor = AccentEmerald)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UptimeTab() {
    val monitor = BridgeApp.instance.uptimeMonitor
    val targets by monitor.targets.collectAsState()
    val running by monitor.running.collectAsState()
    val interval by monitor.intervalSec.collectAsState()

    var newName by remember { mutableStateOf("") }
    var newUrl by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Monitor Uptime propio (alertas al reloj)", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { if (running) monitor.stopMonitoring() else monitor.startMonitoring() },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (running) AccentRed else AccentEmerald,
                    contentColor = BgObsidian
                ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(if (running) "Detener monitor" else "Iniciar monitor", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = { monitor.pingAllAsync() },
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Ping ahora", color = AccentCyan)
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(15 to "15s", 30 to "30s", 60 to "1m", 300 to "5m").forEach { (sec, label) ->
                val sel = interval == sec
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (sel) AccentCyan.copy(alpha = 0.2f) else BgObsidian)
                        .border(1.dp, if (sel) AccentCyan else CardBorder, RoundedCornerShape(8.dp))
                        .clickable { monitor.setInterval(sec) }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text("Cada $label", color = if (sel) AccentCyan else TextMuted, fontSize = 11.sp)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                label = { Text("Nombre") },
                singleLine = true,
                modifier = Modifier.weight(0.4f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentCyan,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                )
            )
            OutlinedTextField(
                value = newUrl,
                onValueChange = { newUrl = it },
                label = { Text("URL / IP") },
                singleLine = true,
                modifier = Modifier.weight(0.6f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentCyan,
                    unfocusedBorderColor = CardBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                )
            )
        }
        Button(
            onClick = {
                if (newUrl.isNotBlank()) {
                    monitor.addTarget(newName, newUrl)
                    newName = ""
                    newUrl = ""
                }
            },
            enabled = newUrl.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = BgObsidian),
            shape = RoundedCornerShape(10.dp)
        ) {
            Text("Añadir servicio a monitorizar", fontWeight = FontWeight.Bold)
        }

        var chartRange by remember { mutableStateOf("24") } // "24", "1M", "1Y"
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("24" to "Últimos (24)", "1M" to "Historial 1 Mes", "1Y" to "Historial 1 Año (meses)").forEach { (k, lbl) ->
                val sel = chartRange == k
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (sel) AccentEmerald.copy(alpha = 0.2f) else BgObsidian)
                        .border(1.dp, if (sel) AccentEmerald else CardBorder, RoundedCornerShape(8.dp))
                        .clickable { chartRange = k }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(lbl, color = if (sel) AccentEmerald else TextMuted, fontSize = 11.sp)
                }
            }
        }

        val fullFmt = remember { java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss", java.util.Locale.getDefault()) }
        val shortFmt = remember { java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.getDefault()) }
        val dayFmt = remember { java.text.SimpleDateFormat("dd/MM", java.util.Locale.getDefault()) }

        targets.forEach { t ->
            val last = t.lastPoint
            val statusColor = when {
                last == null -> TextMuted
                last.up -> AccentEmerald
                else -> AccentRed
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(BgObsidian)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(statusColor))
                        Text(t.name, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (last == null) "Sin datos" else "${t.uptimePercent}% · ${last.latencyMs}ms",
                            color = statusColor,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            "✕",
                            color = AccentRed,
                            fontSize = 13.sp,
                            modifier = Modifier.clickable { monitor.removeTarget(t.id) }
                        )
                    }
                }
                Text(t.url, color = TextMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text(
                    text = if (last == null) {
                        "Último ping: sin ejecutar todavía"
                    } else {
                        "Último ping: ${fullFmt.format(java.util.Date(last.ts))} · HTTP ${last.code} · ${last.latencyMs}ms"
                    },
                    color = AccentCyan,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )

                // Live Uptime & Latency Bar Chart (24 pings / 1 Month / 1 Year by month)
                if (chartRange == "1Y") {
                    val months = t.monthly.takeLast(12)
                    Canvas(modifier = Modifier.fillMaxWidth().height(38.dp)) {
                        val slots = 12
                        val gap = 4.dp.toPx()
                        val barW = ((size.width - gap * (slots - 1)) / slots).coerceAtLeast(4f)
                        val offset = slots - months.size
                        for (i in 0 until slots) {
                            val x = i * (barW + gap)
                            val m = if (i >= offset) months[i - offset] else null
                            if (m == null) {
                                drawRoundRect(color = CardBorder, topLeft = Offset(x, size.height - 6f), size = Size(barW, 6f), cornerRadius = CornerRadius(3f, 3f))
                            } else {
                                val bh = size.height * (m.uptimePercent / 100f).coerceIn(0.2f, 1f)
                                drawRoundRect(
                                    color = if (m.uptimePercent >= 95) AccentEmerald else if (m.uptimePercent >= 80) AccentAmber else AccentRed,
                                    topLeft = Offset(x, size.height - bh),
                                    size = Size(barW, bh),
                                    cornerRadius = CornerRadius(3f, 3f)
                                )
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        val firstM = months.firstOrNull()?.ym ?: "—"
                        val lastM = months.lastOrNull()?.let { "${it.ym} (${it.uptimePercent}% · ${it.totalCount} pings)" } ?: "—"
                        Text(firstM, color = TextMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                        Text(lastM, color = TextMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                    }
                } else {
                    val pts = if (chartRange == "1M") t.history.takeLast(30) else t.history.takeLast(24)
                    val slots = if (chartRange == "1M") 30 else 24
                    Canvas(modifier = Modifier.fillMaxWidth().height(38.dp)) {
                        val gap = 3.dp.toPx()
                        val barW = ((size.width - gap * (slots - 1)) / slots).coerceAtLeast(2f)
                        val maxLat = (pts.maxOfOrNull { it.latencyMs } ?: 300).coerceAtLeast(100)
                        val offset = slots - pts.size
                        for (i in 0 until slots) {
                            val x = i * (barW + gap)
                            val pt = if (i >= offset) pts[i - offset] else null
                            if (pt == null) {
                                drawRoundRect(color = CardBorder, topLeft = Offset(x, size.height - 6f), size = Size(barW, 6f), cornerRadius = CornerRadius(3f, 3f))
                            } else {
                                val hFrac = if (pt.up) (pt.latencyMs.toFloat() / maxLat).coerceIn(0.28f, 1f) else 1f
                                val bh = size.height * hFrac
                                drawRoundRect(
                                    color = if (pt.up) AccentEmerald else AccentRed,
                                    topLeft = Offset(x, size.height - bh),
                                    size = Size(barW, bh),
                                    cornerRadius = CornerRadius(3f, 3f)
                                )
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        val fmt = if (chartRange == "1M") dayFmt else shortFmt
                        val startLbl = pts.firstOrNull()?.let { fmt.format(java.util.Date(it.ts)) } ?: "—"
                        val midLbl = if (pts.size >= 3) fmt.format(java.util.Date(pts[pts.size / 2].ts)) else ""
                        val endLbl = pts.lastOrNull()?.let { fmt.format(java.util.Date(it.ts)) } ?: "—"
                        Text(startLbl, color = TextMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                        if (midLbl.isNotBlank()) Text(midLbl, color = TextMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                        Text(endLbl, color = TextMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MediaAndTranslateTab(authenticated: Boolean) {
    val ctx = LocalContext.current
    val ioScope = rememberCoroutineScope()
    val lastTranslation by BridgeApp.instance.lastTranslation.collectAsState()
    val watchImages by BridgeApp.instance.watchImages.collectAsState()
    var mediaMsg by remember { mutableStateOf("") }
    var textToTranslate by remember { mutableStateOf("") }
    var targetLang by remember { mutableStateOf("Inglés") }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        mediaMsg = "Procesando imagen/GIF..."
        ioScope.launch(Dispatchers.IO) {
            val name = queryName(ctx, uri)
            val bytes = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            val msg = if (bytes != null) {
                val ok = MediaTransferHelper.sendImageBytesToWatch(name, bytes, isMirrorFrame = false)
                if (ok) "Imagen/GIF '$name' enviado a la pantalla del reloj." else "Formato no decodificable."
            } else {
                "No se pudo leer la imagen."
            }
            withContext(Dispatchers.Main) { mediaMsg = msg }
        }
    }

    val mp3Picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        mediaMsg = "Leyendo MP3..."
        ioScope.launch(Dispatchers.IO) {
            val name = queryName(ctx, uri)
            val bytes = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            val msg = if (bytes != null) {
                MediaTransferHelper.sendMp3ToWatch(name, bytes)
                "MP3 '$name' (${bytes.size / 1024} KB) enviándose en bloques seguros al reloj."
            } else {
                "No se pudo leer el MP3."
            }
            withContext(Dispatchers.Main) { mediaMsg = msg }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Media Sender Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Imágenes, GIFs y MP3 al reloj", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { imagePicker.launch(arrayOf("image/*")) },
                    enabled = authenticated,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = BgObsidian),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Imagen / GIF", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Button(
                    onClick = { mp3Picker.launch(arrayOf("audio/mpeg", "audio/*")) },
                    enabled = authenticated,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = BgObsidian),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Archivo MP3", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
            val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri == null) return@rememberLauncherForActivityResult
                mediaMsg = "Leyendo documento..."
                ioScope.launch(Dispatchers.IO) {
                    val bytes = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                    if (bytes == null || bytes.isEmpty()) {
                        withContext(Dispatchers.Main) { mediaMsg = "No se pudo leer el archivo." }
                        return@launch
                    }
                    var fname = "doc_${System.currentTimeMillis() % 10000}.txt"
                    ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) fname = c.getString(idx) ?: fname
                        }
                    }
                    val safeName = fname.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(32)
                    val trimmed = if (bytes.size > 64 * 1024) bytes.copyOf(64 * 1024) else bytes
                    BridgeApp.instance.velaClient.sendInterconnectFileChunked(BridgeApp.LLM_PACKAGE, "doc", safeName, trimmed)
                    withContext(Dispatchers.Main) {
                        mediaMsg = "Enviado a Archivos del reloj: $safeName (${trimmed.size / 1024} KB)"
                    }
                }
            }

            Button(
                onClick = { docPicker.launch(arrayOf("text/*", "application/json", "application/xml", "*/*")) },
                enabled = authenticated,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AccentAmber, contentColor = BgObsidian),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Enviar documento (.txt, .html, .json, .csv)", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            if (mediaMsg.isNotBlank()) {
                Text(mediaMsg, color = AccentAmber, fontSize = 11.sp)
            }
            if (watchImages.isNotEmpty()) {
                Text("Imágenes sincronizadas en el reloj (${watchImages.size}):", color = AccentEmerald, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    watchImages.forEach { imgName ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(BgObsidian)
                                .border(1.dp, CardBorder, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(imgName, color = TextPrimary, fontSize = 11.sp)
                            Text(
                                "✕",
                                color = AccentRed,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable {
                                    BridgeApp.instance.velaClient.sendInterconnectMessage(
                                        BridgeApp.LLM_PACKAGE,
                                        JSONObject().put("type", "img_delete_cmd").put("name", imgName).toString()
                                    )
                                    BridgeApp.instance.removeSentWatchImage(imgName)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MirroringTab(authenticated: Boolean) {
    val ctx = LocalContext.current
    val screenMirrorActive by ScreenMirrorService.active.collectAsState()
    var urlInput by remember { mutableStateOf("https://es.wikipedia.org/wiki/Portada") }
    var loadedUrl by remember { mutableStateOf("https://es.wikipedia.org/wiki/Portada") }
    var webMirrorActive by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pendingAppLabel by remember { mutableStateOf("Pantalla móvil") }
    var pendingLaunchPkg by remember { mutableStateOf<String?>(null) }
    var userApps by remember { mutableStateOf<List<AppNotifEntry>>(emptyList()) }
    LaunchedEffect(Unit) {
        userApps = withContext(Dispatchers.IO) { NotificationFilterStore.listInstalledUserApps(ctx) }
    }

    val projLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) {
            ScreenMirrorService.start(ctx, res.resultCode, data, pendingAppLabel)
            pendingLaunchPkg?.let { pkg ->
                ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { launch ->
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(launch)
                }
            }
        }
    }

    // Live WebView mirroring loop (~1 frame every 1.6s)
    LaunchedEffect(webMirrorActive, authenticated) {
        while (webMirrorActive && authenticated) {
            val wv = webViewRef
            if (wv != null && wv.width > 0 && wv.height > 0) {
                runCatching {
                    val bmp = Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    wv.draw(canvas)
                    MediaTransferHelper.sendBitmapToWatch(wv.title ?: "Web en vivo", bmp, isMirrorFrame = true)
                    bmp.recycle()
                }
            }
            delay(1600L)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Live App Screen Mirroring (MediaProjection)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Pantalla reflejo de App móvil al reloj", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(
                "Elige una app del móvil para abrirla y reflejarla en vivo en la pantalla del Redmi Watch 6 (sin root, vía MediaProjection).",
                color = TextMuted,
                fontSize = 11.sp
            )

            if (screenMirrorActive) {
                Button(
                    onClick = { ScreenMirrorService.stop(ctx) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentRed, contentColor = BgObsidian),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Detener espejo de pantalla", fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = {
                        pendingAppLabel = "Pantalla móvil"
                        pendingLaunchPkg = null
                        val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        projLauncher.launch(mpm.createScreenCaptureIntent())
                    },
                    enabled = authenticated,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = BgObsidian),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Reflejar pantalla actual al reloj", fontWeight = FontWeight.Bold)
                }
            }

            userApps.take(8).forEach { app ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(BgObsidian)
                        .clickable(enabled = authenticated && !screenMirrorActive) {
                            pendingAppLabel = app.label
                            pendingLaunchPkg = app.packageName
                            val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            projLauncher.launch(mpm.createScreenCaptureIntent())
                        }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(app.label, color = TextPrimary, fontSize = 12.sp)
                    Text("Reflejar →", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Live Controlled WebView Mirroring
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Web controlada en vivo hacia el reloj", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("URL web") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AccentCyan,
                        unfocusedBorderColor = CardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    )
                )
                OutlinedButton(
                    onClick = {
                        val clean = urlInput.trim().let { if (it.startsWith("http")) it else "https://$it" }
                        loadedUrl = clean
                        webViewRef?.loadUrl(clean)
                    },
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Ir", color = AccentCyan)
                }
            }

            Button(
                onClick = { webMirrorActive = !webMirrorActive },
                enabled = authenticated,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (webMirrorActive) AccentRed else AccentEmerald,
                    contentColor = BgObsidian
                ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    if (webMirrorActive) "Detener transmisión Web al reloj" else "Transmitir esta Web al reloj en vivo",
                    fontWeight = FontWeight.Bold
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
            ) {
                AndroidView(
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = WebViewClient()
                            loadUrl(loadedUrl)
                            webViewRef = this
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(260.dp)
                )
            }
        }
    }
}

private fun queryName(ctx: Context, uri: android.net.Uri): String {
    var name = "archivo"
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = c.getString(idx) ?: name
            }
        }
    }
    return name
}

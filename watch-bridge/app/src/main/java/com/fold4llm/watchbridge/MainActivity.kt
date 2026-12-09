package com.fold4llm.watchbridge

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.fold4llm.watchbridge.protocol.AuthKeyHelper
import com.fold4llm.watchbridge.protocol.AuthKeyScanResult
import com.fold4llm.watchbridge.protocol.ParsedWatchFile
import com.fold4llm.watchbridge.protocol.WatchFileKind
import com.fold4llm.watchbridge.protocol.WatchFileParser
import com.fold4llm.watchbridge.protocol.XiaomiProtoCodec
import com.fold4llm.watchbridge.service.WatchBridgeForegroundService
import com.fold4llm.watchbridge.ui.MediaAndTranslateTab
import com.fold4llm.watchbridge.ui.MirroringTab
import com.fold4llm.watchbridge.ui.NotificationsAndMapsTab
import com.fold4llm.watchbridge.ui.UptimeTab
import org.json.JSONObject

private val BgObsidian = Color(0xFF0B0F14)
private val CardSurface = Color(0xFF131A24)
private val CardBorder = Color(0xFF233042)
private val AccentCyan = Color(0xFF38BDF8)
private val AccentEmerald = Color(0xFF34D399)
private val AccentAmber = Color(0xFFFBBF24)
private val AccentRed = Color(0xFFF87171)
private val TextPrimary = Color(0xFFF1F5F9)
private val TextMuted = Color(0xFF94A3B8)

private data class PairedBt(val name: String, val address: String, val isWatch: Boolean)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setTaskDescription(
                android.app.ActivityManager.TaskDescription.Builder()
                    .setLabel("ovniBridge")
                    .setIcon(R.mipmap.ic_launcher)
                    .setPrimaryColor(0xFF0B1220.toInt())
                    .build()
            )
        }
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgObsidian,
                    surface = CardSurface,
                    primary = AccentCyan,
                    secondary = AccentEmerald,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = BgObsidian) {
                    WatchBridgeScreen()
                }
            }
        }
    }
}

@SuppressLint("MissingPermission")
private fun loadPairedDevices(ctx: Context): List<PairedBt> {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
    ) {
        return emptyList()
    }
    val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return emptyList()
    return runCatching {
        adapter.bondedDevices.orEmpty().map { d ->
            val n = d.name ?: d.address
            val watch = n.contains("watch", true) || n.contains("redmi", true) ||
                n.contains("xiaomi", true) || n.contains("band", true)
            PairedBt(name = n, address = d.address, isWatch = watch)
        }.sortedWith(compareByDescending<PairedBt> { it.isWatch }.thenBy { it.name })
    }.getOrDefault(emptyList())
}

private fun readUriFile(ctx: Context, uri: Uri): ParsedWatchFile? {
    return runCatching {
        var name = "archivo.bin"
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = c.getString(idx) ?: name
            }
        }
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
        WatchFileParser.parse(name, bytes)
    }.getOrNull()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WatchBridgeScreen() {
    val ctx = LocalContext.current
    val ioScope = rememberCoroutineScope()
    val client = BridgeApp.instance.velaClient
    val state by client.state.collectAsState()

    val saved = remember { BridgeApp.loadConfig(ctx) }
    var selectedAddr by remember { mutableStateOf(saved.first) }
    var selectedName by remember { mutableStateOf(saved.second) }
    var authKey by remember { mutableStateOf(saved.third) }
    var testText by remember { mutableStateOf("Hola desde Fold4 Watch Bridge") }
    var paired by remember { mutableStateOf(loadPairedDevices(ctx)) }
    var activeTab by remember { mutableIntStateOf(0) } // 0=Conexión, 1=Apps, 2=Esferas, 3=Archivos
    var selectedRawFile by remember { mutableStateOf<ParsedWatchFile?>(null) }
    var fileFeedback by remember { mutableStateOf("") }
    var hasBtPerm by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasBtPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            grants[Manifest.permission.BLUETOOTH_CONNECT] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        paired = loadPairedDevices(ctx)
        if (selectedAddr.isBlank()) {
            paired.firstOrNull { it.isWatch }?.let {
                selectedAddr = it.address
                selectedName = it.name
            }
        }
    }

    // Picker for .rpk installation (off UI thread)
    val rpkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        fileFeedback = "Leyendo paquete .rpk..."
        ioScope.launch(Dispatchers.IO) {
            val parsed = readUriFile(ctx, uri)
            withContext(Dispatchers.Main) {
                if (parsed == null) {
                    fileFeedback = "No se pudo leer el archivo seleccionado."
                } else if (parsed.kind != WatchFileKind.RPK) {
                    fileFeedback = "${parsed.fileName} no contiene manifest.json de app .rpk Vela."
                } else {
                    fileFeedback = "Instalando ${parsed.name} (${parsed.id} v${parsed.versionName})..."
                    client.installRpk(parsed)
                }
            }
        }
    }

    // Picker for watchface installation (off UI thread)
    val watchfacePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        fileFeedback = "Leyendo esfera..."
        ioScope.launch(Dispatchers.IO) {
            val parsed = readUriFile(ctx, uri)
            withContext(Dispatchers.Main) {
                if (parsed == null) {
                    fileFeedback = "No se pudo leer la esfera seleccionada."
                } else if (parsed.kind != WatchFileKind.WATCHFACE) {
                    fileFeedback = "${parsed.fileName} no tiene cabecera de esfera Xiaomi (V2/V3)."
                } else {
                    fileFeedback = "Instalando esfera ${parsed.name} (ID ${parsed.id})..."
                    client.installWatchface(parsed)
                }
            }
        }
    }

    // Picker for universal files tab (off UI thread)
    val anyFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        fileFeedback = "Analizando archivo..."
        ioScope.launch(Dispatchers.IO) {
            val parsed = readUriFile(ctx, uri)
            withContext(Dispatchers.Main) {
                if (parsed != null) {
                    selectedRawFile = parsed
                    fileFeedback = "Detectado: ${parsed.fileName} (${parsed.bytes.size / 1024} KB · ${parsed.kind})"
                } else {
                    fileFeedback = "No se pudo leer el archivo."
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isNotEmpty()) {
            permLauncher.launch(needed.toTypedArray())
        }
        if (selectedAddr.isBlank()) {
            paired.firstOrNull { it.isWatch }?.let {
                selectedAddr = it.address
                selectedName = it.name
            }
        }
    }

    val badgeColor = when {
        state.authenticated && state.activeInterconnectApp.isNotBlank() -> AccentEmerald
        state.authenticated -> AccentCyan
        state.connected -> AccentAmber
        else -> AccentRed
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    "ovniBridge",
                    color = TextPrimary,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Xiaomi Vela · ovniAPP, Esferas, Notifs, Maps, Uptime y Espejo",
                    color = TextMuted,
                    fontSize = 11.sp
                )
            }
            OutlinedButton(
                onClick = {
                    val launch = ctx.packageManager.getLaunchIntentForPackage(BridgeApp.LLM_PACKAGE)
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        ctx.startActivity(launch)
                    }
                },
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("ovniLLM", color = AccentCyan, fontSize = 12.sp)
            }
        }

        // Compact Status + Upload Progress Bar (always visible across tabs)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(badgeColor)
                )
                Text(
                    state.statusText,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
            }
            if (state.activeInterconnectApp.isNotBlank()) {
                Text(
                    "Canal @system.interconnect activo: ${state.activeInterconnectApp}",
                    color = AccentEmerald,
                    fontSize = 11.sp
                )
            }
            if (state.uploadActive || state.uploadLabel.isNotBlank()) {
                Text(
                    if (state.uploadActive) "${state.uploadLabel} (${state.uploadProgress}%)" else state.uploadLabel,
                    color = if (state.uploadActive) AccentCyan else AccentEmerald,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                if (state.uploadActive) {
                    LinearProgressIndicator(
                        progress = { (state.uploadProgress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = AccentCyan,
                        trackColor = BgObsidian
                    )
                }
            }
            if (fileFeedback.isNotBlank()) {
                Text(fileFeedback, color = AccentAmber, fontSize = 11.sp)
            }
        }

        // Horizontally scrollable Tab Bar
        val tabs = listOf(
            "Conexión",
            "Apps (${state.installedRpks.size})",
            "Esferas (${state.installedWatchfaces.size})",
            "Notifs & Maps",
            "Uptime",
            "Archivos",
            "Espejo",
            "Paquetes"
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                .horizontalScroll(rememberScrollState())
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            tabs.forEachIndexed { idx, title ->
                val selected = activeTab == idx
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) AccentCyan.copy(alpha = 0.2f) else Color.Transparent)
                        .clickable { activeTab = idx }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        title,
                        color = if (selected) AccentCyan else TextMuted,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        when (activeTab) {
            0 -> {
                // TAB 0: Conexión & Interconnect & Consola
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardSurface)
                        .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Reloj Bluetooth emparejado", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            "Actualizar",
                            color = AccentCyan,
                            fontSize = 12.sp,
                            modifier = Modifier.clickable { paired = loadPairedDevices(ctx) }
                        )
                    }

                    if (!hasBtPerm) {
                        Text("Falta permiso de Bluetooth cercano.", color = AccentAmber, fontSize = 12.sp)
                    } else if (paired.isEmpty()) {
                        Text("No se encontraron dispositivos emparejados.", color = TextMuted, fontSize = 12.sp)
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            paired.take(8).forEach { dev ->
                                val isSelected = dev.address.equals(selectedAddr, ignoreCase = true)
                                val bg = if (isSelected) AccentCyan.copy(alpha = 0.2f) else BgObsidian
                                val bd = if (isSelected) AccentCyan else CardBorder
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(bg)
                                        .border(1.dp, bd, RoundedCornerShape(10.dp))
                                        .clickable {
                                            selectedAddr = dev.address
                                            selectedName = dev.name
                                            BridgeApp.saveConfig(ctx, selectedAddr, selectedName, authKey)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        "${if (dev.isWatch) "⌚ " else ""}${dev.name}",
                                        color = if (isSelected) AccentCyan else TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }

                    var authScan by remember { mutableStateOf<AuthKeyScanResult?>(null) }
                    OutlinedTextField(
                        value = authKey,
                        onValueChange = {
                            authKey = it.trim()
                            BridgeApp.saveConfig(ctx, selectedAddr, selectedName, authKey)
                        },
                        label = { Text("Auth Key de Xiaomi (32 hex, solo local)") },
                        placeholder = { Text("0x...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentCyan,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        )
                    )

                    OutlinedButton(
                        onClick = {
                            ioScope.launch(Dispatchers.IO) {
                                val res = AuthKeyHelper.scanMiFitness(ctx)
                                withContext(Dispatchers.Main) { authScan = res }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Comprobar AuthKey en Mi Fitness (Gadgetbridge)", color = AccentEmerald, fontSize = 12.sp)
                    }

                    authScan?.let { scan ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(BgObsidian)
                                .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Dispositivo: ${scan.deviceSummary}", color = AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text("Sistema: ${scan.osSummary}", color = TextMuted, fontSize = 11.sp)
                            Text(scan.guidance, color = TextPrimary, fontSize = 11.sp)
                            if (scan.foundKeys.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    scan.foundKeys.forEach { k ->
                                        Button(
                                            onClick = {
                                                authKey = k
                                                BridgeApp.saveConfig(ctx, selectedAddr, selectedName, authKey)
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = BgObsidian),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text("Usar ${k.take(12)}...", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                BridgeApp.saveConfig(ctx, selectedAddr, selectedName, authKey)
                                WatchBridgeForegroundService.connect(ctx, selectedAddr, selectedName.ifBlank { selectedAddr }, authKey)
                            },
                            enabled = selectedAddr.isNotBlank() && authKey.isNotBlank(),
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = BgObsidian),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(if (state.connected) "Reconectar" else "Conectar al reloj", fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = { WatchBridgeForegroundService.disconnect(ctx) },
                            enabled = state.connected || state.authenticated,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Desconectar", color = AccentRed)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { client.launchInterconnectApp(BridgeApp.LLM_PACKAGE) },
                            enabled = state.authenticated,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Abrir Fold4 en reloj", color = AccentEmerald, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                val ping = JSONObject()
                                    .put("type", "status")
                                    .put("state", "ready")
                                    .put("detail", "Conectado por Fold4 Watch Bridge")
                                    .toString()
                                client.sendInterconnectMessage(BridgeApp.LLM_PACKAGE, ping)
                            },
                            enabled = state.authenticated,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Ping", color = AccentCyan, fontSize = 12.sp)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = testText,
                            onValueChange = { testText = it },
                            label = { Text("Mensaje de prueba al reloj") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentCyan,
                                unfocusedBorderColor = CardBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                        Button(
                            onClick = {
                                val payload = JSONObject()
                                    .put("type", "done")
                                    .put("id", System.currentTimeMillis().toString())
                                    .put("text", testText)
                                    .toString()
                                client.sendInterconnectMessage(BridgeApp.LLM_PACKAGE, payload)
                            },
                            enabled = state.authenticated && testText.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = BgObsidian),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Enviar", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            1 -> {
                // TAB 1: Apps .rpk (Install / Launch / Uninstall)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardSurface)
                        .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Gestor de Apps Vela (.rpk)", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text(
                            "Refrescar",
                            color = if (state.authenticated) AccentCyan else TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.clickable(enabled = state.authenticated) { client.requestRpkList() }
                        )
                    }

                    Button(
                        onClick = { rpkPicker.launch(arrayOf("*/*")) },
                        enabled = state.authenticated && !state.uploadActive,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = BgObsidian),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Instalar app .rpk desde archivos...", fontWeight = FontWeight.Bold)
                    }

                    Text(
                        "Selecciona ovniAPP.rpk en Descargas o cualquier app Vela .rpk para instalarla directamente en el reloj.",
                        color = TextMuted,
                        fontSize = 11.sp
                    )

                    if (state.installedRpks.isEmpty()) {
                        Text(
                            if (state.authenticated) "No hay apps .rpk listadas todavía. Pulsa Refrescar." else "Conecta al reloj para ver las apps instaladas.",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    } else {
                        state.installedRpks.forEach { app ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(BgObsidian)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(app.name.ifBlank { app.id }, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text(app.id, color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = { client.launchInterconnectApp(app.id) },
                                        enabled = state.authenticated,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("Abrir", color = AccentEmerald, fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { client.deleteRpk(app.id) },
                                        enabled = state.authenticated && !state.uploadActive,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("Borrar", color = AccentRed, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            2 -> {
                // TAB 2: Esferas (Watchfaces: List / Install / Apply / Delete)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardSurface)
                        .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Gestor de Esferas (Watchfaces)", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text(
                            "Refrescar",
                            color = if (state.authenticated) AccentCyan else TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.clickable(enabled = state.authenticated) { client.requestWatchfaceList() }
                        )
                    }

                    Button(
                        onClick = { watchfacePicker.launch(arrayOf("*/*")) },
                        enabled = state.authenticated && !state.uploadActive,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = BgObsidian),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Instalar esfera (.bin / .face)...", fontWeight = FontWeight.Bold)
                    }

                    if (state.installedWatchfaces.isEmpty()) {
                        Text(
                            if (state.authenticated) "Pulsa Refrescar para cargar las esferas del reloj." else "Conecta al reloj para gestionar sus esferas.",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    } else {
                        state.installedWatchfaces.forEach { wf ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(BgObsidian)
                                    .border(
                                        1.dp,
                                        if (wf.active) AccentEmerald else Color.Transparent,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "${wf.name}${if (wf.active) " · ACTIVA" else ""}",
                                        color = if (wf.active) AccentEmerald else TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        "ID: ${wf.id}${if (wf.canDelete) " · Usuario" else " · Sistema"}",
                                        color = TextMuted,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (!wf.active) {
                                        OutlinedButton(
                                            onClick = { client.setWatchface(wf.id) },
                                            enabled = state.authenticated,
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text("Usar", color = AccentCyan, fontSize = 11.sp)
                                        }
                                    }
                                    if (wf.canDelete && !wf.active) {
                                        OutlinedButton(
                                            onClick = { client.deleteWatchface(wf.id) },
                                            enabled = state.authenticated,
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text("Borrar", color = AccentRed, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            3 -> NotificationsAndMapsTab(authenticated = state.authenticated)
            4 -> UptimeTab()
            5 -> MediaAndTranslateTab(authenticated = state.authenticated)
            6 -> MirroringTab(authenticated = state.authenticated)
            7 -> {
                // TAB 7: Archivos (Universal File Transfer over Xiaomi DataUpload CMD 22)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardSurface)
                        .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Transferencia de archivos al reloj", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(
                        "Autodetecta paquetes .rpk y esferas (.bin / .face), o envía archivos binarios directamente por el canal DataUpload de Xiaomi Vela.",
                        color = TextMuted,
                        fontSize = 12.sp
                    )

                    OutlinedButton(
                        onClick = { anyFilePicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Elegir archivo del teléfono...", color = AccentCyan)
                    }

                    selectedRawFile?.let { file ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(BgObsidian)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(file.fileName, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(
                                "Tipo: ${file.kind} · ID: ${file.id} · ${file.bytes.size} bytes",
                                color = TextMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(Modifier.height(4.dp))
                            when (file.kind) {
                                WatchFileKind.RPK -> {
                                    Button(
                                        onClick = { client.installRpk(file) },
                                        enabled = state.authenticated && !state.uploadActive,
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = BgObsidian)
                                    ) {
                                        Text("Instalar como App .rpk", fontWeight = FontWeight.Bold)
                                    }
                                }
                                WatchFileKind.WATCHFACE -> {
                                    Button(
                                        onClick = { client.installWatchface(file) },
                                        enabled = state.authenticated && !state.uploadActive,
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = BgObsidian)
                                    ) {
                                        Text("Instalar como Esfera", fontWeight = FontWeight.Bold)
                                    }
                                }
                                WatchFileKind.RAW_FILE -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { client.uploadRawFile(XiaomiProtoCodec.UPLOAD_TYPE_RPK, file.bytes, file.fileName) },
                                            enabled = state.authenticated && !state.uploadActive,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Canal RPK", color = AccentCyan, fontSize = 11.sp)
                                        }
                                        OutlinedButton(
                                            onClick = { client.uploadRawFile(XiaomiProtoCodec.UPLOAD_TYPE_WATCHFACE, file.bytes, file.fileName) },
                                            enabled = state.authenticated && !state.uploadActive,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Canal Esfera", color = AccentEmerald, fontSize = 11.sp)
                                        }
                                        OutlinedButton(
                                            onClick = { client.uploadRawFile(XiaomiProtoCodec.UPLOAD_TYPE_NOTIF_ICON, file.bytes, file.fileName) },
                                            enabled = state.authenticated && !state.uploadActive,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Icono", color = AccentAmber, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Live Protocol Console (ONLY visible in Conexión [0] and Paquetes [7])
        if (activeTab == 0 || activeTab == 7) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(CardSurface)
                    .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Consola de protocolo Vela", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                if (state.logs.isEmpty()) {
                    Text("Sin eventos todavía.", color = TextMuted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                } else {
                    state.logs.take(20).forEach { line ->
                        Text(
                            line,
                            color = if (line.contains("ERROR", true) || line.contains("rechazó", true)) AccentRed else TextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 15.sp
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

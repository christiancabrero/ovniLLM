package com.fold4llm.app.watch

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.ParcelUuid
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.fold4llm.app.Fold4LlmApp
import com.fold4llm.app.MainActivity
import com.fold4llm.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class BondedWatchDevice(
    val name: String,
    val address: String,
    val isLikelyWatch: Boolean,
    val majorDeviceClass: Int
)

data class WatchBridgeUiState(
    val enabled: Boolean = false,
    val hasBtPermission: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val bondedDevices: List<BondedWatchDevice> = emptyList(),
    val selectedAddress: String = "",
    val selectedName: String = "",
    val sppListening: Boolean = false,
    val gattRunning: Boolean = false,
    val bleAdvertising: Boolean = false,
    val connectedClientName: String? = null,
    val velaBridgeInstalled: Boolean = false,
    val gadgetbridgeInstalled: Boolean = false,
    val miFitnessInstalled: Boolean = false,
    val activePhase: String = "Inactivo",
    val lastExchange: String = "",
    val logs: List<String> = emptyList()
)

data class WatchIncomingCommand(
    val type: String,          // "prompt", "voice_start", "ping", "cancel", "translate", "audio_file", "bt_rec_*"
    val id: String,
    val text: String,
    val replyMode: String,     // "TEXT", "AUDIO", "BOTH"
    val source: String,        // "BLE", "SPP", "NOTIFICATION", "VELA_BRIDGE"
    val targetLang: String = "",
    val audioBytes: ByteArray? = null,
    val audioExt: String = "aac",
    val micMode: String = "watch"
)

/**
 * Process-wide bus so BroadcastReceivers (watch notification RemoteInput / voice action)
 * can dispatch directly into the active EngineViewModel / WatchBridgeManager.
 */
object WatchBridgeBus {
    @Volatile
    var onCommand: ((WatchIncomingCommand) -> Unit)? = null
}

/**
 * Multi-transport Bluetooth Watch Bridge for Xiaomi smartwatches (e.g., Redmi Watch 6):
 *  1) Bluetooth Classic RFCOMM / SPP JSON server (for Vela / Wear / BT Serial watch apps)
 *  2) BLE GATT Server (Service f41d4000-..., RX write + TX notify chunked UTF-8 JSON)
 *  3) Interactive Notification RemoteInput + HFP/SCO voice trigger (works immediately on
 *     Redmi Watch 6 via HyperOS & Gadgetbridge without needing a signed Vela store app)
 */
class WatchBridgeManager(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val btAdapter: BluetoothAdapter? get() = btManager?.adapter

    private val _state = MutableStateFlow(WatchBridgeUiState())
    val state: StateFlow<WatchBridgeUiState> = _state.asStateFlow()

    private var commandHandler: ((WatchIncomingCommand) -> Unit)? = null

    // RFCOMM / SPP state
    private var sppJob: Job? = null
    private var serverSocket: BluetoothServerSocket? = null
    @Volatile
    private var activeSppSocket: BluetoothSocket? = null
    @Volatile
    private var activeSppOut: OutputStream? = null

    // BLE GATT Server + Advertiser state
    private var gattServer: BluetoothGattServer? = null
    private var txCharacteristic: BluetoothGattCharacteristic? = null
    private val gattSubscribedDevices = mutableSetOf<BluetoothDevice>()
    private val gattRxBuffer = StringBuilder()
    private var bleAdvertiser: BluetoothLeAdvertiser? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var watchNotifSeq = 0

    private val largeIconBmp: Bitmap? by lazy {
        runCatching {
            val d = ContextCompat.getDrawable(context, R.mipmap.ic_launcher) ?: return@runCatching null
            val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            d.setBounds(0, 0, c.width, c.height)
            d.draw(c)
            bmp
        }.getOrNull()
    }

    init {
        refreshEnvironment()
    }

    fun setCommandHandler(handler: (WatchIncomingCommand) -> Unit) {
        commandHandler = handler
        WatchBridgeBus.onCommand = handler
    }

    fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshEnvironment(selectedAddress: String = _state.value.selectedAddress, selectedName: String = _state.value.selectedName) {
        val hasPerm = hasBluetoothConnectPermission()
        val adapter = btAdapter
        val btOn = adapter?.isEnabled == true
        val velaInstalled = isPackageInstalled("com.fold4llm.watchbridge")
        val gbInstalled = isPackageInstalled("nodomain.freeyourgadget.gadgetbridge")
        val miFitInstalled = isPackageInstalled("com.xiaomi.wearable") || isPackageInstalled("com.mi.health")

        val devices = if (hasPerm && adapter != null) {
            runCatching {
                adapter.bondedDevices.orEmpty().map { dev ->
                    val devName = dev.name ?: dev.address
                    val major = dev.bluetoothClass?.majorDeviceClass ?: 0
                    val likelyWatch = devName.contains("watch", ignoreCase = true) ||
                        devName.contains("band", ignoreCase = true) ||
                        devName.contains("redmi", ignoreCase = true) ||
                        devName.contains("xiaomi", ignoreCase = true) ||
                        devName.contains("mi ", ignoreCase = true) ||
                        major == android.bluetooth.BluetoothClass.Device.Major.WEARABLE
                    BondedWatchDevice(
                        name = devName,
                        address = dev.address,
                        isLikelyWatch = likelyWatch,
                        majorDeviceClass = major
                    )
                }.sortedWith(compareByDescending<BondedWatchDevice> { it.isLikelyWatch }.thenBy { it.name })
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        // Auto-select paired Redmi/Xiaomi Watch if none chosen yet
        val resolvedAddr = selectedAddress.ifBlank {
            devices.firstOrNull { it.isLikelyWatch }?.address.orEmpty()
        }
        val resolvedName = selectedName.ifBlank {
            devices.firstOrNull { it.address == resolvedAddr }?.name.orEmpty()
        }

        _state.update {
            it.copy(
                hasBtPermission = hasPerm,
                bluetoothEnabled = btOn,
                bondedDevices = devices,
                selectedAddress = resolvedAddr,
                selectedName = resolvedName,
                velaBridgeInstalled = velaInstalled,
                gadgetbridgeInstalled = gbInstalled,
                miFitnessInstalled = miFitInstalled
            )
        }
    }

    fun selectDevice(address: String, name: String) {
        _state.update { it.copy(selectedAddress = address, selectedName = name) }
        appendLog("Reloj vinculado seleccionado: $name ($address)")
    }

    @SuppressLint("MissingPermission")
    fun startBridge(selectedAddress: String, selectedName: String) {
        refreshEnvironment(selectedAddress, selectedName)
        if (_state.value.velaBridgeInstalled) {
            // VelaBridge owns the single Xiaomi Vela SPP V2 connection 24/7 — do NOT open duplicate BT sockets!
            stopBleAdvertising()
            sppJob?.cancel()
            runCatching { serverSocket?.close() }
            runCatching { gattServer?.close() }
            gattServer = null
            _state.update {
                it.copy(
                    enabled = true,
                    sppListening = false,
                    gattRunning = false,
                    bleAdvertising = false,
                    connectedClientName = "VelaBridge",
                    activePhase = "Enlazado vía VelaBridge (sin duplicar BT)"
                )
            }
            appendLog("Conexión delegada a VelaBridge por IPC (sin sockets BT duplicados).")
            return
        }
        if (!hasBluetoothConnectPermission()) {
            _state.update { it.copy(enabled = false, activePhase = "Falta permiso Bluetooth") }
            appendLog("Permiso BLUETOOTH_CONNECT requerido para iniciar bridge.")
            return
        }
        val adapter = btAdapter
        if (adapter == null || !adapter.isEnabled) {
            _state.update { it.copy(enabled = false, activePhase = "Bluetooth desactivado") }
            appendLog("Activa Bluetooth para iniciar el Watch Bridge.")
            return
        }

        _state.update { it.copy(enabled = true, activePhase = "Bridge activo · Anunciando BLE") }
        startSppServer(adapter)
        startGattServer()
        startBleAdvertising(adapter)
        postWatchAssistantNotification(
            title = "Fold4 LLM listo en reloj",
            body = "Responde aquí o pulsa 'Voz reloj' para preguntar al modelo local.",
            isReply = false
        )
        appendLog("Watch Bridge iniciado (BLE Advertise + GATT + SPP).")
    }

    @SuppressLint("MissingPermission")
    private fun startBleAdvertising(adapter: BluetoothAdapter) {
        val adv = adapter.bluetoothLeAdvertiser
        if (adv == null) {
            appendLog("BLE Advertise no soportado en este adaptador.")
            return
        }
        stopBleAdvertising()
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()
        val scanResp = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .build()
        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                _state.update { it.copy(bleAdvertising = true) }
                appendLog("BLE Advertising activo (UUID f41d4000 visible para Redmi Watch 6).")
            }
            override fun onStartFailure(errorCode: Int) {
                _state.update { it.copy(bleAdvertising = false) }
                appendLog("BLE Advertising error código=$errorCode")
            }
        }
        bleAdvertiser = adv
        advertiseCallback = cb
        runCatching { adv.startAdvertising(settings, data, scanResp, cb) }
            .onFailure { t -> appendLog("BLE Advertise fallo: ${t.message}") }
    }

    @SuppressLint("MissingPermission")
    private fun stopBleAdvertising() {
        runCatching {
            val cb = advertiseCallback
            if (cb != null) bleAdvertiser?.stopAdvertising(cb)
        }
        advertiseCallback = null
        bleAdvertiser = null
        _state.update { it.copy(bleAdvertising = false) }
    }

    fun stopBridge() {
        stopBleAdvertising()
        sppJob?.cancel()
        sppJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { activeSppSocket?.close() }
        activeSppSocket = null
        activeSppOut = null

        runCatching { gattServer?.close() }
        gattServer = null
        txCharacteristic = null
        gattSubscribedDevices.clear()

        cancelWatchNotification()
        _state.update {
            it.copy(
                enabled = false,
                sppListening = false,
                gattRunning = false,
                connectedClientName = null,
                activePhase = "Inactivo"
            )
        }
        appendLog("Watch Bridge detenido.")
    }

    @SuppressLint("MissingPermission")
    private fun startSppServer(adapter: BluetoothAdapter) {
        sppJob?.cancel()
        sppJob = scope.launch {
            runCatching {
                val srv = adapter.listenUsingRfcommWithServiceRecord("Fold4MoELLMBridge", SERVICE_UUID)
                serverSocket = srv
                _state.update { it.copy(sppListening = true) }
                appendLog("Servidor RFCOMM/SPP escuchando (${SERVICE_UUID.toString().take(8)}...)")

                while (isActive) {
                    val sock = runCatching { srv.accept() }.getOrNull() ?: break
                    val remoteName = runCatching { sock.remoteDevice?.name ?: sock.remoteDevice?.address }.getOrNull() ?: "Watch BT"
                    activeSppSocket = sock
                    activeSppOut = sock.outputStream
                    _state.update {
                        it.copy(
                            connectedClientName = remoteName,
                            activePhase = "Conectado SPP: $remoteName"
                        )
                    }
                    appendLog("Cliente SPP conectado: $remoteName")
                    sendJsonToWatch(
                        JSONObject()
                            .put("type", "status")
                            .put("state", "idle")
                            .put("detail", "Conectado a Fold4 MoE LLM")
                    )

                    runCatching {
                        val reader = BufferedReader(InputStreamReader(sock.inputStream, Charsets.UTF_8))
                        while (isActive) {
                            val line = reader.readLine() ?: break
                            handleRawJsonLine(line, source = "SPP")
                        }
                    }

                    runCatching { sock.close() }
                    activeSppSocket = null
                    activeSppOut = null
                    _state.update { it.copy(connectedClientName = null, activePhase = "Bridge activo · Esperando reloj") }
                    appendLog("Cliente SPP desconectado: $remoteName")
                }
            }.onFailure { t ->
                _state.update { it.copy(sppListening = false) }
                appendLog("SPP aviso: ${t.message}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGattServer() {
        val mgr = btManager ?: return
        runCatching {
            gattServer?.close()
            val callback = object : BluetoothGattServerCallback() {
                override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                    val name = runCatching { device.name ?: device.address }.getOrDefault(device.address)
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        _state.update {
                            it.copy(
                                connectedClientName = name,
                                activePhase = "Conectado BLE: $name"
                            )
                        }
                        appendLog("Cliente BLE GATT conectado: $name")
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        gattSubscribedDevices.remove(device)
                        _state.update {
                            it.copy(
                                connectedClientName = if (activeSppSocket != null) it.connectedClientName else null,
                                activePhase = "Bridge activo · Esperando reloj"
                            )
                        }
                        appendLog("Cliente BLE GATT desconectado: $name")
                    }
                }

                override fun onCharacteristicWriteRequest(
                    device: BluetoothDevice,
                    requestId: Int,
                    characteristic: BluetoothGattCharacteristic,
                    preparedWrite: Boolean,
                    responseNeeded: Boolean,
                    offset: Int,
                    value: ByteArray?
                ) {
                    if (characteristic.uuid == CHAR_RX_UUID && value != null) {
                        val piece = String(value, Charsets.UTF_8)
                        synchronized(gattRxBuffer) {
                            gattRxBuffer.append(piece)
                            while (true) {
                                val nl = gattRxBuffer.indexOf("\n")
                                if (nl < 0) {
                                    // Also allow single complete JSON packet without newline
                                    val candidate = gattRxBuffer.toString().trim()
                                    if (candidate.startsWith("{") && candidate.endsWith("}")) {
                                        gattRxBuffer.clear()
                                        handleRawJsonLine(candidate, source = "BLE")
                                    }
                                    break
                                }
                                val line = gattRxBuffer.substring(0, nl).trim()
                                gattRxBuffer.delete(0, nl + 1)
                                if (line.isNotEmpty()) {
                                    handleRawJsonLine(line, source = "BLE")
                                }
                            }
                        }
                    }
                    if (responseNeeded) {
                        gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                    }
                }

                override fun onDescriptorWriteRequest(
                    device: BluetoothDevice,
                    requestId: Int,
                    descriptor: BluetoothGattDescriptor,
                    preparedWrite: Boolean,
                    responseNeeded: Boolean,
                    offset: Int,
                    value: ByteArray?
                ) {
                    if (descriptor.uuid == CCCD_UUID) {
                        val enable = value != null && value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                        if (enable) gattSubscribedDevices.add(device) else gattSubscribedDevices.remove(device)
                        appendLog("BLE TX Notify ${if (enable) "activado" else "desactivado"} por ${device.address}")
                    }
                    if (responseNeeded) {
                        gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                    }
                }
            }

            val srv = mgr.openGattServer(context, callback) ?: return@runCatching
            val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)

            val txChar = BluetoothGattCharacteristic(
                CHAR_TX_UUID,
                BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ
            )
            txChar.addDescriptor(
                BluetoothGattDescriptor(
                    CCCD_UUID,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
            )
            val rxChar = BluetoothGattCharacteristic(
                CHAR_RX_UUID,
                BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
            )

            service.addCharacteristic(txChar)
            service.addCharacteristic(rxChar)
            srv.addService(service)

            gattServer = srv
            txCharacteristic = txChar
            _state.update { it.copy(gattRunning = true) }
            appendLog("BLE GATT Server activo (Service f41d4000)")
        }.onFailure { t ->
            _state.update { it.copy(gattRunning = false) }
            appendLog("BLE GATT aviso: ${t.message}")
        }
    }

    private fun handleRawJsonLine(raw: String, source: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        runCatching {
            val obj = JSONObject(trimmed)
            val type = obj.optString("type", "prompt").lowercase(Locale.ROOT)
            val id = obj.optString("id", System.currentTimeMillis().toString())
            val text = obj.optString("text", "")
            val reply = obj.optString("reply", "BOTH").uppercase(Locale.ROOT)
            val cmd = WatchIncomingCommand(type = type, id = id, text = text, replyMode = reply, source = source)
            appendLog("[$source -> Teléfono] type=$type ${if (text.isNotBlank()) "\"${text.take(40)}\"" else ""}")
            commandHandler?.invoke(cmd)
        }.onFailure {
            // Plain text fallback over BT Serial
            val cmd = WatchIncomingCommand(
                type = "prompt",
                id = System.currentTimeMillis().toString(),
                text = trimmed,
                replyMode = "BOTH",
                source = source
            )
            appendLog("[$source texto] \"${trimmed.take(40)}\"")
            commandHandler?.invoke(cmd)
        }
    }

    @SuppressLint("MissingPermission")
    fun sendJsonToWatch(payload: JSONObject) {
        val jsonStr = payload.toString()
        val lineBytes = (jsonStr + "\n").toByteArray(Charsets.UTF_8)

        // 0. Forward to standalone Fold4 Watch Bridge (Xiaomi Vela @system.interconnect)
        runCatching {
            val bridgeIntent = Intent("com.fold4llm.watchbridge.INTERCONNECT_OUT").apply {
                setPackage("com.fold4llm.watchbridge")
                putExtra("pkg", "com.fold4llm.app")
                putExtra("payload", jsonStr)
            }
            context.sendBroadcast(bridgeIntent)
        }

        // 1. Send over RFCOMM/SPP if connected
        activeSppOut?.let { out ->
            runCatching {
                out.write(lineBytes)
                out.flush()
            }
        }

        // 2. Send over BLE GATT Notify in MTU-safe chunks (180 bytes)
        val srv = gattServer
        val tx = txCharacteristic
        if (srv != null && tx != null && gattSubscribedDevices.isNotEmpty()) {
            val chunkSize = 180
            var offset = 0
            while (offset < lineBytes.size) {
                val end = (offset + chunkSize).coerceAtMost(lineBytes.size)
                val slice = lineBytes.copyOfRange(offset, end)
                gattSubscribedDevices.toList().forEach { dev ->
                    runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            srv.notifyCharacteristicChanged(dev, tx, false, slice)
                        } else {
                            @Suppress("DEPRECATION")
                            tx.value = slice
                            @Suppress("DEPRECATION")
                            srv.notifyCharacteristicChanged(dev, tx, false)
                        }
                    }
                }
                offset = end
            }
        }
    }

    fun sendStatus(stateLabel: String, modelName: String) {
        _state.update { it.copy(activePhase = stateLabel) }
        sendJsonToWatch(
            JSONObject()
                .put("type", "status")
                .put("state", stateLabel)
                .put("model", modelName)
        )
    }

    fun sendTranscript(id: String, transcript: String) {
        sendJsonToWatch(
            JSONObject()
                .put("type", "transcript")
                .put("id", id)
                .put("text", transcript)
        )
    }

    fun sendStreamChunk(id: String, chunk: String) {
        if (chunk.isEmpty()) return
        sendJsonToWatch(
            JSONObject()
                .put("type", "chunk")
                .put("id", id)
                .put("text", chunk)
        )
    }

    @Volatile
    var lastFullAnswer: String = ""
        private set

    @Volatile
    var lastCodeBlock: String = ""
        private set

    @Volatile
    var lastCodeExt: String = "txt"
        private set

    fun sendFinalResponse(
        id: String,
        question: String,
        answer: String,
        tokPerSec: Double,
        sendWatchNotification: Boolean
    ) {
        val cleanAnswer = answer.trim()
        lastFullAnswer = cleanAnswer

        // Extract fenced code block if present (```lang\n...\n```)
        val codeRx = Regex("```([a-zA-Z0-9_+-]*)\\s*\\n([\\s\\S]*?)```")
        val codeMatch = codeRx.find(cleanAnswer)
        val hasCode = codeMatch != null
        if (codeMatch != null) {
            val lang = codeMatch.groupValues[1].lowercase(Locale.ROOT)
            lastCodeBlock = codeMatch.groupValues[2].trim()
            lastCodeExt = when (lang) {
                "html", "htm" -> "html"
                "json" -> "json"
                "csv" -> "csv"
                "py", "python" -> "py"
                "js", "javascript" -> "js"
                "kt", "kotlin" -> "kt"
                "sh", "bash" -> "sh"
                else -> "txt"
            }
        } else {
            lastCodeBlock = ""
            lastCodeExt = "txt"
        }

        // Detect image / mp3 / text file references in reply context
        val hasImg = cleanAnswer.contains(".png", true) || cleanAnswer.contains(".jpg", true) || cleanAnswer.contains("[IMAGE:", true)
        val hasMp3 = cleanAnswer.contains(".mp3", true) || cleanAnswer.contains("[MP3:", true)
        val hasTextFile = cleanAnswer.length > 650 || cleanAnswer.contains("[FILE:", true)

        // Safe MTU preview (<= 600 chars so Vela interconnect NEVER drops the packet!)
        val maxPreview = 600
        val truncated = cleanAnswer.length > maxPreview
        val preview = if (truncated) cleanAnswer.take(maxPreview) + "..." else cleanAnswer

        sendJsonToWatch(
            JSONObject()
                .put("type", "done")
                .put("id", id)
                .put("text", preview)
                .put("truncated", truncated)
                .put("totalLen", cleanAnswer.length)
                .put("hasCode", hasCode)
                .put("codeExt", lastCodeExt)
                .put("hasImg", hasImg)
                .put("hasMp3", hasMp3)
                .put("hasText", hasTextFile)
                .put("tok_s", String.format(Locale.US, "%.1f", tokPerSec))
        )
        _state.update {
            it.copy(
                activePhase = "Bridge activo · Respuesta enviada",
                lastExchange = "Q: ${question.take(48)} → A: ${cleanAnswer.take(90)}"
            )
        }
        appendLog("[Teléfono -> Reloj] ${cleanAnswer.length} chars (preview=${preview.length}, code=$hasCode)")

        if (sendWatchNotification) {
            val watchBody = cleanAnswer.take(420)
            postWatchAssistantNotification(
                title = "ovniLLM · ${question.take(36)}",
                body = watchBody,
                isReply = true
            )
        }
    }

    fun sendFileViaBridge(fileName: String, kind: String, bytes: ByteArray) {
        runCatching {
            val outDir = java.io.File(context.cacheDir, "watch_out").apply { mkdirs() }
            val f = java.io.File(outDir, fileName)
            f.writeBytes(bytes)
            // Also copy to external cache so ovniBridge can read cleanly if needed, or pass bytes directly if < 200KB
            val intent = Intent("com.fold4llm.watchbridge.SEND_FILE").apply {
                setPackage("com.fold4llm.watchbridge")
                putExtra("name", fileName)
                putExtra("kind", kind)
                if (bytes.size <= 250_000) {
                    putExtra("bytes", bytes)
                } else {
                    putExtra("path", f.absolutePath)
                }
            }
            context.sendBroadcast(intent)
        }
    }

    fun postWatchAssistantNotification(title: String, body: String, isReply: Boolean) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        val openIntent = PendingIntent.getActivity(
            context,
            30,
            Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val remoteInput = RemoteInput.Builder(KEY_WATCH_TEXT_REPLY)
            .setLabel("Preguntar al LLM local...")
            .build()

        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            31,
            Intent(context, WatchReplyReceiver::class.java).apply { action = ACTION_WATCH_REPLY },
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val voiceTriggerIntent = PendingIntent.getBroadcast(
            context,
            32,
            Intent(context, WatchReplyReceiver::class.java).apply { action = ACTION_WATCH_VOICE_TRIGGER },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_stat_fold4_png,
            "Responder / Preguntar",
            replyPendingIntent
        ).addRemoteInput(remoteInput).build()

        val voiceAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_btn_speak_now,
            "Voz reloj",
            voiceTriggerIntent
        ).build()

        val notifId = if (isReply) {
            watchNotifSeq = (watchNotifSeq + 1) % 50
            WATCH_NOTIF_ID + 1 + watchNotifSeq
        } else {
            WATCH_NOTIF_ID
        }

        val notif = NotificationCompat.Builder(context, Fold4LlmApp.CHANNEL_WATCH)
            .setSmallIcon(R.drawable.ic_stat_fold4_png)
            .setLargeIcon(largeIconBmp)
            .setColor(0xFF38BDF8.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openIntent)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setOngoing(false)
            .setOnlyAlertOnce(false)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .addAction(replyAction)
            .addAction(voiceAction)
            .build()

        nm.notify(notifId, notif)
        appendLog("Notificación enviada (id=$notifId) -> $title")
    }

    private fun cancelWatchNotification() {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm?.cancel(WATCH_NOTIF_ID)
    }

    private fun isPackageInstalled(pkg: String): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(pkg, 0)
            }
            true
        }.getOrDefault(false)
    }

    private fun appendLog(msg: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _state.update { st ->
            st.copy(logs = (listOf("[$ts] $msg") + st.logs).take(14))
        }
    }

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("f41d4000-1111-4000-8000-00805f9b34fb")
        val CHAR_TX_UUID: UUID = UUID.fromString("f41d4001-1111-4000-8000-00805f9b34fb")
        val CHAR_RX_UUID: UUID = UUID.fromString("f41d4002-1111-4000-8000-00805f9b34fb")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        const val WATCH_NOTIF_ID = 4003
        const val KEY_WATCH_TEXT_REPLY = "fold4_watch_text_reply"
        const val ACTION_WATCH_REPLY = "com.fold4llm.app.WATCH_REPLY"
        const val ACTION_WATCH_VOICE_TRIGGER = "com.fold4llm.app.WATCH_VOICE_TRIGGER"
    }
}

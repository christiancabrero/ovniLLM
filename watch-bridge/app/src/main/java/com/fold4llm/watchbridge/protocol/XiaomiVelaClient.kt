package com.fold4llm.watchbridge.protocol

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.os.Build
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32

data class WatchBridgeState(
    val connected: Boolean = false,
    val authenticated: Boolean = false,
    val protocolVersion: Int = 0,
    val statusText: String = "Desconectado",
    val deviceName: String = "",
    val deviceAddress: String = "",
    val installedRpks: List<WatchRpkApp> = emptyList(),
    val installedWatchfaces: List<WatchFaceItem> = emptyList(),
    val activeInterconnectApp: String = "",
    val lastWatchMessage: String = "",
    val uploadActive: Boolean = false,
    val uploadProgress: Int = 0,
    val uploadLabel: String = "",
    val logs: List<String> = emptyList()
)

/**
 * Direct Bluetooth Classic RFCOMM SPP client implementing Xiaomi Vela Protobuf V2 +
 * AuthKey AES-128-CCM/CTR encryption + @system.interconnect (COMMAND_TYPE = 20).
 */
class XiaomiVelaClient(
    private val onInterconnectIncoming: (appId: String, payloadUtf8: String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(WatchBridgeState())
    val state: StateFlow<WatchBridgeState> = _state.asStateFlow()

    private val crypto = XiaomiCrypto()
    private val rxBuf = ByteArrayOutputStream()
    private var readJob: Job? = null
    @Volatile
    private var socket: BluetoothSocket? = null
    @Volatile
    private var outStream: OutputStream? = null

    private var authKeyBytes = ByteArray(16)
    private var phoneNonce = ByteArray(16)
    private var useV2 = false
    private var v2SessionStarted = false
    @Volatile
    private var autoReconnect = false
    private val txSeq = AtomicInteger(0)
    private val writeLock = Any()

    // Queued messages waiting for CMD_RPK_LAUNCHED (20, 6)
    private val pendingInterconnectPayloads = mutableMapOf<String, MutableList<ByteArray>>()

    // Active file / RPK / watchface upload state
    private var uploadJob: Job? = null
    private var keepAliveJob: Job? = null
    private var chunkSendJob: Job? = null
    @Volatile
    private var pendingUploadType: Byte = 0
    @Volatile
    private var pendingUploadBytes: ByteArray? = null
    @Volatile
    private var pendingUploadLabel: String = ""
    @Volatile
    private var pendingWatchfaceIdToActivate: String? = null
    @Volatile
    private var awaitingAckSeq: Int = -1
    @Volatile
    private var awaitingAckDeferred: CompletableDeferred<Boolean>? = null

    @SuppressLint("MissingPermission")
    fun connect(adapter: BluetoothAdapter, address: String, name: String, authKeyHex: String) {
        val parsedKey = XiaomiCrypto.parseHexAuthKey(authKeyHex)
        if (parsedKey == null) {
            log("Auth Key inválida (debe tener 32 dígitos hexadecimales).")
            _state.update { it.copy(statusText = "Auth Key inválida") }
            return
        }
        disconnect()
        autoReconnect = true
        authKeyBytes = parsedKey

        readJob = scope.launch {
            while (isActive && autoReconnect) {
                crypto.authenticated = false
                useV2 = false
                v2SessionStarted = false
                txSeq.set(0)
                rxBuf.reset()

                _state.update {
                    it.copy(
                        connected = false,
                        authenticated = false,
                        protocolVersion = 0,
                        deviceName = name,
                        deviceAddress = address,
                        statusText = "Conectando SPP a $name..."
                    )
                }
                log("Conectando RFCOMM SPP a $name ($address)...")

                runCatching {
                    val dev = adapter.getRemoteDevice(address)
                    val sock = dev.createRfcommSocketToServiceRecord(SPP_UUID)
                    runCatching { adapter.cancelDiscovery() }
                    sock.connect()
                    socket = sock
                    outStream = sock.outputStream
                    _state.update { it.copy(connected = true, statusText = "SPP conectado · Negociando V2...") }
                    log("Socket SPP abierto. Enviando sonda de versión V1...")

                    // Send V1 Version Probe: BA DC FE | ch=0 | flags=C0 | len=03 00 | op=0 | ser=0 | dt=0 | EF
                    writeRaw(
                        byteArrayOf(
                            0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte(),
                            0x00, 0xC0.toByte(), 0x03, 0x00,
                            0x00, 0x00, 0x00,
                            0xEF.toByte()
                        )
                    )

                    val input = sock.inputStream
                    val tmp = ByteArray(2048)
                    while (isActive && autoReconnect) {
                        val n = input.read(tmp)
                        if (n <= 0) break
                        rxBuf.write(tmp, 0, n)
                        drainRxBuffer()
                    }
                }.onFailure { t ->
                    log("Desconectado / Error SPP: ${t.message}")
                }
                cleanupConnection()
                if (isActive && autoReconnect) {
                    _state.update { it.copy(statusText = "Reconectando en 3s...") }
                    delay(3500L)
                }
            }
        }
    }

    fun disconnect() {
        autoReconnect = false
        readJob?.cancel()
        readJob = null
        cleanupConnection()
    }

    private fun cleanupConnection() {
        keepAliveJob?.cancel()
        keepAliveJob = null
        chunkSendJob?.cancel()
        chunkSendJob = null
        uploadJob?.cancel()
        uploadJob = null
        awaitingAckDeferred?.complete(false)
        runCatching { socket?.close() }
        socket = null
        outStream = null
        crypto.authenticated = false
        useV2 = false
        v2SessionStarted = false
        _state.update {
            it.copy(
                connected = false,
                authenticated = false,
                statusText = "Desconectado",
                activeInterconnectApp = ""
            )
        }
    }

    private fun writeRaw(bytes: ByteArray) {
        synchronized(writeLock) {
            runCatching {
                outStream?.write(bytes)
                outStream?.flush()
            }.onFailure { t ->
                log("Error escribiendo SPP: ${t.message}")
            }
        }
    }

    private fun drainRxBuffer() {
        while (true) {
            val data = rxBuf.toByteArray()
            if (data.isEmpty()) return

            if (!useV2) {
                // Parse SPP V1 frame: BA DC FE | ch(1) | flags(1) | lenLE(2) | op(1) | ser(1) | dt(1) | payload(len-3) | EF
                val idx = findBytes(data, byteArrayOf(0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte()))
                if (idx < 0) {
                    if (data.size > 4) dropBytes(data.size - 3)
                    return
                }
                if (idx > 0) {
                    dropBytes(idx)
                    continue
                }
                if (data.size < 11) return
                val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                val lenField = bb.getShort(5).toInt() and 0xFFFF
                val totalLen = 3 + 1 + 1 + 2 + lenField + 1 // preamble(3)+ch(1)+flags(1)+len(2)+body(lenField)+EF(1)
                if (data.size < totalLen) return
                val rawCh = data[3].toInt() and 0x0F
                val payloadLen = (lenField - 3).coerceAtLeast(0)
                val payload = data.copyOfRange(10, 10 + payloadLen)
                dropBytes(totalLen)

                if (rawCh == 0) {
                    val ver = if (payload.isNotEmpty()) payload[0].toInt() and 0xFF else 1
                    log("Versión SPP del reloj: v$ver (payload=${payload.joinToString(" ") { "%02X".format(it) }})")
                    _state.update { it.copy(protocolVersion = ver) }
                    if (ver >= 2) {
                        useV2 = true
                        startV2Session()
                    } else {
                        log("Protocolo V1 detectado; iniciando handshake...")
                    }
                }
            } else {
                // Parse SPP V2 frame: A5 A5 | type(1) | seq(1) | lenLE(2) | crc16LE(2) | payload(len)
                val idx = findBytes(data, byteArrayOf(0xA5.toByte(), 0xA5.toByte()))
                if (idx < 0) {
                    if (data.size > 2) dropBytes(data.size - 1)
                    return
                }
                if (idx > 0) {
                    dropBytes(idx)
                    continue
                }
                if (data.size < 8) return
                val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                val pktType = data[2].toInt() and 0x0F
                val seq = data[3].toInt() and 0xFF
                val payloadLen = bb.getShort(4).toInt() and 0xFFFF
                val givenCrc = bb.getShort(6).toInt() and 0xFFFF
                val totalLen = 8 + payloadLen
                if (data.size < totalLen) return
                val payload = data.copyOfRange(8, totalLen)
                dropBytes(totalLen)

                val calcCrc = XiaomiCrypto.crc16SppV2(payload)
                if (calcCrc != givenCrc) {
                    log("CRC V2 mismatch (got=%04X calc=%04X)".format(givenCrc, calcCrc))
                    continue
                }
                handleV2Packet(pktType, seq, payload)
            }
        }
    }

    private fun startV2Session() {
        val cfgPayload = byteArrayOf(
            0x01, // OPCODE_START_SESSION_REQUEST
            0x01, 0x03, 0x00, 0x01, 0x00, 0x00,       // VERSION = 1.0.0
            0x02, 0x02, 0x00, 0x00, 0xFC.toByte(),    // MAX_PACKET_SIZE = 64512
            0x03, 0x02, 0x00, 0x20, 0x00,             // TX_WIN = 32
            0x04, 0x02, 0x00, 0x10, 0x27              // SEND_TIMEOUT = 10000 ms
        )
        sendV2Frame(pktType = 2, seq = 0, payload = cfgPayload)
        log("SPP V2 SessionConfig enviado...")
    }

    private fun sendV2Frame(pktType: Int, seq: Int, payload: ByteArray) {
        val crc = XiaomiCrypto.crc16SppV2(payload)
        val bb = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(0xA5.toByte())
        bb.put(0xA5.toByte())
        bb.put((pktType and 0x0F).toByte())
        bb.put((seq and 0xFF).toByte())
        bb.putShort(payload.size.toShort())
        bb.putShort(crc.toShort())
        bb.put(payload)
        writeRaw(bb.array())
    }

    private fun sendV2Protobuf(protoBytes: ByteArray, encrypted: Boolean) {
        val body = if (encrypted) crypto.encryptV2(protoBytes) else protoBytes
        val payload = ByteArray(2 + body.size)
        payload[0] = 1 // CHANNEL_PROTOBUF
        payload[1] = if (encrypted) 2 else 1 // OPCODE_SEND_ENCRYPTED / PLAINTEXT
        System.arraycopy(body, 0, payload, 2, body.size)
        val seq = txSeq.getAndIncrement() and 0xFF
        sendV2Frame(pktType = 3, seq = seq, payload = payload)
    }

    private fun sendV2DataChunk(chunk: ByteArray, onSeqAssigned: (Int) -> Unit) {
        val payload = ByteArray(2 + chunk.size)
        payload[0] = 2 // CHANNEL_DATA (not encrypted per XiaomiSppPacketV2)
        payload[1] = 1 // OPCODE_SEND_PLAINTEXT
        System.arraycopy(chunk, 0, payload, 2, chunk.size)
        val seq = txSeq.getAndIncrement() and 0xFF
        onSeqAssigned(seq)
        sendV2Frame(pktType = 3, seq = seq, payload = payload)
    }

    private fun handleV2Packet(pktType: Int, seq: Int, payload: ByteArray) {
        when (pktType) {
            2 -> { // SESSION_CONFIG
                val op = if (payload.isNotEmpty()) payload[0].toInt() and 0xFF else 0
                if (op == 2 && !v2SessionStarted) { // OPCODE_START_SESSION_RESPONSE
                    v2SessionStarted = true
                    log("Sesión SPP V2 iniciada. Iniciando AuthKey handshake...")
                    startAuthHandshake()
                }
            }
            1 -> { // ACK
                if (seq == awaitingAckSeq) {
                    awaitingAckDeferred?.complete(true)
                }
            }
            0 -> { // NACK
                log("NACK recibido seq=$seq")
                if (seq == awaitingAckSeq) {
                    awaitingAckDeferred?.complete(false)
                }
            }
            3 -> { // DATA
                // Always ACK incoming data packet
                sendV2Frame(pktType = 1, seq = seq, payload = ByteArray(0))
                if (payload.size < 2) return
                val rawCh = payload[0].toInt() and 0x0F
                val opCode = payload[1].toInt() and 0xFF
                val rawBody = payload.copyOfRange(2, payload.size)
                val clear = if (opCode == 2) crypto.decryptV2(rawBody) else rawBody
                if (rawCh == 1) {
                    handleProtobufCommand(clear)
                }
            }
        }
    }

    private fun startAuthHandshake() {
        phoneNonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val cmd = XiaomiProtoCodec.buildAuthNonceCmd(phoneNonce)
        sendV2Protobuf(cmd, encrypted = false)
        _state.update { it.copy(statusText = "Autenticando con AuthKey...") }
    }

    private fun handleProtobufCommand(bytes: ByteArray) {
        val fields = ProtoReader.parse(bytes)
        val type = fields.firstOrNull { it.number == 1 && it.wireType == 0 }?.varint?.toInt() ?: return
        val subtype = fields.firstOrNull { it.number == 2 && it.wireType == 0 }?.varint?.toInt() ?: -1

        when (type) {
            2 -> { // Xiaomi System (GET_DEVICE_STATUS -> battery % + charging)
                val sysBytes = fields.firstOrNull { it.number == 4 && it.wireType == 2 }?.bytes
                if (sysBytes != null) {
                    val sysFields = ProtoReader.parse(sysBytes)
                    val devStatusBytes = sysFields.firstOrNull { it.number == 2 && it.wireType == 2 }?.bytes
                    if (devStatusBytes != null) {
                        val dsFields = ProtoReader.parse(devStatusBytes)
                        val batBytes = dsFields.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes
                        if (batBytes != null) {
                            val bFields = ProtoReader.parse(batBytes)
                            val cap = bFields.firstOrNull { it.number == 1 }?.varint?.toInt() ?: -1
                            val chg = (bFields.firstOrNull { it.number == 2 }?.varint?.toInt() ?: 0) == 1
                            if (cap in 0..100) {
                                lastBatteryPct = cap
                                lastBatteryCharging = chg
                                pushWatchSysInfo()
                            }
                        }
                    }
                }
            }
            XiaomiProtoCodec.TYPE_AUTH -> {
                val authBytes = fields.firstOrNull { it.number == 3 && it.wireType == 2 }?.bytes
                if (subtype == XiaomiProtoCodec.SUB_AUTH_NONCE && authBytes != null) {
                    val dv = XiaomiProtoCodec.parseDeviceVerify(authBytes)
                    if (dv == null) {
                        log("Auth fallo: DeviceVerify vacío")
                        return
                    }
                    crypto.deriveSessionKeys(authKeyBytes, phoneNonce, dv.nonce)
                    val expectedHmac = crypto.hmacSha256(crypto.decryptionKey, dv.nonce + phoneNonce)
                    if (!expectedHmac.contentEquals(dv.hmac)) {
                        log("ERROR: AuthKey incorrecta (HMAC del reloj no coincide).")
                        _state.update { it.copy(statusText = "AuthKey incorrecta") }
                        disconnect()
                        return
                    }
                    log("HMAC del reloj verificado OK! Enviando AppConfirm...")
                    val region = Locale.getDefault().language.take(2).uppercase(Locale.ROOT).ifBlank { "ES" }
                    val compDev = XiaomiProtoCodec.buildCompanionDevice(Build.VERSION.SDK_INT, Build.MODEL, region)
                    val encInfo = crypto.encryptCcm(compDev, 0)
                    val encNonces = crypto.hmacSha256(crypto.encryptionKey, phoneNonce + dv.nonce)
                    val confirmCmd = XiaomiProtoCodec.buildAuthConfirmCmd(encNonces, encInfo)
                    sendV2Protobuf(confirmCmd, encrypted = false)
                } else if (subtype == XiaomiProtoCodec.SUB_AUTH_CONFIRM) {
                    crypto.authenticated = true
                    _state.update { it.copy(authenticated = true, statusText = "Conectado y cifrado (SPP V2)") }
                    log("¡Autenticado y cifrado con Redmi Watch 6! Solicitando apps .rpk y esferas...")
                    sendV2Protobuf(XiaomiProtoCodec.buildScreenOnOnNotificationsSet(true), encrypted = true)
                    startKeepAliveLoop()
                    requestRpkList()
                    requestWatchfaceList()
                }
            }
            XiaomiProtoCodec.TYPE_WATCHFACE -> {
                val wfBytes = fields.firstOrNull { it.number == 6 && it.wireType == 2 }?.bytes ?: return
                when (subtype) {
                    XiaomiProtoCodec.SUB_WATCHFACE_LIST -> {
                        val faces = XiaomiProtoCodec.parseWatchfaceList(wfBytes)
                        _state.update { it.copy(installedWatchfaces = faces) }
                        log("Esferas en el reloj (${faces.size}): ${faces.joinToString { if (it.active) "${it.name}*" else it.name }}")
                    }
                    XiaomiProtoCodec.SUB_WATCHFACE_SET -> {
                        log("Esfera activada en el reloj.")
                        requestWatchfaceList()
                    }
                    XiaomiProtoCodec.SUB_WATCHFACE_DELETE -> {
                        log("Esfera eliminada del reloj.")
                        requestWatchfaceList()
                    }
                    XiaomiProtoCodec.SUB_WATCHFACE_INSTALL -> {
                        val st = XiaomiProtoCodec.parseWatchfaceInstallStatus(wfBytes)
                        log("Respuesta instalación esfera: status=$st")
                        val bytes = pendingUploadBytes
                        if (st == 0 && bytes != null) {
                            startDataUploadHandshake(XiaomiProtoCodec.UPLOAD_TYPE_WATCHFACE, bytes, pendingUploadLabel)
                        } else {
                            finishUploadState(false, "Reloj rechazó esfera (status=$st)")
                        }
                    }
                }
            }
            XiaomiProtoCodec.TYPE_RPK -> {
                val rpkBytes = fields.firstOrNull { it.number == 22 && it.wireType == 2 }?.bytes ?: return
                when (subtype) {
                    XiaomiProtoCodec.SUB_RPK_LIST -> {
                        val apps = XiaomiProtoCodec.parseRpkList(rpkBytes)
                        _state.update { it.copy(installedRpks = apps) }
                        log("Apps .rpk en el reloj (${apps.size}): ${apps.joinToString { it.id }}")
                        // Auto-open interconnect if com.fold4llm.app is installed
                        apps.firstOrNull { it.id == "com.fold4llm.app" }?.let {
                            if (_state.value.activeInterconnectApp != it.id) {
                                launchInterconnectApp(it.id)
                            }
                        }
                    }
                    XiaomiProtoCodec.SUB_RPK_INSTALL -> {
                        val st = XiaomiProtoCodec.parseRpkInstallStatus(rpkBytes)
                        log("Respuesta instalación .rpk: status=$st")
                        val bytes = pendingUploadBytes
                        if (st == 0 && bytes != null) {
                            startDataUploadHandshake(XiaomiProtoCodec.UPLOAD_TYPE_RPK, bytes, pendingUploadLabel)
                        } else {
                            finishUploadState(false, "Reloj rechazó .rpk (status=$st)")
                        }
                    }
                    XiaomiProtoCodec.SUB_RPK_INSTALLED -> {
                        log("¡App .rpk instalada correctamente en el reloj!")
                        finishUploadState(true, "Instalación .rpk completada")
                        requestRpkList()
                    }
                    XiaomiProtoCodec.SUB_RPK_DELETE -> {
                        log("App .rpk eliminada del reloj.")
                        requestRpkList()
                    }
                    XiaomiProtoCodec.SUB_RPK_LAUNCH, XiaomiProtoCodec.SUB_RPK_CHECK -> {
                        // Watch app is trying to open/verify interconnect to phone -> ACK immediately with SUB_RPK_LAUNCHED!
                        val rpkFields = ProtoReader.parse(rpkBytes)
                        val launchBytes = rpkFields.firstOrNull { it.number == 6 && it.wireType == 2 }?.bytes
                        val targetId = if (launchBytes != null) {
                            val lf = ProtoReader.parse(launchBytes)
                            val appB = lf.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes
                            val fromApp = appB?.let { ProtoReader.parse(it).firstOrNull { f -> f.number == 1 && f.wireType == 2 }?.bytes?.toString(Charsets.UTF_8) }
                            val fromPkg = lf.firstOrNull { it.number == 2 && it.wireType == 2 }?.bytes?.toString(Charsets.UTF_8)
                            fromApp?.ifBlank { fromPkg } ?: fromPkg ?: "com.fold4llm.app"
                        } else {
                            "com.fold4llm.app"
                        }
                        val sha = _state.value.installedRpks.firstOrNull { it.id == targetId }?.sha ?: ByteArray(0)
                        _state.update { it.copy(activeInterconnectApp = targetId) }
                        log("[Reloj -> Bridge] Solicitud interconnect (sub=$subtype) para $targetId -> ACK enviado")
                        sendV2Protobuf(XiaomiProtoCodec.buildRpkLaunchedAck(targetId, sha), encrypted = true)
                    }
                    XiaomiProtoCodec.SUB_RPK_LAUNCHED -> {
                        // REQUEST_PHONE_APP_STATUS (20, 6) from watch -> MUST reply with SYNC_PHONE_APP_STATUS (20, 7, CONNECTED=1)!
                        val app = XiaomiProtoCodec.parseRpkLaunchedApp(rpkBytes)
                        if (app != null) {
                            _state.update { it.copy(activeInterconnectApp = app.id) }
                            val sha = if (app.sha.isNotEmpty()) app.sha else (_state.value.installedRpks.firstOrNull { it.id == app.id }?.sha ?: ByteArray(0))
                            sendV2Protobuf(XiaomiProtoCodec.buildRpkPhoneAppStatus(app.id, sha, status = 1), encrypted = true)
                            log("¡@system.interconnect ABIERTO con ${app.id}! (SYNC_PHONE_APP_STATUS=CONNECTED enviado)")
                            val queued = synchronized(pendingInterconnectPayloads) {
                                pendingInterconnectPayloads.remove(app.id)?.toList().orEmpty()
                            }
                            queued.forEach { p ->
                                sendV2Protobuf(XiaomiProtoCodec.buildRpkMessage(app.id, sha, p), encrypted = true)
                            }
                        }
                    }
                    XiaomiProtoCodec.SUB_RPK_MESSAGE, XiaomiProtoCodec.SUB_RPK_WEAR_MESSAGE -> {
                        // SUB 9 = SEND_WEAR_MESSAGE (watch -> phone)!
                        val msg = XiaomiProtoCodec.parseRpkMessage(rpkBytes)
                        if (msg != null) {
                            val text = msg.payload.toString(Charsets.UTF_8)
                            _state.update { it.copy(lastWatchMessage = "${msg.appId}: $text", activeInterconnectApp = msg.appId) }
                            log("[Reloj -> Bridge] (sub=$subtype, ${msg.appId}): ${text.take(140)}")
                            onInterconnectIncoming(msg.appId, text)
                        }
                    }
                    XiaomiProtoCodec.SUB_RPK_STATE -> {
                        val hex = rpkBytes.joinToString(" ") { "%02X".format(it) }
                        log("[Reloj -> Bridge] RPK subtype=10 (${rpkBytes.size}B: $hex) -> enviando ACK OPEN")
                        sendV2Protobuf(XiaomiProtoCodec.buildRpkStateAck(), encrypted = true)
                        val activeId = _state.value.activeInterconnectApp.ifBlank { "com.fold4llm.app" }
                        val sha = _state.value.installedRpks.firstOrNull { it.id == activeId }?.sha ?: ByteArray(0)
                        sendV2Protobuf(XiaomiProtoCodec.buildRpkLaunchedAck(activeId, sha), encrypted = true)
                    }
                    else -> {
                        val hex = rpkBytes.joinToString(" ") { "%02X".format(it) }
                        log("[Reloj -> Bridge] RPK subtype=$subtype (${rpkBytes.size}B: $hex)")
                    }
                }
            }
            XiaomiProtoCodec.TYPE_DATA_UPLOAD -> {
                val duBytes = fields.firstOrNull { it.number == 24 && it.wireType == 2 }?.bytes ?: return
                if (subtype == XiaomiProtoCodec.SUB_UPLOAD_START) {
                    val ack = XiaomiProtoCodec.parseDataUploadAck(duBytes)
                    if (ack == null || ack.errno != 0) {
                        finishUploadState(false, "Error inicio subida (errno=${ack?.errno ?: -1})")
                        return
                    }
                    val bytes = pendingUploadBytes ?: return
                    val typeByte = pendingUploadType
                    log("Subida aceptada: chunkSize=${ack.chunkSize}B, resume=${ack.resumePosition}")
                    runDataUploadChunks(typeByte, bytes, ack.resumePosition, ack.chunkSize)
                }
            }
            else -> {
                log("[Reloj -> Bridge] CMD type=$type sub=$subtype (${bytes.size}B)")
            }
        }
    }

    fun requestRpkList() {
        if (!crypto.authenticated) return
        sendV2Protobuf(XiaomiProtoCodec.buildRpkListRequest(), encrypted = true)
    }

    fun installRpk(parsed: ParsedWatchFile) {
        if (!crypto.authenticated) {
            log("Conecta al reloj antes de instalar .rpk")
            return
        }
        if (_state.value.uploadActive) {
            log("Ya hay una transferencia en curso.")
            return
        }
        pendingUploadType = XiaomiProtoCodec.UPLOAD_TYPE_RPK
        pendingUploadBytes = parsed.bytes
        pendingUploadLabel = "App ${parsed.name} (${parsed.versionName})"
        pendingWatchfaceIdToActivate = null
        _state.update { it.copy(uploadActive = true, uploadProgress = 1, uploadLabel = pendingUploadLabel) }
        log("Solicitando instalación .rpk: id=${parsed.id} v${parsed.versionCode} (${parsed.bytes.size}B)...")
        sendV2Protobuf(
            XiaomiProtoCodec.buildRpkInstallRequest(parsed.id, parsed.versionCode, parsed.bytes.size),
            encrypted = true
        )
    }

    fun deleteRpk(appId: String) {
        if (!crypto.authenticated) return
        val sha = _state.value.installedRpks.firstOrNull { it.id == appId }?.sha ?: ByteArray(0)
        log("Desinstalando app .rpk: $appId...")
        sendV2Protobuf(XiaomiProtoCodec.buildRpkDeleteRequest(appId, sha), encrypted = true)
        scope.launch {
            delay(600L)
            requestRpkList()
        }
    }

    fun requestWatchfaceList() {
        if (!crypto.authenticated) return
        sendV2Protobuf(XiaomiProtoCodec.buildWatchfaceListRequest(), encrypted = true)
    }

    fun setWatchface(watchfaceId: String) {
        if (!crypto.authenticated) return
        log("Aplicando esfera $watchfaceId...")
        sendV2Protobuf(XiaomiProtoCodec.buildWatchfaceSet(watchfaceId), encrypted = true)
    }

    fun deleteWatchface(watchfaceId: String) {
        if (!crypto.authenticated) return
        log("Eliminando esfera $watchfaceId...")
        sendV2Protobuf(XiaomiProtoCodec.buildWatchfaceDelete(watchfaceId), encrypted = true)
    }

    fun installWatchface(parsed: ParsedWatchFile) {
        if (!crypto.authenticated) {
            log("Conecta al reloj antes de instalar esferas")
            return
        }
        if (_state.value.uploadActive) {
            log("Ya hay una transferencia en curso.")
            return
        }
        pendingUploadType = XiaomiProtoCodec.UPLOAD_TYPE_WATCHFACE
        pendingUploadBytes = parsed.bytes
        pendingUploadLabel = "Esfera ${parsed.name}"
        pendingWatchfaceIdToActivate = parsed.id
        _state.update { it.copy(uploadActive = true, uploadProgress = 1, uploadLabel = pendingUploadLabel) }
        log("Solicitando instalación de esfera: id=${parsed.id} (${parsed.bytes.size}B)...")
        sendV2Protobuf(
            XiaomiProtoCodec.buildWatchfaceInstallRequest(parsed.id, parsed.bytes.size),
            encrypted = true
        )
    }

    fun uploadRawFile(typeByte: Byte, bytes: ByteArray, label: String) {
        if (!crypto.authenticated) {
            log("Conecta al reloj antes de transferir archivos")
            return
        }
        if (_state.value.uploadActive) {
            log("Ya hay una transferencia en curso.")
            return
        }
        pendingWatchfaceIdToActivate = null
        startDataUploadHandshake(typeByte, bytes, label)
    }

    private fun startDataUploadHandshake(typeByte: Byte, bytes: ByteArray, label: String) {
        pendingUploadType = typeByte
        pendingUploadBytes = bytes
        pendingUploadLabel = label
        _state.update { it.copy(uploadActive = true, uploadProgress = 2, uploadLabel = label) }
        val md5 = MessageDigest.getInstance("MD5").digest(bytes)
        log("Iniciando DataUpload (type=$typeByte, ${bytes.size}B)...")
        sendV2Protobuf(XiaomiProtoCodec.buildDataUploadRequest(typeByte, md5, bytes.size), encrypted = true)
    }

    private fun runDataUploadChunks(typeByte: Byte, bytes: ByteArray, resumePos: Int, chunkSize: Int) {
        uploadJob?.cancel()
        uploadJob = scope.launch {
            runCatching {
                val safeResume = resumePos.coerceIn(0, bytes.size)
                val md5 = MessageDigest.getInstance("MD5").digest(bytes)
                val bodyLen = 2 + 16 + 4 + (bytes.size - safeResume)
                val buf1 = ByteBuffer.allocate(bodyLen).order(ByteOrder.LITTLE_ENDIAN)
                buf1.put(0.toByte())
                buf1.put(typeByte)
                buf1.put(md5)
                buf1.putInt(bytes.size)
                buf1.put(bytes, safeResume, bytes.size - safeResume)
                val buf1Arr = buf1.array()

                val crc32 = CRC32().apply { update(buf1Arr) }.value.toInt()
                val payload = ByteBuffer.allocate(buf1Arr.size + 4).order(ByteOrder.LITTLE_ENDIAN)
                    .put(buf1Arr)
                    .putInt(crc32)
                    .array()

                val partSize = (chunkSize - 4).coerceAtLeast(252)
                val totalParts = ((payload.size + partSize - 1) / partSize).coerceAtLeast(1)

                for (i in 0 until totalParts) {
                    if (!isActive || !crypto.authenticated) {
                        finishUploadState(false, "Transferencia cancelada")
                        return@launch
                    }
                    val currentPart = i + 1
                    val start = i * partSize
                    val end = (start + partSize).coerceAtMost(payload.size)
                    val chunk = ByteArray(4 + (end - start))
                    chunk[0] = (totalParts and 0xFF).toByte()
                    chunk[1] = ((totalParts ushr 8) and 0xFF).toByte()
                    chunk[2] = (currentPart and 0xFF).toByte()
                    chunk[3] = ((currentPart ushr 8) and 0xFF).toByte()
                    System.arraycopy(payload, start, chunk, 4, end - start)

                    var acked = false
                    for (attempt in 1..3) {
                        val def = CompletableDeferred<Boolean>()
                        awaitingAckDeferred = def
                        sendV2DataChunk(chunk) { seq -> awaitingAckSeq = seq }
                        val res = withTimeoutOrNull(4000L) { def.await() }
                        if (res == true) {
                            acked = true
                            break
                        }
                        delay(150L)
                    }
                    if (!acked) {
                        log("Aviso: sin ACK en bloque $currentPart/$totalParts, continuando...")
                    }
                    val pct = ((currentPart * 100) / totalParts).coerceIn(1, 100)
                    _state.update { it.copy(uploadProgress = pct) }
                }

                log("¡Transferencia completada ($totalParts bloques): $pendingUploadLabel!")
                val wfToActivate = pendingWatchfaceIdToActivate
                finishUploadState(true, "Completado: $pendingUploadLabel")
                if (wfToActivate != null) {
                    delay(500L)
                    setWatchface(wfToActivate)
                    delay(500L)
                    requestWatchfaceList()
                } else if (typeByte == XiaomiProtoCodec.UPLOAD_TYPE_RPK) {
                    delay(800L)
                    requestRpkList()
                }
            }.onFailure { t ->
                finishUploadState(false, "Error subiendo archivo: ${t.message}")
            }
        }
    }

    private fun finishUploadState(success: Boolean, msg: String) {
        log(msg)
        pendingUploadBytes = null
        pendingWatchfaceIdToActivate = null
        awaitingAckSeq = -1
        awaitingAckDeferred = null
        _state.update {
            it.copy(
                uploadActive = false,
                uploadProgress = if (success) 100 else 0,
                uploadLabel = msg
            )
        }
    }

    fun launchInterconnectApp(appId: String) {
        if (!crypto.authenticated) return
        val app = _state.value.installedRpks.firstOrNull { it.id == appId }
        val sha = app?.sha ?: ByteArray(0)
        log("Lanzando @system.interconnect -> $appId (sha=${sha.size}B)...")
        sendV2Protobuf(XiaomiProtoCodec.buildRpkLaunch(appId, sha), encrypted = true)
        sendV2Protobuf(XiaomiProtoCodec.buildRpkPhoneAppStatus(appId, sha, status = 1), encrypted = true)
    }

    fun sendWatchNotification(
        packageName: String,
        appName: String,
        title: String,
        body: String,
        id: Int = (System.currentTimeMillis() and 0x7FFF).toInt().coerceAtLeast(1),
        key: String = "0|$packageName|$id|null|0"
    ) {
        if (!crypto.authenticated) return
        val ts = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.ROOT).format(Date())
        val hhmm = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date())
        val cmd = XiaomiProtoCodec.buildNotificationSend(
            packageName = packageName,
            appName = appName.take(40),
            title = title.take(120),
            body = body.take(480),
            timestamp = ts,
            id = id,
            key = key
        )
        sendV2Protobuf(cmd, encrypted = true)
        // Also mirror into the Watch RPK's Notifs tab
        val rpkNotif = JSONObject()
            .put("type", "watch_notif")
            .put("app", appName.take(24))
            .put("title", title.take(60))
            .put("body", body.take(160))
            .put("ts", hhmm)
            .toString()
        sendInterconnectMessage("com.fold4llm.app", rpkNotif)
        log("[Notif -> Reloj] $appName: ${title.take(40)}")
    }

    fun dismissWatchNotification(id: Int, packageName: String, key: String) {
        if (!crypto.authenticated) return
        sendV2Protobuf(XiaomiProtoCodec.buildNotificationDismiss(id, packageName, key), encrypted = true)
    }

    private fun startKeepAliveLoop() {
        keepAliveJob?.cancel()
        keepAliveJob = scope.launch {
            while (isActive && crypto.authenticated) {
                delay(45_000L)
                if (!crypto.authenticated) break
                if (!_state.value.uploadActive) {
                    // Lightweight encrypted heartbeat prevents Xiaomi Vela's ~110s idle SPP timeout
                    sendV2Protobuf(XiaomiProtoCodec.buildRpkListRequest(), encrypted = true)
                }
            }
        }
    }

    @Volatile
    private var lastBatteryPct: Int = -1

    @Volatile
    private var lastBatteryCharging: Boolean = false

    fun requestWatchStatus() {
        if (!crypto.authenticated) return
        // CMD 2 (SYSTEM), SUB 1 (GET_DEVICE_STATUS): field1=2, field2=1
        val cmd = byteArrayOf(0x08, 0x02, 0x10, 0x01)
        sendV2Protobuf(cmd, encrypted = true)
        if (lastBatteryPct in 0..100) pushWatchSysInfo()
    }

    private fun pushWatchSysInfo() {
        if (lastBatteryPct !in 0..100) return
        val payload = org.json.JSONObject()
            .put("type", "sys_info")
            .put("bat", lastBatteryPct)
            .put("charging", lastBatteryCharging)
            .toString()
        sendInterconnectMessage("com.fold4llm.app", payload)
    }

    /**
     * Safely transfers images or MP3 files to the Watch QuickApp in small <= 450B raw
     * base64 chunks over @system.interconnect so Vela's ~2KB packet buffer NEVER overflows.
     */
    fun sendInterconnectFileChunked(appId: String, kind: String, fileName: String, bytes: ByteArray) {
        if (!crypto.authenticated) {
            log("No autenticado; no se pudo enviar $fileName")
            return
        }
        chunkSendJob?.cancel()
        chunkSendJob = scope.launch {
            runCatching {
                val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(36)
                val fid = System.currentTimeMillis().toString().takeLast(6)
                val rawChunkSize = 420 // 420B -> 560 chars base64 (~640B JSON, 100% safe for Vela MTU)
                val total = ((bytes.size + rawChunkSize - 1) / rawChunkSize).coerceAtLeast(1)

                _state.update { it.copy(uploadActive = true, uploadProgress = 1, uploadLabel = "Enviando $safeName...") }
                log("Enviando $kind '$safeName' (${bytes.size}B en $total bloques seguros)...")

                val startObj = JSONObject()
                    .put("type", "file_start")
                    .put("fid", fid)
                    .put("kind", kind)
                    .put("name", safeName)
                    .put("total", total)
                sendInterconnectMessage(appId, startObj.toString())
                delay(180L)

                for (i in 0 until total) {
                    if (!isActive || !crypto.authenticated) break
                    val s = i * rawChunkSize
                    val e = (s + rawChunkSize).coerceAtMost(bytes.size)
                    val b64 = Base64.encodeToString(bytes.copyOfRange(s, e), Base64.NO_WRAP)
                    val chunkObj = JSONObject()
                        .put("type", "file_chunk")
                        .put("fid", fid)
                        .put("i", i)
                        .put("b64", b64)
                    sendInterconnectMessage(appId, chunkObj.toString())
                    val pct = (((i + 1) * 100) / total).coerceIn(1, 99)
                    _state.update { it.copy(uploadProgress = pct) }
                    delay(85L)
                }

                val endObj = JSONObject()
                    .put("type", "file_end")
                    .put("fid", fid)
                    .put("kind", kind)
                    .put("name", safeName)
                sendInterconnectMessage(appId, endObj.toString())
                _state.update { it.copy(uploadActive = false, uploadProgress = 100, uploadLabel = "Enviado al reloj: $safeName") }
                log("¡Archivo '$safeName' enviado completo al reloj ($total bloques)!")
            }.onFailure { t ->
                _state.update { it.copy(uploadActive = false, uploadProgress = 0, uploadLabel = "Error enviando archivo: ${t.message}") }
            }
        }
    }

    fun sendInterconnectMessage(appId: String, payloadUtf8: String) {
        if (!crypto.authenticated) {
            log("No autenticado; no se pudo enviar mensaje a $appId")
            return
        }
        val app = _state.value.installedRpks.firstOrNull { it.id == appId }
        val sha = app?.sha ?: ByteArray(0)
        val bytes = payloadUtf8.toByteArray(Charsets.UTF_8)
        if (_state.value.activeInterconnectApp != appId) {
            synchronized(pendingInterconnectPayloads) {
                pendingInterconnectPayloads.getOrPut(appId) { mutableListOf() }.add(bytes)
            }
            launchInterconnectApp(appId)
        } else {
            sendV2Protobuf(XiaomiProtoCodec.buildRpkMessage(appId, sha, bytes), encrypted = true)
            log("[Bridge -> Reloj] ($appId): ${payloadUtf8.take(120)}")
        }
    }

    private fun dropBytes(count: Int) {
        val all = rxBuf.toByteArray()
        rxBuf.reset()
        if (count < all.size) {
            rxBuf.write(all, count, all.size - count)
        }
    }

    private fun findBytes(hay: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..(hay.size - needle.size)) {
            for (j in needle.indices) {
                if (hay[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun log(msg: String) {
        Log.i("VelaBridge", msg)
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _state.update { st -> st.copy(logs = (listOf("[$ts] $msg") + st.logs).take(40)) }
    }

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}

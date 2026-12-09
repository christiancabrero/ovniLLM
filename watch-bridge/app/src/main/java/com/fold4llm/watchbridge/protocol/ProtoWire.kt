package com.fold4llm.watchbridge.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal, zero-dependency Protobuf (proto2) wire encoder & decoder tailored to
 * Xiaomi Vela WearPacket schemas (xiaomi.proto, wear_account.proto, wear_thirdparty_app.proto).
 */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun writeVarintField(fieldNum: Int, value: Long) {
        writeTag(fieldNum, 0)
        writeRawVarint(value)
    }

    fun writeFloatField(fieldNum: Int, value: Float) {
        writeTag(fieldNum, 5)
        val bb = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(value)
        out.write(bb.array())
    }

    fun writeBytesField(fieldNum: Int, bytes: ByteArray) {
        writeTag(fieldNum, 2)
        writeRawVarint(bytes.size.toLong())
        out.write(bytes)
    }

    fun writeStringField(fieldNum: Int, str: String) {
        writeBytesField(fieldNum, str.toByteArray(Charsets.UTF_8))
    }

    fun writeMessageField(fieldNum: Int, block: ProtoWriter.() -> Unit) {
        val sub = ProtoWriter().apply(block).toByteArray()
        writeBytesField(fieldNum, sub)
    }

    private fun writeTag(fieldNum: Int, wireType: Int) {
        writeRawVarint(((fieldNum shl 3) or (wireType and 0x7)).toLong())
    }

    private fun writeRawVarint(v: Long) {
        var x = v
        while ((x and 0x7FL.inv()) != 0L) {
            out.write(((x and 0x7FL) or 0x80L).toInt())
            x = x ushr 7
        }
        out.write((x and 0x7FL).toInt())
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}

data class ProtoField(
    val number: Int,
    val wireType: Int,
    val varint: Long = 0L,
    val bytes: ByteArray = ByteArray(0)
)

object ProtoReader {
    fun parse(data: ByteArray): List<ProtoField> {
        val fields = mutableListOf<ProtoField>()
        var pos = 0
        while (pos < data.size) {
            val (tag, nextPos) = readVarint(data, pos)
            pos = nextPos
            val fieldNum = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            when (wireType) {
                0 -> {
                    val (v, p2) = readVarint(data, pos)
                    pos = p2
                    fields.add(ProtoField(fieldNum, 0, varint = v))
                }
                1 -> {
                    if (pos + 8 > data.size) break
                    pos += 8
                }
                2 -> {
                    val (len, p2) = readVarint(data, pos)
                    pos = p2
                    val n = len.toInt().coerceAtLeast(0)
                    if (pos + n > data.size) break
                    val slice = data.copyOfRange(pos, pos + n)
                    pos += n
                    fields.add(ProtoField(fieldNum, 2, bytes = slice))
                }
                5 -> {
                    if (pos + 4 > data.size) break
                    pos += 4
                }
                else -> break
            }
        }
        return fields
    }

    private fun readVarint(data: ByteArray, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var pos = start
        while (pos < data.size && shift < 64) {
            val b = data[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        return result to pos
    }
}

data class WatchRpkApp(
    val id: String,
    val name: String,
    val sha: ByteArray
)

data class WatchFaceItem(
    val id: String,
    val name: String,
    val active: Boolean,
    val canDelete: Boolean
)

data class ParsedDataUploadAck(
    val errno: Int,
    val resumePosition: Int,
    val chunkSize: Int
)

data class ParsedDeviceVerify(
    val nonce: ByteArray,
    val hmac: ByteArray
)

data class ParsedRpkMessage(
    val appId: String,
    val appSha: ByteArray,
    val payload: ByteArray
)

object XiaomiProtoCodec {
    // Command types
    const val TYPE_AUTH = 1
    const val SUB_AUTH_NONCE = 26
    const val SUB_AUTH_CONFIRM = 27

    const val TYPE_WATCHFACE = 4
    const val SUB_WATCHFACE_LIST = 0
    const val SUB_WATCHFACE_SET = 1
    const val SUB_WATCHFACE_DELETE = 2
    const val SUB_WATCHFACE_INSTALL = 4

    const val TYPE_NOTIFICATION = 7
    const val SUB_NOTIF_SEND = 0
    const val SUB_NOTIF_DISMISS = 1
    const val SUB_NOTIF_SCREEN_ON_SET = 7

    const val TYPE_RPK = 20
    const val SUB_RPK_LIST = 0
    const val SUB_RPK_INSTALL = 1
    const val SUB_RPK_INSTALLED = 2
    const val SUB_RPK_DELETE = 3
    const val SUB_RPK_LAUNCH = 4
    const val SUB_RPK_CHECK = 5
    const val SUB_RPK_LAUNCHED = 6        // REQUEST_PHONE_APP_STATUS (watch -> phone)
    const val SUB_RPK_SESSION_END = 7     // SYNC_PHONE_APP_STATUS (phone -> watch: CONNECTED=1)
    const val SUB_RPK_MESSAGE = 8         // SEND_PHONE_MESSAGE (phone -> watch)
    const val SUB_RPK_WEAR_MESSAGE = 9    // SEND_WEAR_MESSAGE (watch -> phone!)
    const val SUB_RPK_STATE = 10

    const val TYPE_DATA_UPLOAD = 22
    const val SUB_UPLOAD_START = 0

    const val UPLOAD_TYPE_WATCHFACE: Byte = 16
    const val UPLOAD_TYPE_FIRMWARE: Byte = 32
    const val UPLOAD_TYPE_NOTIF_ICON: Byte = 50
    const val UPLOAD_TYPE_RPK: Byte = 64

    fun buildAuthNonceCmd(phoneNonce: ByteArray): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_AUTH.toLong())
        writeVarintField(2, SUB_AUTH_NONCE.toLong())
        writeMessageField(3) { // Account
            writeMessageField(30) { // AppVerify
                writeBytesField(1, phoneNonce)
            }
        }
    }.toByteArray()

    fun buildCompanionDevice(apiLevel: Int, phoneModel: String, region2: String): ByteArray = ProtoWriter().apply {
        writeVarintField(1, 0L)
        writeFloatField(2, apiLevel.toFloat())
        writeStringField(3, phoneModel)
        writeVarintField(4, 224L)
        writeStringField(5, region2)
    }.toByteArray()

    fun buildAuthConfirmCmd(encryptedNonces: ByteArray, encryptedDeviceInfo: ByteArray): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_AUTH.toLong())
        writeVarintField(2, SUB_AUTH_CONFIRM.toLong())
        writeMessageField(3) { // Account
            writeMessageField(32) { // AppConfirm
                writeBytesField(1, encryptedNonces)
                writeBytesField(2, encryptedDeviceInfo)
            }
        }
    }.toByteArray()

    fun buildRpkListRequest(): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_RPK.toLong())
        writeVarintField(2, SUB_RPK_LIST.toLong())
    }.toByteArray()

    fun buildRpkLaunch(appId: String, sha: ByteArray): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_RPK.toLong())
        writeVarintField(2, SUB_RPK_LAUNCH.toLong())
        writeMessageField(22) { // Rpk
            writeMessageField(6) { // RpkLaunch
                writeMessageField(1) { // RpkInfoList
                    writeStringField(1, appId)
                    if (sha.isNotEmpty()) writeBytesField(2, sha)
                }
                writeStringField(2, appId)
            }
        }
    }.toByteArray()

    fun buildRpkMessage(appId: String, sha: ByteArray, payload: ByteArray): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_RPK.toLong())
        writeVarintField(2, SUB_RPK_MESSAGE.toLong())
        writeMessageField(22) { // Rpk
            writeMessageField(9) { // RpkMessage
                writeMessageField(1) { // RpkInfoList
                    writeStringField(1, appId)
                    if (sha.isNotEmpty()) writeBytesField(2, sha)
                }
                writeBytesField(2, payload)
            }
        }
    }.toByteArray()

    // SYNC_PHONE_APP_STATUS (20, 7): tells the watch that the paired phone app is CONNECTED (1)!
    fun buildRpkPhoneAppStatus(appId: String, sha: ByteArray, status: Int = 1): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_RPK.toLong())
        writeVarintField(2, SUB_RPK_SESSION_END.toLong())
        writeMessageField(22) { // ThirdpartyApp
            writeMessageField(8) { // PhoneAppStatus (app_status = 8)
                writeMessageField(1) { // BasicInfo
                    writeStringField(1, appId)
                    if (sha.isNotEmpty()) writeBytesField(2, sha)
                }
                writeVarintField(2, status.toLong()) // 1=CONNECTED, 2=DISCONNECTED, 3=UNINSTALLED
            }
        }
    }.toByteArray()

    fun parseDeviceVerify(authBytes: ByteArray): ParsedDeviceVerify? {
        val accFields = ProtoReader.parse(authBytes)
        val dvBytes = accFields.firstOrNull { it.number == 31 && it.wireType == 2 }?.bytes ?: return null
        val dvFields = ProtoReader.parse(dvBytes)
        val nonce = dvFields.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes ?: return null
        val hmac = dvFields.firstOrNull { it.number == 2 && it.wireType == 2 }?.bytes ?: return null
        return ParsedDeviceVerify(nonce, hmac)
    }

    fun parseRpkList(rpkBytes: ByteArray): List<WatchRpkApp> {
        val rpkFields = ProtoReader.parse(rpkBytes)
        val listBytes = rpkFields.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes ?: return emptyList()
        val listFields = ProtoReader.parse(listBytes)
        val out = mutableListOf<WatchRpkApp>()
        for (f in listFields) {
            if (f.number == 1 && f.wireType == 2) {
                val infoFields = ProtoReader.parse(f.bytes)
                val id = infoFields.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes?.toString(Charsets.UTF_8).orEmpty()
                val sha = infoFields.firstOrNull { it.number == 2 && it.wireType == 2 }?.bytes ?: ByteArray(0)
                val name = infoFields.firstOrNull { it.number == 5 && it.wireType == 2 }?.bytes?.toString(Charsets.UTF_8).orEmpty()
                if (id.isNotBlank()) out.add(WatchRpkApp(id = id, name = name.ifBlank { id }, sha = sha))
            }
        }
        return out
    }

    fun parseRpkLaunchedApp(rpkBytes: ByteArray): WatchRpkApp? {
        val rpkFields = ProtoReader.parse(rpkBytes)
        val delBytes = rpkFields.firstOrNull { it.number == 5 && it.wireType == 2 }?.bytes ?: return null
        val infoFields = ProtoReader.parse(delBytes)
        val id = infoFields.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes?.toString(Charsets.UTF_8).orEmpty()
        val sha = infoFields.firstOrNull { it.number == 2 && it.wireType == 2 }?.bytes ?: ByteArray(0)
        val name = infoFields.firstOrNull { it.number == 5 && it.wireType == 2 }?.bytes?.toString(Charsets.UTF_8).orEmpty()
        return if (id.isNotBlank()) WatchRpkApp(id, name.ifBlank { id }, sha) else null
    }

    fun parseRpkMessage(rpkBytes: ByteArray): ParsedRpkMessage? {
        val rpkFields = ProtoReader.parse(rpkBytes)
        val msgBytes = rpkFields.firstOrNull { it.number == 9 && it.wireType == 2 }?.bytes ?: return null
        val msgFields = ProtoReader.parse(msgBytes)
        val appBytes = msgFields.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes ?: ByteArray(0)
        val payload = msgFields.firstOrNull { it.number == 2 && it.wireType == 2 }?.bytes ?: ByteArray(0)
        val appFields = ProtoReader.parse(appBytes)
        val id = appFields.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes?.toString(Charsets.UTF_8).orEmpty()
        val sha = appFields.firstOrNull { it.number == 2 && it.wireType == 2 }?.bytes ?: ByteArray(0)
        return ParsedRpkMessage(id, sha, payload)
    }

    // --- RPK Install & Delete ---

    fun buildRpkInstallRequest(appId: String, versionCode: Int, size: Int): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_RPK.toLong())
        writeVarintField(2, SUB_RPK_INSTALL.toLong())
        writeMessageField(22) { // Rpk
            writeMessageField(2) { // RpkInfo
                writeStringField(1, appId)
                writeVarintField(2, versionCode.toLong())
                writeVarintField(3, size.toLong())
            }
        }
    }.toByteArray()

    fun buildRpkDeleteRequest(appId: String, sha: ByteArray): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_RPK.toLong())
        writeVarintField(2, SUB_RPK_DELETE.toLong())
        writeMessageField(22) { // Rpk
            writeMessageField(5) { // rpkDel (RpkInfoList)
                writeStringField(1, appId)
                if (sha.isNotEmpty()) writeBytesField(2, sha)
            }
        }
    }.toByteArray()

    fun parseRpkInstallStatus(rpkBytes: ByteArray): Int {
        val rpkFields = ProtoReader.parse(rpkBytes)
        val startBytes = rpkFields.firstOrNull { it.number == 3 && it.wireType == 2 }?.bytes ?: return -1
        val startFields = ProtoReader.parse(startBytes)
        return startFields.firstOrNull { it.number == 1 && it.wireType == 0 }?.varint?.toInt() ?: 0
    }

    // --- Watchface List / Set / Delete / Install ---

    fun buildWatchfaceListRequest(): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_WATCHFACE.toLong())
        writeVarintField(2, SUB_WATCHFACE_LIST.toLong())
    }.toByteArray()

    fun buildWatchfaceSet(watchfaceId: String): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_WATCHFACE.toLong())
        writeVarintField(2, SUB_WATCHFACE_SET.toLong())
        writeMessageField(6) { // Watchface
            writeStringField(2, watchfaceId)
        }
    }.toByteArray()

    fun buildWatchfaceDelete(watchfaceId: String): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_WATCHFACE.toLong())
        writeVarintField(2, SUB_WATCHFACE_DELETE.toLong())
        writeMessageField(6) { // Watchface
            writeStringField(2, watchfaceId)
        }
    }.toByteArray()

    fun buildWatchfaceInstallRequest(watchfaceId: String, size: Int): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_WATCHFACE.toLong())
        writeVarintField(2, SUB_WATCHFACE_INSTALL.toLong())
        writeMessageField(6) { // Watchface
            writeMessageField(6) { // WatchfaceInstallStart
                writeStringField(1, watchfaceId)
                writeVarintField(2, size.toLong())
            }
        }
    }.toByteArray()

    fun parseWatchfaceList(wfBytes: ByteArray): List<WatchFaceItem> {
        val wfFields = ProtoReader.parse(wfBytes)
        val listBytes = wfFields.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes ?: return emptyList()
        val listFields = ProtoReader.parse(listBytes)
        val out = mutableListOf<WatchFaceItem>()
        for (f in listFields) {
            if (f.number == 1 && f.wireType == 2) {
                val info = ProtoReader.parse(f.bytes)
                val id = info.firstOrNull { it.number == 1 && it.wireType == 2 }?.bytes?.toString(Charsets.UTF_8).orEmpty()
                val name = info.firstOrNull { it.number == 2 && it.wireType == 2 }?.bytes?.toString(Charsets.UTF_8).orEmpty()
                val active = (info.firstOrNull { it.number == 3 && it.wireType == 0 }?.varint ?: 0L) != 0L
                val canDel = (info.firstOrNull { it.number == 4 && it.wireType == 0 }?.varint ?: 0L) != 0L
                if (id.isNotBlank()) {
                    out.add(WatchFaceItem(id = id, name = name.ifBlank { "Esfera $id" }, active = active, canDelete = canDel))
                }
            }
        }
        return out
    }

    fun parseWatchfaceInstallStatus(wfBytes: ByteArray): Int {
        val wfFields = ProtoReader.parse(wfBytes)
        return wfFields.firstOrNull { it.number == 5 && it.wireType == 0 }?.varint?.toInt() ?: -1
    }

    // --- Data Upload (TYPE = 22) ---

    fun buildDataUploadRequest(typeByte: Byte, md5: ByteArray, size: Int): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_DATA_UPLOAD.toLong())
        writeVarintField(2, SUB_UPLOAD_START.toLong())
        writeMessageField(24) { // DataUpload
            writeMessageField(1) { // DataUploadRequest
                writeVarintField(1, (typeByte.toInt() and 0xFF).toLong())
                writeBytesField(2, md5)
                writeVarintField(3, size.toLong())
            }
        }
    }.toByteArray()

    fun parseDataUploadAck(duBytes: ByteArray): ParsedDataUploadAck? {
        val duFields = ProtoReader.parse(duBytes)
        val ackBytes = duFields.firstOrNull { it.number == 2 && it.wireType == 2 }?.bytes ?: return null
        val ackFields = ProtoReader.parse(ackBytes)
        val errno = ackFields.firstOrNull { it.number == 2 && it.wireType == 0 }?.varint?.toInt() ?: 0
        val resumePos = ackFields.firstOrNull { it.number == 4 && it.wireType == 0 }?.varint?.toInt() ?: 0
        val chunkSize = ackFields.firstOrNull { it.number == 5 && it.wireType == 0 }?.varint?.toInt() ?: 2048
        return ParsedDataUploadAck(errno = errno, resumePosition = resumePos, chunkSize = chunkSize.coerceIn(256, 32768))
    }

    // --- Watch-initiated RPK Launch ACK (20, 6) ---

    fun buildRpkLaunchedAck(appId: String, sha: ByteArray): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_RPK.toLong())
        writeVarintField(2, SUB_RPK_LAUNCHED.toLong())
        writeMessageField(22) { // Rpk
            writeMessageField(5) { // rpkDel (RpkInfoList)
                writeStringField(1, appId)
                if (sha.isNotEmpty()) writeBytesField(2, sha)
            }
        }
        writeVarintField(100, 0L) // status = 0 (OK)
    }.toByteArray()

    fun buildRpkStateAck(): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_RPK.toLong())
        writeVarintField(2, SUB_RPK_STATE.toLong())
        writeVarintField(100, 0L) // status = 0 (OPEN / READY)
    }.toByteArray()

    // --- Xiaomi Vela Notification (TYPE = 7) ---

    fun buildNotificationSend(
        packageName: String,
        appName: String,
        title: String,
        body: String,
        timestamp: String,
        id: Int,
        key: String
    ): ByteArray = ProtoWriter().apply {
        val safeId = ((id and 0x7FFF).coerceAtLeast(1)).toLong()
        writeVarintField(1, TYPE_NOTIFICATION.toLong())
        writeVarintField(2, SUB_NOTIF_SEND.toLong())
        writeMessageField(9) { // Notification
            writeMessageField(3) { // Notification2
                writeMessageField(1) { // Notification3
                    writeStringField(1, packageName)
                    writeStringField(2, appName.ifBlank { "App" })
                    writeStringField(3, title.ifBlank { appName })
                    writeStringField(4, "") // unknown4 required by Xiaomi Vela firmware
                    writeStringField(5, body.ifBlank { title })
                    writeStringField(6, timestamp)
                    writeVarintField(7, safeId)
                    writeStringField(12, key)
                    writeVarintField(13, 1L) // openOnPhone = true
                }
            }
        }
    }.toByteArray()

    fun buildScreenOnOnNotificationsSet(enabled: Boolean): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_NOTIFICATION.toLong())
        writeVarintField(2, SUB_NOTIF_SCREEN_ON_SET.toLong())
        writeMessageField(9) { // Notification
            writeVarintField(7, if (enabled) 1L else 0L)
        }
    }.toByteArray()

    fun buildNotificationDismiss(id: Int, packageName: String, key: String): ByteArray = ProtoWriter().apply {
        writeVarintField(1, TYPE_NOTIFICATION.toLong())
        writeVarintField(2, SUB_NOTIF_DISMISS.toLong())
        writeMessageField(9) { // Notification
            writeMessageField(4) { // NotificationDismiss
                writeMessageField(1) { // NotificationId
                    writeVarintField(1, (id.toLong() and 0xFFFFFFFFL))
                    writeStringField(2, packageName.take(24))
                    writeStringField(4, key)
                }
            }
        }
    }.toByteArray()
}

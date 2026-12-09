package com.fold4llm.watchbridge.protocol

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

enum class WatchFileKind {
    RPK,
    WATCHFACE,
    RAW_FILE
}

data class ParsedWatchFile(
    val kind: WatchFileKind,
    val fileName: String,
    val id: String,
    val name: String,
    val versionName: String,
    val versionCode: Int,
    val bytes: ByteArray
)

/**
 * Detects and parses Xiaomi Vela .rpk packages (ZIP + manifest.json),
 * Watchface V2 (0x5A 0xA5) & V3 (00 00 06 07 00 02 00 01) binaries, and raw files.
 */
object WatchFileParser {
    private val WATCHFACE_V3_HEADER = byteArrayOf(0x00, 0x00, 0x06, 0x07, 0x00, 0x02, 0x00, 0x01)

    fun parse(fileName: String, bytes: ByteArray): ParsedWatchFile {
        // 1. Try Watchface V2 (0x5A 0xA5)
        parseWatchfaceV2(fileName, bytes)?.let { return it }
        // 2. Try Watchface V3
        parseWatchfaceV3(fileName, bytes)?.let { return it }
        // 3. Try RPK (ZIP with manifest.json)
        parseRpk(fileName, bytes)?.let { return it }
        // 4. Fallback: raw file
        return ParsedWatchFile(
            kind = WatchFileKind.RAW_FILE,
            fileName = fileName,
            id = fileName,
            name = fileName,
            versionName = "",
            versionCode = 1,
            bytes = bytes
        )
    }

    private fun parseRpk(fileName: String, bytes: ByteArray): ParsedWatchFile? {
        if (bytes.size < 4 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) return null
        return runCatching {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.name.equals("manifest.json", ignoreCase = true) ||
                        entry.name.endsWith("/manifest.json", ignoreCase = true)
                    ) {
                        val jsonStr = zis.readBytes().toString(Charsets.UTF_8)
                        val obj = JSONObject(jsonStr)
                        val pkg = obj.optString("package").trim()
                        val name = obj.optString("name", pkg).trim()
                        val vName = obj.optString("versionName", "1.0.0").trim()
                        val vCode = obj.optInt("versionCode", 1)
                        if (pkg.isNotBlank()) {
                            return@use ParsedWatchFile(
                                kind = WatchFileKind.RPK,
                                fileName = fileName,
                                id = pkg,
                                name = name.ifBlank { pkg },
                                versionName = vName,
                                versionCode = vCode,
                                bytes = bytes
                            )
                        }
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun parseWatchfaceV2(fileName: String, bytes: ByteArray): ParsedWatchFile? {
        if (bytes.size < 0x70) return null
        if (bytes[0] != 0x5A.toByte() || bytes[1] != 0xA5.toByte()) return null
        val id = readNullTerminatedAscii(bytes, 0x28, 32)?.trim().orEmpty()
        if (id.isEmpty() || !id.all { it.isDigit() }) return null
        val isLocalized = bytes[0x68] == 0xFF.toByte() && bytes[0x69] == 0xFF.toByte() &&
            bytes[0x6A] == 0xFF.toByte() && bytes[0x6B] == 0xFF.toByte()
        val parsedName = if (isLocalized) {
            fileName.substringBeforeLast('.')
        } else {
            readNullTerminatedUtf8(bytes, 0x68, 64)?.trim().orEmpty().ifBlank { fileName.substringBeforeLast('.') }
        }
        return ParsedWatchFile(
            kind = WatchFileKind.WATCHFACE,
            fileName = fileName,
            id = id,
            name = parsedName,
            versionName = "v2",
            versionCode = 2,
            bytes = bytes
        )
    }

    private fun parseWatchfaceV3(fileName: String, bytes: ByteArray): ParsedWatchFile? {
        if (bytes.size < 100) return null
        for (i in WATCHFACE_V3_HEADER.indices) {
            if (bytes[i] != WATCHFACE_V3_HEADER[i]) return null
        }
        val nameLen = (bytes[20].toInt() and 0xFF).coerceAtMost(bytes.size - 21)
        val parsedName = String(bytes, 21, nameLen, Charsets.UTF_8).trim().ifBlank { fileName.substringBeforeLast('.') }
        val digitsFromFile = fileName.filter { it.isDigit() }
        val id = digitsFromFile.ifBlank { (bytes.contentHashCode().toUInt().toString()) }
        return ParsedWatchFile(
            kind = WatchFileKind.WATCHFACE,
            fileName = fileName,
            id = id,
            name = parsedName,
            versionName = "v3",
            versionCode = 3,
            bytes = bytes
        )
    }

    private fun readNullTerminatedAscii(bytes: ByteArray, offset: Int, maxLen: Int): String? {
        if (offset >= bytes.size) return null
        val end = (offset + maxLen).coerceAtMost(bytes.size)
        var i = offset
        while (i < end && bytes[i] != 0.toByte()) i++
        return if (i > offset) String(bytes, offset, i - offset, Charsets.US_ASCII) else null
    }

    private fun readNullTerminatedUtf8(bytes: ByteArray, offset: Int, maxLen: Int): String? {
        if (offset >= bytes.size) return null
        val end = (offset + maxLen).coerceAtMost(bytes.size)
        var i = offset
        while (i < end && bytes[i] != 0.toByte()) i++
        return if (i > offset) String(bytes, offset, i - offset, Charsets.UTF_8) else null
    }
}

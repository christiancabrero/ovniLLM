package com.fold4llm.watchbridge.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.fold4llm.watchbridge.BridgeApp
import java.io.ByteArrayOutputStream

/**
 * Scales & compresses images, GIF frames, and screen mirror snapshots into compact
 * JPEGs (<= 240px, ~3-7 KB) and transfers them safely in <= 420B chunks over
 * @system.interconnect so Xiaomi Vela's packet buffer NEVER overflows or reboots.
 */
object MediaTransferHelper {
    fun bitmapToCompactJpeg(bmp: Bitmap, maxDim: Int = 240, quality: Int = 52): ByteArray {
        val scale = minOf(1f, maxDim.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1))
        val w = (bmp.width * scale).toInt().coerceAtLeast(32)
        val h = (bmp.height * scale).toInt().coerceAtLeast(32)
        val resized = if (scale < 0.99f) Bitmap.createScaledBitmap(bmp, w, h, true) else bmp
        val baos = ByteArrayOutputStream()
        resized.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        if (resized !== bmp) resized.recycle()
        return baos.toByteArray()
    }

    fun sendImageBytesToWatch(title: String, bytes: ByteArray, isMirrorFrame: Boolean = false): Boolean {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return false
        return try {
            sendBitmapToWatch(title, bmp, isMirrorFrame)
            true
        } finally {
            bmp.recycle()
        }
    }

    fun sendBitmapToWatch(title: String, bmp: Bitmap, isMirrorFrame: Boolean = false) {
        val jpegBytes = bitmapToCompactJpeg(
            bmp = bmp,
            maxDim = if (isMirrorFrame) 240 else 390,
            quality = if (isMirrorFrame) 48 else 85
        )
        val baseName = if (isMirrorFrame) {
            "mirror_live.jpg"
        } else {
            val clean = title.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24)
            "${clean.ifBlank { "img" }}.jpg"
        }
        BridgeApp.instance.addSentWatchImage(baseName)
        BridgeApp.instance.velaClient.sendInterconnectFileChunked(
            appId = BridgeApp.LLM_PACKAGE,
            kind = if (isMirrorFrame) "mirror" else "img",
            fileName = baseName,
            bytes = jpegBytes
        )
    }

    fun sendMp3ToWatch(fileName: String, bytes: ByteArray) {
        val clean = fileName.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24)
        val safeName = "${clean.ifBlank { "track" }}.mp3"
        BridgeApp.instance.velaClient.sendInterconnectFileChunked(
            appId = BridgeApp.LLM_PACKAGE,
            kind = "mp3",
            fileName = safeName,
            bytes = bytes
        )
    }
}

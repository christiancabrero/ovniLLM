package com.fold4llm.app.voice

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes recorded audio files (.aac, .mp3, .m4a, .wav) received from the Redmi Watch 6
 * recorder into 16 kHz mono FloatArray PCM ready for native whisper.cpp transcription.
 */
object AudioDecoder {
    fun decodeTo16kMonoFloat(context: Context, audioBytes: ByteArray, ext: String = "wav"): FloatArray? {
        // Fast native RIFF/WAV PCM path (zero MediaCodec overhead for watch WAV recordings)
        if (audioBytes.size > 44 &&
            audioBytes[0] == 'R'.code.toByte() && audioBytes[1] == 'I'.code.toByte() &&
            audioBytes[2] == 'F'.code.toByte() && audioBytes[3] == 'F'.code.toByte()
        ) {
            decodeWavDirect(audioBytes)?.let { return it }
        }
        val tempFile = File(context.cacheDir, "watch_rec_tmp.${ext.ifBlank { "wav" }}")
        return try {
            tempFile.writeBytes(audioBytes)
            decodeFile(tempFile)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private fun decodeWavDirect(bytes: ByteArray): FloatArray? {
        return runCatching {
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val channels = bb.getShort(22).toInt().coerceAtLeast(1)
            val sampleRate = bb.getInt(24).coerceAtLeast(8000)
            // Find "data" chunk
            var pos = 12
            var dataOffset = 44
            var dataSize = bytes.size - 44
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val sz = bb.getInt(pos + 4).coerceAtLeast(0)
                if (id == "data") {
                    dataOffset = pos + 8
                    dataSize = sz.coerceAtMost(bytes.size - dataOffset)
                    break
                }
                pos += 8 + sz
            }
            val totalShorts = dataSize / 2
            val frames = totalShorts / channels
            if (frames <= 0) return@runCatching null
            val mono = FloatArray(frames)
            bb.position(dataOffset)
            for (i in 0 until frames) {
                var sum = 0f
                for (c in 0 until channels) sum += bb.short / 32768f
                mono[i] = sum / channels
            }
            if (sampleRate == 16_000) return@runCatching mono
            val ratio = sampleRate.toDouble() / 16_000.0
            val outLen = (mono.size / ratio).toInt().coerceAtLeast(1)
            FloatArray(outLen) { i ->
                val srcPos = i * ratio
                val idx = srcPos.toInt().coerceIn(0, mono.size - 1)
                val next = (idx + 1).coerceAtMost(mono.size - 1)
                val frac = (srcPos - idx).toFloat()
                mono[idx] * (1f - frac) + mono[next] * frac
            }
        }.getOrNull()
    }

    private fun decodeFile(file: File): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) return null
            extractor.selectTrack(trackIndex)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val pcmOut = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false

            while (!sawOutputEos) {
                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx) ?: continue
                        val read = extractor.readSampleData(buf, 0)
                        if (read < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            val chunk = ByteArray(info.size)
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            outBuf.get(chunk)
                            pcmOut.write(chunk)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                }
            }

            val rawPcm = pcmOut.toByteArray()
            if (rawPcm.size < 4) return null
            val totalShorts = rawPcm.size / 2
            val bb = ByteBuffer.wrap(rawPcm).order(ByteOrder.LITTLE_ENDIAN)
            val frames = totalShorts / channels.coerceAtLeast(1)
            val mono = FloatArray(frames)
            for (i in 0 until frames) {
                var sum = 0f
                for (c in 0 until channels.coerceAtLeast(1)) {
                    sum += bb.short / 32768f
                }
                mono[i] = sum / channels.coerceAtLeast(1)
            }

            // Resample to 16 kHz if needed
            if (sampleRate == 16_000) return mono
            val ratio = sampleRate.toDouble() / 16_000.0
            val outLen = (mono.size / ratio).toInt().coerceAtLeast(1)
            val resampled = FloatArray(outLen)
            for (i in 0 until outLen) {
                val srcPos = i * ratio
                val idx = srcPos.toInt().coerceIn(0, mono.size - 1)
                val next = (idx + 1).coerceAtMost(mono.size - 1)
                val frac = (srcPos - idx).toFloat()
                resampled[i] = mono[idx] * (1f - frac) + mono[next] * frac
            }
            return resampled
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}

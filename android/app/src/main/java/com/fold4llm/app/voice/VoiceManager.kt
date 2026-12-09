package com.fold4llm.app.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.fold4llm.app.data.ModelCatalog
import com.fold4llm.app.nativebridge.WhisperEngine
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
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

data class VoiceUiState(
    val isListening: Boolean = false,
    val isTranscribing: Boolean = false,
    val isDownloadingWhisper: Boolean = false,
    val whisperDownloadPct: Int = 0,
    val whisperReady: Boolean = false,
    val audioLevel: Float = 0f,
    val recordingSeconds: Float = 0f,
    val partialTranscript: String = "",
    val isSpeaking: Boolean = false,
    val speakingMessageId: Long? = null,
    val ttsReady: Boolean = false,
    val ttsLocale: String = "es-ES",
    val speechRate: Float = 1.0f,
    val sttAvailable: Boolean = true,
    val sttEngineName: String = "AudioRecord + Whisper.cpp (100% local)",
    val routedBluetoothDevice: String? = null,
    val lastError: String? = null
)

/**
 * 100% on-device Speech-to-Text (Android AudioRecord hardware mic + native whisper.cpp)
 * and Text-to-Speech (Android TTS) manager, with Bluetooth HFP/SCO audio routing for
 * Xiaomi watches with mic + speaker (such as Redmi Watch 6).
 */
class VoiceManager(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _state = MutableStateFlow(VoiceUiState())
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    private var tts: TextToSpeech? = null
    private var recordingJob: Job? = null
    private val stopRequested = AtomicBoolean(false)

    private var activeSpeakDoneCallback: (() -> Unit)? = null
    private var lastUtteranceId: String? = null
    private var scoActiveForCall = false

    init {
        initTts()
        checkWhisperModelOnDisk()
    }

    fun whisperModelFile(): File = File(ModelCatalog.modelsDir(context), WHISPER_FILE_NAME)

    fun checkWhisperModelOnDisk(): Boolean {
        val f = whisperModelFile()
        val exists = f.exists() && f.length() > 10_000_000L
        _state.update {
            it.copy(
                whisperReady = exists,
                sttAvailable = true,
                sttEngineName = if (exists) "AudioRecord + Whisper.cpp (offline)" else "Whisper.cpp (descarga 31 MB)"
            )
        }
        return exists
    }

    private fun ensureWhisperModelDownloaded(): File? {
        val target = whisperModelFile()
        if (target.exists() && target.length() > 10_000_000L) {
            _state.update { it.copy(whisperReady = true) }
            return target
        }
        _state.update {
            it.copy(
                isDownloadingWhisper = true,
                whisperDownloadPct = 0,
                partialTranscript = "Descargando modelo Whisper local (31 MB, solo la primera vez)...",
                lastError = null
            )
        }
        val part = File(target.parentFile, "$WHISPER_FILE_NAME.part")
        return runCatching {
            val conn = (URL(WHISPER_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode} descargando Whisper")
            }
            val total = conn.contentLengthLong.coerceAtLeast(31_000_000L)
            var downloaded = 0L
            val buf = ByteArray(64 * 1024)
            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                        _state.update { it.copy(whisperDownloadPct = pct) }
                    }
                }
            }
            if (target.exists()) target.delete()
            part.renameTo(target)
            _state.update {
                it.copy(
                    isDownloadingWhisper = false,
                    whisperDownloadPct = 100,
                    whisperReady = true,
                    partialTranscript = "",
                    sttEngineName = "AudioRecord + Whisper.cpp (offline)"
                )
            }
            target
        }.onFailure { t ->
            part.delete()
            _state.update {
                it.copy(
                    isDownloadingWhisper = false,
                    partialTranscript = "",
                    lastError = "Error descargando Whisper: ${t.message}"
                )
            }
        }.getOrNull()
    }

    private fun initTts() {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts ?: return@TextToSpeech
                applyTtsLanguage(_state.value.ttsLocale)
                engine.setSpeechRate(_state.value.speechRate)
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _state.update { it.copy(isSpeaking = true, lastError = null) }
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == lastUtteranceId) {
                            mainHandler.post {
                                _state.update { it.copy(isSpeaking = false, speakingMessageId = null) }
                                if (scoActiveForCall && !_state.value.isListening) {
                                    releaseBluetoothSco()
                                }
                                activeSpeakDoneCallback?.invoke()
                                activeSpeakDoneCallback = null
                            }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        onError(utteranceId, TextToSpeech.ERROR)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        mainHandler.post {
                            _state.update {
                                it.copy(
                                    isSpeaking = false,
                                    speakingMessageId = null,
                                    lastError = "Error TTS (código $errorCode)"
                                )
                            }
                            if (scoActiveForCall && !_state.value.isListening) {
                                releaseBluetoothSco()
                            }
                            activeSpeakDoneCallback?.invoke()
                            activeSpeakDoneCallback = null
                        }
                    }
                })
                _state.update { it.copy(ttsReady = true) }
            } else {
                _state.update { it.copy(ttsReady = false, lastError = "Motor TTS no disponible") }
            }
        }
    }

    fun applyTtsLanguage(languageTag: String) {
        val locale = Locale.forLanguageTag(languageTag.ifBlank { "es-ES" })
        val engine = tts
        if (engine != null) {
            val res = engine.setLanguage(locale)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.forLanguageTag("es-ES"))
            }
        }
        _state.update { it.copy(ttsLocale = locale.toLanguageTag()) }
    }

    fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(0.6f, 2.0f)
        tts?.setSpeechRate(clamped)
        _state.update { it.copy(speechRate = clamped) }
    }

    /**
     * Routes microphone + TTS voice audio to a connected Bluetooth HFP/SCO watch
     * (e.g., Redmi Watch 6).
     */
    fun routeBluetoothSco(enable: Boolean, preferredAddressOrName: String? = null): Boolean {
        if (!enable) {
            releaseBluetoothSco()
            return false
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val scoDevices = devices.filter {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                val match = if (!preferredAddressOrName.isNullOrBlank()) {
                    scoDevices.firstOrNull { d ->
                        d.address.equals(preferredAddressOrName, ignoreCase = true) ||
                            d.productName?.toString()?.contains(preferredAddressOrName, ignoreCase = true) == true
                    } ?: scoDevices.firstOrNull()
                } else {
                    scoDevices.firstOrNull()
                }

                if (match != null) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    val ok = audioManager.setCommunicationDevice(match)
                    if (ok) {
                        scoActiveForCall = true
                        _state.update {
                            it.copy(routedBluetoothDevice = match.productName?.toString()?.ifBlank { match.address } ?: "Bluetooth SCO")
                        }
                        return@runCatching true
                    }
                }
                false
            } else {
                @Suppress("DEPRECATION")
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                @Suppress("DEPRECATION")
                audioManager.startBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = true
                scoActiveForCall = true
                _state.update { it.copy(routedBluetoothDevice = preferredAddressOrName ?: "Bluetooth SCO") }
                true
            }
        }.getOrDefault(false)
    }

    fun releaseBluetoothSco() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = false
                @Suppress("DEPRECATION")
                audioManager.stopBluetoothSco()
            }
            audioManager.mode = AudioManager.MODE_NORMAL
        }
        scoActiveForCall = false
        _state.update { it.copy(routedBluetoothDevice = null) }
    }

    @SuppressLint("MissingPermission")
    fun startListening(
        languageTag: String = "es-ES",
        useBluetoothSco: Boolean = false,
        preferredBtDevice: String? = null,
        onResult: (String) -> Unit,
        onError: ((String) -> Unit)? = null
    ) {
        if (_state.value.isListening || _state.value.isTranscribing || _state.value.isDownloadingWhisper) {
            stopListening()
            return
        }
        stopSpeaking()
        stopRequested.set(false)

        recordingJob?.cancel()
        recordingJob = scope.launch {
            val modelFile = ensureWhisperModelDownloaded()
            if (modelFile == null) {
                mainHandler.post { onError?.invoke("No se pudo preparar el modelo Whisper offline") }
                return@launch
            }
            if (!WhisperEngine.load(modelFile.absolutePath)) {
                val msg = "No se pudo cargar el modelo Whisper (${modelFile.name})"
                _state.update { it.copy(lastError = msg) }
                mainHandler.post { onError?.invoke(msg) }
                return@launch
            }

            if (useBluetoothSco) {
                routeBluetoothSco(true, preferredBtDevice)
            }

            val sampleRate = 16_000
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val audioFormat = AudioFormat.ENCODING_PCM_16BIT
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
            val bufSize = (minBuf * 2).coerceAtLeast(8192)
            val audioSource = if (useBluetoothSco) {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            } else {
                MediaRecorder.AudioSource.MIC
            }

            val recorder = runCatching {
                AudioRecord(audioSource, sampleRate, channelConfig, audioFormat, bufSize)
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder?.release() }
                if (scoActiveForCall) releaseBluetoothSco()
                val msg = "No se pudo abrir el micrófono (AudioRecord)"
                _state.update { it.copy(isListening = false, lastError = msg) }
                mainHandler.post { onError?.invoke(msg) }
                return@launch
            }

            val pcmChunks = mutableListOf<ShortArray>()
            val readBuf = ShortArray(1600) // 100 ms @ 16 kHz
            var totalSamples = 0
            var heardSpeech = false
            var silenceMs = 0L
            val maxSamples = sampleRate * 25 // max 25 seconds per utterance

            _state.update {
                it.copy(
                    isListening = true,
                    isTranscribing = false,
                    audioLevel = 0f,
                    recordingSeconds = 0f,
                    partialTranscript = "Habla ahora (pulsa Detener o haz silencio para enviar)...",
                    lastError = null
                )
            }

            try {
                recorder.startRecording()
                while (isActive && !stopRequested.get() && totalSamples < maxSamples) {
                    val read = recorder.read(readBuf, 0, readBuf.size)
                    if (read > 0) {
                        val copy = readBuf.copyOf(read)
                        pcmChunks.add(copy)
                        totalSamples += read

                        var sumSq = 0.0
                        for (i in 0 until read) {
                            val v = copy[i] / 32768.0
                            sumSq += v * v
                        }
                        val rms = sqrt(sumSq / read).toFloat()
                        val normalizedLevel = (rms * 10.0f).coerceIn(0f, 1f)
                        val chunkMs = (read * 1000L) / sampleRate

                        if (rms > 0.008f) {
                            heardSpeech = true
                            silenceMs = 0L
                        } else if (heardSpeech) {
                            silenceMs += chunkMs
                        }

                        _state.update {
                            it.copy(
                                audioLevel = normalizedLevel,
                                recordingSeconds = totalSamples / sampleRate.toFloat()
                            )
                        }

                        // Auto-stop after 2.0s of silence once speech has been captured
                        if (heardSpeech && silenceMs >= 2000L && totalSamples >= sampleRate / 2) {
                            break
                        }
                    } else if (read < 0) {
                        break
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }

            if (scoActiveForCall && !_state.value.isSpeaking) {
                releaseBluetoothSco()
            }

            if (totalSamples < sampleRate / 4) {
                _state.update {
                    it.copy(
                        isListening = false,
                        isTranscribing = false,
                        audioLevel = 0f,
                        partialTranscript = "",
                        lastError = "Grabación demasiado corta"
                    )
                }
                mainHandler.post { onError?.invoke("Grabación demasiado corta") }
                return@launch
            }

            _state.update {
                it.copy(
                    isListening = false,
                    isTranscribing = true,
                    audioLevel = 0f,
                    partialTranscript = "Transcribiendo localmente con Whisper.cpp..."
                )
            }

            val floatPcm = FloatArray(totalSamples)
            var offset = 0
            var peak = 0f
            for (chunk in pcmChunks) {
                for (s in chunk) {
                    val v = s / 32768.0f
                    val av = kotlin.math.abs(v)
                    if (av > peak) peak = av
                    floatPcm[offset++] = v
                }
            }

            // Reject ambient room noise / silence before calling Whisper
            if (!heardSpeech || peak < 0.025f) {
                _state.update {
                    it.copy(
                        isListening = false,
                        isTranscribing = false,
                        partialTranscript = "",
                        recordingSeconds = 0f,
                        lastError = "No se detectó voz (habla un poco más cerca del micrófono)"
                    )
                }
                mainHandler.post { onError?.invoke("No se detectó voz clara en el micrófono") }
                return@launch
            }

            // Gentle gain normalization (max 3.5x so ambient noise is never boosted into false speech)
            val gain = (0.75f / peak).coerceIn(1.0f, 3.5f)
            if (gain > 1.05f) {
                for (i in floatPcm.indices) {
                    floatPcm[i] = (floatPcm[i] * gain).coerceIn(-1.0f, 1.0f)
                }
            }

            // Trim excessive leading/trailing silence (keep 0.25s padding)
            val padSamples = sampleRate / 4
            var firstActive = 0
            while (firstActive < floatPcm.size && kotlin.math.abs(floatPcm[firstActive]) < 0.03f) firstActive++
            var lastActive = floatPcm.size - 1
            while (lastActive > firstActive && kotlin.math.abs(floatPcm[lastActive]) < 0.03f) lastActive--
            val trimStart = (firstActive - padSamples).coerceAtLeast(0)
            val trimEnd = (lastActive + padSamples).coerceAtMost(floatPcm.size - 1)
            val trimmedPcm = if (trimEnd > trimStart + sampleRate / 5) {
                floatPcm.copyOfRange(trimStart, trimEnd + 1)
            } else {
                floatPcm
            }

            val langCode = languageTag.substringBefore("-").lowercase(Locale.ROOT).ifBlank { "es" }
            val transcript = WhisperEngine.transcribe(trimmedPcm, langCode, nThreads = 4)
                .replace(Regex("\\[.*?\\]|\\(.*?\\)"), "")
                .replace("Transcripción clara en español.", "", ignoreCase = true)
                .trim()

            _state.update {
                it.copy(
                    isListening = false,
                    isTranscribing = false,
                    partialTranscript = "",
                    recordingSeconds = 0f,
                    lastError = if (transcript.isBlank()) "No se detectó voz clara" else null
                )
            }

            mainHandler.post {
                if (transcript.isNotBlank()) {
                    onResult(transcript)
                } else {
                    onError?.invoke("No se detectó voz clara")
                }
            }
        }
    }

    fun stopListening() {
        stopRequested.set(true)
    }

    fun speak(
        rawText: String,
        messageId: Long? = null,
        routeToBluetoothSco: Boolean = false,
        preferredBtDevice: String? = null,
        onDone: (() -> Unit)? = null
    ) {
        val cleaned = cleanForSpeech(rawText)
        if (cleaned.isBlank()) {
            onDone?.invoke()
            return
        }
        mainHandler.post {
            val engine = tts
            if (engine == null || !_state.value.ttsReady) {
                _state.update { it.copy(lastError = "TTS todavía inicializando o no disponible") }
                onDone?.invoke()
                return@post
            }

            if (routeToBluetoothSco) {
                routeBluetoothSco(true, preferredBtDevice)
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
            } else {
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
            }

            engine.stop()
            activeSpeakDoneCallback = onDone
            val chunks = splitIntoSpeechChunks(cleaned, maxChunkLen = 340)
            if (chunks.isEmpty()) {
                onDone?.invoke()
                return@post
            }

            _state.update { it.copy(isSpeaking = true, speakingMessageId = messageId, lastError = null) }
            chunks.forEachIndexed { idx, chunk ->
                val uid = "fold4_${UUID.randomUUID()}"
                if (idx == chunks.lastIndex) lastUtteranceId = uid
                val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                engine.speak(chunk, mode, null, uid)
            }
        }
    }

    fun stopSpeaking() {
        mainHandler.post {
            runCatching { tts?.stop() }
            lastUtteranceId = null
            activeSpeakDoneCallback = null
            _state.update { it.copy(isSpeaking = false, speakingMessageId = null) }
            if (scoActiveForCall && !_state.value.isListening) {
                releaseBluetoothSco()
            }
        }
    }

    fun release() {
        stopRequested.set(true)
        recordingJob?.cancel()
        WhisperEngine.unload()
        mainHandler.post {
            runCatching { tts?.stop() }
            runCatching { tts?.shutdown() }
            tts = null
            releaseBluetoothSco()
        }
    }

    companion object {
        const val WHISPER_FILE_NAME = "ggml-base-q5_1.bin"
        const val WHISPER_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q5_1.bin"

        fun cleanForSpeech(raw: String): String {
            var s = raw
            s = s.replace(Regex("(?s)<think>.*?</think>"), " ")
            val unclosedThink = s.indexOf("<think>")
            if (unclosedThink >= 0) s = s.substring(0, unclosedThink)
            val strayClose = s.indexOf("</think>")
            if (strayClose >= 0) s = s.substring(strayClose + 8)

            s = s.replace(Regex("(?s)```[a-zA-Z0-9_-]*\\s*.*?```"), " bloque de código. ")
            s = s.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
            s = s.replace(Regex("(?i)<br\\s*/?>"), ". ")
            s = s.replace(Regex("(?i)</(p|div|li|h[1-6]|tr)>"), ". ")
            s = s.replace(Regex("<[^>]+>"), " ")

            s = s.replace("&nbsp;", " ")
                .replace("&amp;", " y ")
                .replace("&lt;", " menor que ")
                .replace("&gt;", " mayor que ")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")

            s = s.replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), " ")
            s = s.replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
            s = s.replace(Regex("(?m)^\\s{0,3}#{1,6}\\s+"), "")
            s = s.replace(Regex("(?m)^\\s*[-*•]+\\s+"), "")
            s = s.replace(Regex("(?m)^\\s*>\\s*"), "")
            s = s.replace(Regex("\\*\\*|__|~~|`"), "")
            s = s.replace(Regex("(?<=\\s)\\*(?=\\S)|(?<=\\S)\\*(?=\\s)"), "")
            s = s.replace("|", ", ")
            return s.replace(Regex("\\s+"), " ").trim()
        }

        private fun splitIntoSpeechChunks(text: String, maxChunkLen: Int): List<String> {
            if (text.length <= maxChunkLen) return listOf(text)
            val sentences = text.split(Regex("(?<=[.!?¿¡;:])\\s+"))
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            for (sent in sentences) {
                val trimmed = sent.trim()
                if (trimmed.isEmpty()) continue
                if (cur.length + trimmed.length + 1 <= maxChunkLen) {
                    if (cur.isNotEmpty()) cur.append(' ')
                    cur.append(trimmed)
                } else {
                    if (cur.isNotEmpty()) {
                        out.add(cur.toString())
                        cur.clear()
                    }
                    if (trimmed.length <= maxChunkLen) {
                        cur.append(trimmed)
                    } else {
                        var start = 0
                        while (start < trimmed.length) {
                            val end = (start + maxChunkLen).coerceAtMost(trimmed.length)
                            val cut = if (end < trimmed.length) {
                                val space = trimmed.lastIndexOf(' ', end)
                                if (space > start) space else end
                            } else end
                            out.add(trimmed.substring(start, cut).trim())
                            start = cut
                        }
                    }
                }
            }
            if (cur.isNotEmpty()) out.add(cur.toString())
            return out
        }
    }
}

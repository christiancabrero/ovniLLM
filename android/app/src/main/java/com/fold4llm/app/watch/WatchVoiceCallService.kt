package com.fold4llm.app.watch

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.fold4llm.app.Fold4LlmApp
import com.fold4llm.app.MainActivity
import com.fold4llm.app.R
import com.fold4llm.app.data.ModelCatalog
import com.fold4llm.app.nativebridge.WhisperEngine
import com.fold4llm.app.voice.VoiceManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

data class WatchCallUiState(
    val active: Boolean = false,
    val phase: String = "Inactiva", // Escuchando en reloj, Transcribiendo, Pensando, Hablando en reloj
    val btDeviceName: String = "",
    val scoConnected: Boolean = false,
    val liveLevel: Float = 0f,
    val lastUserText: String = "",
    val lastAnswerPreview: String = "",
    val turnCount: Int = 0
)

/**
 * Bridge callback connecting WatchVoiceCallService (background foreground service)
 * with EngineViewModel (which owns the loaded local LLM & chat history).
 */
object WatchCallBridge {
    @Volatile
    var onPromptFromWatchCall: (suspend (prompt: String) -> String)? = null

    @Volatile
    var onReplyForWatchNotification: ((question: String, answer: String) -> Unit)? = null
}

/**
 * Full-duplex hands-free Bluetooth HFP/SCO Voice Call service for Xiaomi smartwatches
 * (such as Redmi Watch 6). Works even with the phone screen completely OFF/locked:
 *   Watch Mic (BT SCO) -> AudioRecord 16 kHz -> Whisper.cpp (offline) -> Local LLM
 *   -> Watch Notification (text) + Watch Speaker (TTS over BT SCO) -> Auto-listen next turn.
 *
 * User can end the call by tapping "Colgar" on the watch/phone notification or saying
 * "colgar" / "terminar llamada".
 */
class WatchVoiceCallService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var callJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var tts: TextToSpeech? = null
    private var ttsReadyDeferred = CompletableDeferred<Boolean>()
    @Volatile
    private var activeSpeakDeferred: CompletableDeferred<Unit>? = null
    @Volatile
    private var activeLastUtteranceId: String? = null

    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val largeIconBmp: Bitmap? by lazy {
        runCatching {
            val d = ContextCompat.getDrawable(this, R.mipmap.ic_launcher) ?: return@runCatching null
            val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            d.setBounds(0, 0, c.width, c.height)
            d.draw(c)
            bmp
        }.getOrNull()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        initCallTts()
    }

    private fun initCallTts() {
        tts = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.setLanguage(Locale.forLanguageTag("es-ES"))
                tts?.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == activeLastUtteranceId) {
                            activeSpeakDeferred?.complete(Unit)
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        activeSpeakDeferred?.complete(Unit)
                    }
                    override fun onError(utteranceId: String?, errorCode: Int) {
                        activeSpeakDeferred?.complete(Unit)
                    }
                })
                ttsReadyDeferred.complete(true)
            } else {
                ttsReadyDeferred.complete(false)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HANGUP -> {
                endCallAndStop()
                return START_NOT_STICKY
            }
            ACTION_MIC_HOLD_START -> {
                acquireWakeLock()
                runCatching {
                    startForeground(CALL_NOTIF_ID, buildCallNotification("Grabando voz desde Redmi Watch 6..."))
                }.onFailure {
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_MIC_HOLD_STOP -> {
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START_CALL -> {
                val targetName = intent.getStringExtra(EXTRA_DEVICE_NAME).orEmpty()
                val targetAddr = intent.getStringExtra(EXTRA_DEVICE_ADDR).orEmpty()
                val lang = intent.getStringExtra(EXTRA_LANGUAGE).orEmpty().ifBlank { "es-ES" }
                val rate = intent.getFloatExtra(EXTRA_SPEECH_RATE, 1.0f)
                val sendTextNotif = intent.getBooleanExtra(EXTRA_SEND_TEXT_NOTIF, true)

                acquireWakeLock()
                startForeground(CALL_NOTIF_ID, buildCallNotification("Conectando llamada con reloj..."))

                callJob?.cancel()
                callJob = scope.launch {
                    runVoiceCallLoop(targetName, targetAddr, lang, rate, sendTextNotif)
                }
            }
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private suspend fun runVoiceCallLoop(
        targetName: String,
        targetAddr: String,
        languageTag: String,
        speechRate: Float,
        sendTextNotif: Boolean
    ) {
        val whisperFile = File(ModelCatalog.modelsDir(applicationContext), VoiceManager.WHISPER_FILE_NAME)
        if (!whisperFile.exists() || !WhisperEngine.load(whisperFile.absolutePath)) {
            updateCallUi("Error: falta modelo Whisper", active = false)
            endCallAndStop()
            return
        }

        val btLabel = enableBluetoothScoRoute(targetName.ifBlank { targetAddr })
        val scoOk = btLabel != null
        val displayDev = btLabel ?: targetName.ifBlank { "Micrófono teléfono (sin BT SCO)" }

        _state.update {
            it.copy(
                active = true,
                phase = if (scoOk) "Llamada activa · $displayDev" else "Activa (sin SCO, usando teléfono)",
                btDeviceName = displayDev,
                scoConnected = scoOk,
                turnCount = 0
            )
        }
        updateNotification("Llamada IA activa · $displayDev")
        sendBridgeEvent(
            org.json.JSONObject()
                .put("type", "status")
                .put("state", "connecting")
                .put("detail", if (scoOk) "Audio BT HFP · $displayDev" else "Micrófono teléfono")
        )

        ttsReadyDeferred.await()
        tts?.setLanguage(Locale.forLanguageTag(languageTag))
        tts?.setSpeechRate(speechRate.coerceIn(0.75f, 1.75f))

        // Give Bluetooth HFP/SCO audio path ~700ms to settle before first greeting
        delay(700L)
        speakBlocking("Conectado. Habla cuando quieras.")

        val langCode = languageTag.substringBefore("-").lowercase(Locale.ROOT).ifBlank { "es" }

        while (scope.isActive && _state.value.active) {
            playBeep(ToneGenerator.TONE_PROP_BEEP)
            _state.update { it.copy(phase = "Escuchando en reloj...", liveLevel = 0f) }
            updateNotification("Escuchando en $displayDev · Habla ahora")
            sendBridgeEvent(
                org.json.JSONObject()
                    .put("type", "status")
                    .put("state", "listening")
                    .put("detail", "Habla ahora...")
            )

            val pcm = captureOneUtteranceBlocking()
            if (!scope.isActive || !_state.value.active) break
            if (pcm == null) {
                // Quiet timeout, keep listening in call mode
                delay(200L)
                continue
            }

            playBeep(ToneGenerator.TONE_PROP_ACK)
            _state.update { it.copy(phase = "Transcribiendo...", liveLevel = 0f) }
            updateNotification("Transcribiendo tu voz...")
            sendBridgeEvent(
                org.json.JSONObject()
                    .put("type", "status")
                    .put("state", "transcribing")
                    .put("detail", "Whisper local transcribiendo...")
            )

            val transcript = WhisperEngine.transcribe(pcm, langCode, nThreads = 4)
                .replace(Regex("\\[.*?\\]|\\(.*?\\)"), "")
                .trim()

            Log.i(TAG, "Watch call transcript: $transcript")
            if (transcript.isBlank()) {
                continue
            }

            sendBridgeEvent(
                org.json.JSONObject()
                    .put("type", "transcript")
                    .put("text", transcript)
            )

            // Voice command to hang up hands-free
            val lower = transcript.lowercase(Locale.ROOT)
            if (lower.contains("colgar llamada") || lower == "colgar" ||
                lower.contains("terminar llamada") || lower.contains("finalizar llamada")
            ) {
                speakBlocking("Llamada finalizada.")
                break
            }

            _state.update {
                it.copy(
                    phase = "Pensando respuesta...",
                    lastUserText = transcript,
                    turnCount = it.turnCount + 1
                )
            }
            updateNotification("Pensando: ${transcript.take(40)}")
            sendBridgeEvent(
                org.json.JSONObject()
                    .put("type", "status")
                    .put("state", "thinking")
                    .put("detail", "Generando respuesta local...")
            )

            val handler = WatchCallBridge.onPromptFromWatchCall
            val answer = if (handler != null) {
                runCatching { handler(transcript) }.getOrElse { "Error generando respuesta: ${it.message}" }
            } else {
                "Abre Fold4 MoE LLM y carga un modelo primero."
            }

            if (!scope.isActive || !_state.value.active) break

            val cleanSpoken = VoiceManager.cleanForSpeech(answer)
            _state.update {
                it.copy(
                    phase = "Hablando en reloj...",
                    lastAnswerPreview = cleanSpoken.take(140)
                )
            }
            updateNotification("Respondiendo en $displayDev...")
            sendBridgeEvent(
                org.json.JSONObject()
                    .put("type", "done")
                    .put("id", System.currentTimeMillis().toString())
                    .put("text", cleanSpoken.ifBlank { answer }.take(900))
            )
            sendBridgeEvent(
                org.json.JSONObject()
                    .put("type", "status")
                    .put("state", "speaking")
                    .put("detail", "Respondiendo en reloj...")
            )

            if (sendTextNotif && cleanSpoken.isNotBlank()) {
                WatchCallBridge.onReplyForWatchNotification?.invoke(transcript, cleanSpoken)
            }

            if (cleanSpoken.isNotBlank()) {
                speakBlocking(cleanSpoken)
            }
            delay(350L)
        }

        endCallAndStop()
    }

    @SuppressLint("MissingPermission")
    private fun captureOneUtteranceBlocking(): FloatArray? {
        val sampleRate = 16_000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufSize = (minBuf * 2).coerceAtLeast(8192)
        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize
            )
        }.getOrNull()

        if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder?.release() }
            return null
        }

        val chunks = mutableListOf<ShortArray>()
        val buf = ShortArray(1600) // 100 ms
        var totalSamples = 0
        var heardSpeech = false
        var silenceMs = 0L
        var idleMs = 0L
        val maxUtteranceSamples = sampleRate * 20

        try {
            recorder.startRecording()
            while (scope.isActive && _state.value.active && totalSamples < maxUtteranceSamples) {
                val n = recorder.read(buf, 0, buf.size)
                if (n <= 0) break

                var sumSq = 0.0
                for (i in 0 until n) {
                    val v = buf[i] / 32768.0
                    sumSq += v * v
                }
                val rms = sqrt(sumSq / n).toFloat()
                val chunkMs = (n * 1000L) / sampleRate
                _state.update { it.copy(liveLevel = (rms * 10f).coerceIn(0f, 1f)) }

                if (rms > 0.010f) {
                    heardSpeech = true
                    silenceMs = 0L
                    idleMs = 0L
                } else if (heardSpeech) {
                    silenceMs += chunkMs
                } else {
                    idleMs += chunkMs
                }

                if (heardSpeech) {
                    chunks.add(buf.copyOf(n))
                    totalSamples += n
                } else if (chunks.size < 4) {
                    // Keep small 400ms pre-roll ring buffer before speech onset
                    chunks.add(buf.copyOf(n))
                    totalSamples += n
                } else {
                    val dropped = chunks.removeAt(0)
                    totalSamples -= dropped.size
                    chunks.add(buf.copyOf(n))
                    totalSamples += n
                }

                // Stop turn after 1.7s of silence once user finished speaking
                if (heardSpeech && silenceMs >= 1700L && totalSamples >= sampleRate / 2) {
                    break
                }
                // Periodically yield if completely silent for 12s
                if (!heardSpeech && idleMs >= 12_000L) {
                    return null
                }
            }
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }

        if (!heardSpeech || totalSamples < sampleRate / 3) return null

        val pcm = FloatArray(totalSamples)
        var off = 0
        var peak = 0f
        for (c in chunks) {
            for (s in c) {
                val v = s / 32768.0f
                val av = abs(v)
                if (av > peak) peak = av
                pcm[off++] = v
            }
        }
        if (peak < 0.020f) return null
        val gain = (0.75f / peak).coerceIn(1.0f, 3.5f)
        if (gain > 1.05f) {
            for (i in pcm.indices) pcm[i] = (pcm[i] * gain).coerceIn(-1.0f, 1.0f)
        }
        return pcm
    }

    private suspend fun speakBlocking(text: String) {
        val engine = tts ?: return
        val deferred = CompletableDeferred<Unit>()
        activeSpeakDeferred = deferred
        val parts = text.split(Regex("(?<=[.!?¿¡;:])\\s+")).filter { it.isNotBlank() }
        val chunks = if (parts.isEmpty()) listOf(text) else parts
        chunks.forEachIndexed { idx, chunk ->
            val uid = "wcall_${UUID.randomUUID()}"
            if (idx == chunks.lastIndex) activeLastUtteranceId = uid
            val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(chunk.take(350), mode, null, uid)
        }
        deferred.await()
    }

    private fun playBeep(tone: Int) {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 65)
            tg.startTone(tone, 140)
            scope.launch {
                delay(220L)
                runCatching { tg.release() }
            }
        }
    }

    private fun enableBluetoothScoRoute(preferredNameOrAddr: String): String? {
        return runCatching {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val sco = devices.filter {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                val match = if (preferredNameOrAddr.isNotBlank()) {
                    sco.firstOrNull { d ->
                        d.address.equals(preferredNameOrAddr, ignoreCase = true) ||
                            d.productName?.toString()?.contains(preferredNameOrAddr, ignoreCase = true) == true
                    } ?: sco.firstOrNull()
                } else {
                    sco.firstOrNull()
                }
                if (match != null && audioManager.setCommunicationDevice(match)) {
                    return@runCatching match.productName?.toString()?.ifBlank { match.address } ?: "Bluetooth SCO"
                }
                null
            } else {
                @Suppress("DEPRECATION")
                audioManager.startBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = true
                preferredNameOrAddr.ifBlank { "Bluetooth SCO" }
            }
        }.getOrNull()
    }

    private fun releaseBluetoothScoRoute() {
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
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Fold4MoELLM::WatchVoiceCall").apply {
            setReferenceCounted(false)
            acquire(60 * 60 * 1000L) // up to 60 min call safety timeout
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    private fun updateCallUi(phase: String, active: Boolean) {
        _state.update { it.copy(active = active, phase = phase, liveLevel = 0f) }
    }

    private fun updateNotification(detail: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(CALL_NOTIF_ID, buildCallNotification(detail))
    }

    private fun buildCallNotification(detail: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 40,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val hangupIntent = PendingIntent.getService(
            this, 41,
            Intent(this, WatchVoiceCallService::class.java).apply { action = ACTION_HANGUP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, Fold4LlmApp.CHANNEL_INFERENCE)
            .setSmallIcon(R.drawable.ic_stat_fold4_png)
            .setLargeIcon(largeIconBmp)
            .setColor(0xFF34D399.toInt())
            .setContentTitle("Llamada IA · Reloj Bluetooth")
            .setContentText(detail)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Colgar llamada", hangupIntent)
            .build()
    }

    private fun sendBridgeEvent(payload: org.json.JSONObject) {
        runCatching {
            val i = Intent("com.fold4llm.watchbridge.INTERCONNECT_OUT").apply {
                setPackage("com.fold4llm.watchbridge")
                putExtra("pkg", "com.fold4llm.app")
                putExtra("payload", payload.toString())
            }
            sendBroadcast(i)
        }
    }

    private fun endCallAndStop() {
        _state.update { it.copy(active = false, phase = "Inactiva", liveLevel = 0f, scoConnected = false) }
        sendBridgeEvent(
            org.json.JSONObject()
                .put("type", "status")
                .put("state", "idle")
                .put("detail", "Llamada finalizada")
        )
        runCatching { com.fold4llm.app.nativebridge.NativeEngine.cancel() }
        callJob?.cancel()
        runCatching { tts?.stop() }
        activeSpeakDeferred?.complete(Unit)
        releaseBluetoothScoRoute()
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        _state.update { it.copy(active = false, phase = "Inactiva", liveLevel = 0f, scoConnected = false) }
        callJob?.cancel()
        scope.cancel()
        runCatching { tts?.stop(); tts?.shutdown() }
        releaseBluetoothScoRoute()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Fold4WatchCall"
        private const val CALL_NOTIF_ID = 4010
        const val ACTION_START_CALL = "com.fold4llm.app.WATCH_CALL_START"
        const val ACTION_HANGUP = "com.fold4llm.app.WATCH_CALL_HANGUP"
        const val ACTION_MIC_HOLD_START = "com.fold4llm.app.WATCH_MIC_HOLD_START"
        const val ACTION_MIC_HOLD_STOP = "com.fold4llm.app.WATCH_MIC_HOLD_STOP"
        const val EXTRA_DEVICE_NAME = "device_name"
        const val EXTRA_DEVICE_ADDR = "device_addr"
        const val EXTRA_LANGUAGE = "language"
        const val EXTRA_SPEECH_RATE = "speech_rate"
        const val EXTRA_SEND_TEXT_NOTIF = "send_text_notif"

        private val _state = MutableStateFlow(WatchCallUiState())
        val state: StateFlow<WatchCallUiState> = _state.asStateFlow()

        fun startCall(
            context: Context,
            deviceName: String,
            deviceAddress: String,
            language: String,
            speechRate: Float,
            sendTextNotif: Boolean
        ) {
            val i = Intent(context, WatchVoiceCallService::class.java).apply {
                action = ACTION_START_CALL
                putExtra(EXTRA_DEVICE_NAME, deviceName)
                putExtra(EXTRA_DEVICE_ADDR, deviceAddress)
                putExtra(EXTRA_LANGUAGE, language)
                putExtra(EXTRA_SPEECH_RATE, speechRate)
                putExtra(EXTRA_SEND_TEXT_NOTIF, sendTextNotif)
            }
            context.startForegroundService(i)
        }

        fun hangup(context: Context) {
            val i = Intent(context, WatchVoiceCallService::class.java).apply { action = ACTION_HANGUP }
            runCatching { context.startService(i) }
        }

        fun startMicHold(context: Context) {
            val i = Intent(context, WatchVoiceCallService::class.java).apply { action = ACTION_MIC_HOLD_START }
            context.startForegroundService(i)
        }

        fun stopMicHold(context: Context) {
            val i = Intent(context, WatchVoiceCallService::class.java).apply { action = ACTION_MIC_HOLD_STOP }
            runCatching { context.startService(i) }
        }
    }
}

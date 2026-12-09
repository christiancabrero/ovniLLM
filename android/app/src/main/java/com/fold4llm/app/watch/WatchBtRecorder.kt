package com.fold4llm.app.watch

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * Push-to-record voice recorder supporting both:
 *  - micMode = "watch": Bluetooth HFP/SCO microphone on the Redmi Watch 6
 *    (activates HFP Voice Recognition + AudioManager.setCommunicationDevice + preferredDevice)
 *  - micMode = "phone": Built-in MIX Fold 4 microphone
 *
 * Supports: Start -> Stop -> Playback -> Re-record -> Discard -> Send to Whisper+LLM.
 */
class WatchBtRecorder(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var recordJob: Job? = null
    private var playJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var activeHeadsetProxy: BluetoothHeadset? = null
    private var activeVrDevice: BluetoothDevice? = null

    @Volatile
    private var lastMicMode: String = MODE_WATCH

    private fun acquireLock() {
        if (wakeLock?.isHeld == true) return
        val pm = context.getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Fold4MoELLM::WatchBtRec").apply {
            setReferenceCounted(false)
            acquire(2 * 60 * 1000L)
        }
    }

    private fun releaseLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    @Volatile
    var isRecording: Boolean = false
        private set

    @Volatile
    private var lastPcmShorts: ShortArray? = null

    @Volatile
    private var lastDurationSec: Int = 0

    @SuppressLint("MissingPermission")
    fun startRecording(
        preferredWatchName: String,
        micMode: String = MODE_WATCH,
        onStarted: (btDevice: String) -> Unit,
        onStopped: (durationSec: Int, hasAudio: Boolean) -> Unit
    ) {
        stopPlayback()
        if (isRecording) stopRecording()
        lastPcmShorts = null
        lastDurationSec = 0
        lastMicMode = if (micMode.equals(MODE_PHONE, ignoreCase = true)) MODE_PHONE else MODE_WATCH

        recordJob = scope.launch {
            // InferenceService already holds microphone|connectedDevice FGS from when the model
            // was loaded in foreground; we only need a PARTIAL_WAKE_LOCK here.
            acquireLock()

            val useWatchMic = lastMicMode == MODE_WATCH
            val scoResult: ScoSetupResult = if (useWatchMic) {
                enableWatchBtSco(preferredWatchName)
            } else {
                releaseBtSco()
                val phoneMic = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
                ScoSetupResult(connected = false, label = "Micro movil", inputDevice = phoneMic)
            }

            val sampleRate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val audioSource = if (useWatchMic) {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            } else {
                MediaRecorder.AudioSource.MIC
            }
            val recorder = runCatching {
                AudioRecord.Builder()
                    .setAudioSource(audioSource)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes((minBuf * 2).coerceAtLeast(8192))
                    .build()
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord init failed (source=$audioSource)")
                runCatching { recorder?.release() }
                releaseBtSco()
                releaseLock()
                onStopped(0, false)
                return@launch
            }

            if (scoResult.inputDevice != null) {
                val prefOk = recorder.setPreferredDevice(scoResult.inputDevice)
                Log.i(
                    TAG,
                    "setPreferredDevice(${scoResult.inputDevice.productName}, type=${scoResult.inputDevice.type}) -> $prefOk"
                )
            }

            val chunks = mutableListOf<ShortArray>()
            val buf = ShortArray(1600) // 100ms
            isRecording = true
            if (useWatchMic && scoResult.connected) {
                playBeep(ToneGenerator.TONE_PROP_BEEP)
            }

            try {
                recorder.startRecording()
                // Read first frame so Android finalizes audio routing, then verify routedDevice
                val firstRead = recorder.read(buf, 0, buf.size)
                if (firstRead > 0) chunks.add(buf.copyOf(firstRead))
                val routed = recorder.routedDevice
                Log.i(
                    TAG,
                    "Recording started: mode=$lastMicMode scoOk=${scoResult.connected} " +
                        "routed=${routed?.productName} (type=${routed?.type})"
                )
                val finalLabel = when {
                    !useWatchMic -> "Micro movil"
                    routed?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        routed?.type == AudioDeviceInfo.TYPE_BLE_HEADSET ->
                        "Micro reloj (${routed.productName?.toString()?.ifBlank { "BT SCO" } ?: "BT SCO"})"
                    scoResult.connected ->
                        "Micro reloj (${scoResult.label})"
                    else ->
                        "SCO no disponible -> Micro movil"
                }
                onStarted(finalLabel)

                val startMs = System.currentTimeMillis()
                while (isActive && isRecording && (System.currentTimeMillis() - startMs) < 45_000L) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        chunks.add(buf.copyOf(read))
                    }
                }
            } finally {
                isRecording = false
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }

            if (useWatchMic && scoResult.connected) {
                playBeep(ToneGenerator.TONE_PROP_ACK)
            }
            val totalSamples = chunks.sumOf { it.size }
            if (totalSamples < 3200) {
                releaseBtSco()
                releaseLock()
                onStopped(0, false)
                return@launch
            }

            val merged = ShortArray(totalSamples)
            var pos = 0
            for (c in chunks) {
                System.arraycopy(c, 0, merged, pos, c.size)
                pos += c.size
            }
            lastPcmShorts = merged
            lastDurationSec = (totalSamples / sampleRate).coerceAtLeast(1)
            onStopped(lastDurationSec, true)
        }
    }

    fun stopRecording() {
        isRecording = false
    }

    fun playLastRecording() {
        val shorts = lastPcmShorts ?: return
        stopPlayback()
        playJob = scope.launch {
            runCatching {
                val usage = if (lastMicMode == MODE_WATCH) {
                    AudioAttributes.USAGE_VOICE_COMMUNICATION
                } else {
                    AudioAttributes.USAGE_MEDIA
                }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(usage)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(16_000)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes((shorts.size * 2).coerceAtLeast(4096))
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(shorts, 0, shorts.size)
                track.play()
                val durMs = (shorts.size * 1000L) / 16_000L + 200L
                delay(durMs)
                track.stop()
                track.release()
            }
        }
    }

    fun stopPlayback() {
        playJob?.cancel()
        playJob = null
    }

    fun discardRecording() {
        isRecording = false
        stopPlayback()
        lastPcmShorts = null
        lastDurationSec = 0
        releaseBtSco()
        releaseLock()
    }

    fun consumeRecordedFloatPcm(): FloatArray? {
        val shorts = lastPcmShorts ?: return null
        lastPcmShorts = null
        releaseBtSco()
        releaseLock()
        // Normalize lightly (max 3.5x gain) for crisp whisper.cpp recognition
        var peak = 0f
        val out = FloatArray(shorts.size) { i ->
            val f = shorts[i] / 32768f
            val a = abs(f)
            if (a > peak) peak = a
            f
        }
        Log.i(TAG, "consumeRecordedFloatPcm: samples=${shorts.size}, peak=$peak")
        // Reject dead silence so whisper.cpp never hallucinates "y" on empty buffers
        if (peak < 0.008f) return null
        if (peak in 0.008f..0.45f) {
            val gain = (0.75f / peak).coerceAtMost(8.0f)
            for (i in out.indices) out[i] = (out[i] * gain).coerceIn(-1f, 1f)
        }
        return out
    }

    private data class ScoSetupResult(
        val connected: Boolean,
        val label: String,
        val inputDevice: AudioDeviceInfo?
    )

    /**
     * Activates the Redmi Watch 6 Bluetooth HFP/SCO audio link on Android 12-16 (HyperOS).
     * 1) Sets AudioManager.MODE_IN_COMMUNICATION
     * 2) Calls setCommunicationDevice(watchScoDevice)
     * 3) Also activates HFP audio via BluetoothHeadset.startVoiceRecognition(watchBtDevice)
     *    (crucial when HyperOS HeadsetService has mActiveDevice == null)
     * 4) Waits up to 2.5s for SCO_AUDIO_STATE_CONNECTED / BluetoothHeadset.isAudioConnected()
     * 5) Returns the TYPE_BLUETOOTH_SCO input AudioDeviceInfo for AudioRecord.setPreferredDevice()
     */
    @SuppressLint("MissingPermission")
    private suspend fun enableWatchBtSco(preferred: String): ScoSetupResult {
        releaseBtSco()

        val scoConnectedDeferred = CompletableDeferred<Boolean>()
        val scoReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val state = intent?.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1) ?: -1
                Log.i(TAG, "ACTION_SCO_AUDIO_STATE_UPDATED -> state=$state")
                if (state == AudioManager.SCO_AUDIO_STATE_CONNECTED) {
                    scoConnectedDeferred.complete(true)
                }
            }
        }
        runCatching {
            context.registerReceiver(
                scoReceiver,
                IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
            )
        }

        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION

            var chosenLabel = preferred.ifBlank { "REDMI Watch 6" }
            var commSet = false

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val commDevs = audioManager.availableCommunicationDevices
                Log.i(
                    TAG,
                    "availableCommunicationDevices: " +
                        commDevs.joinToString { "${it.productName}(t=${it.type},a=${it.address})" }
                )
                val btDevs = commDevs.filter {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                val match = selectBestDevice(btDevs, preferred)
                if (match != null) {
                    commSet = audioManager.setCommunicationDevice(match)
                    chosenLabel = match.productName?.toString()?.ifBlank { match.address } ?: chosenLabel
                    Log.i(TAG, "setCommunicationDevice($chosenLabel) -> $commSet")
                }
            }

            // Connect to BluetoothHeadset proxy to ensure watch is active HFP device & SCO opens
            val btAdapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            val headsetDeferred = CompletableDeferred<BluetoothHeadset?>()
            if (btAdapter != null && btAdapter.isEnabled) {
                val ok = btAdapter.getProfileProxy(
                    context,
                    object : BluetoothProfile.ServiceListener {
                        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                            if (profile == BluetoothProfile.HEADSET) {
                                headsetDeferred.complete(proxy as? BluetoothHeadset)
                            }
                        }

                        override fun onServiceDisconnected(profile: Int) {}
                    },
                    BluetoothProfile.HEADSET
                )
                if (!ok) headsetDeferred.complete(null)
            } else {
                headsetDeferred.complete(null)
            }

            val headset = withTimeoutOrNull(900L) { headsetDeferred.await() }
            activeHeadsetProxy = headset
            var watchBtDev: BluetoothDevice? = null
            if (headset != null) {
                val connected = runCatching { headset.connectedDevices }.getOrDefault(emptyList())
                Log.i(
                    TAG,
                    "HFP connectedDevices: " + connected.joinToString { "${it.name}(${it.address})" }
                )
                watchBtDev = connected.firstOrNull { d ->
                    preferred.isNotBlank() && (
                        d.name?.contains(preferred, ignoreCase = true) == true ||
                            d.address.equals(preferred, ignoreCase = true)
                        )
                } ?: connected.firstOrNull { d ->
                    d.name?.contains("watch", ignoreCase = true) == true ||
                        d.name?.contains("redmi", ignoreCase = true) == true
                } ?: connected.firstOrNull()

                if (watchBtDev != null) {
                    chosenLabel = watchBtDev.name?.ifBlank { watchBtDev.address } ?: chosenLabel
                    if (!headset.isAudioConnected(watchBtDev)) {
                        val vrOk = runCatching { headset.startVoiceRecognition(watchBtDev) }.getOrDefault(false)
                        Log.i(TAG, "headset.startVoiceRecognition(${watchBtDev.name}) -> $vrOk")
                        if (vrOk) activeVrDevice = watchBtDev
                    }
                }
            }

            if (!commSet) {
                @Suppress("DEPRECATION")
                runCatching {
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                }
            }

            // Wait up to 2400ms for SCO audio channel to actually open on the watch
            var scoActive = false
            val deadline = System.currentTimeMillis() + 2400L
            while (System.currentTimeMillis() < deadline) {
                val hfpAudio = watchBtDev != null &&
                    runCatching { headset?.isAudioConnected(watchBtDev) == true }.getOrDefault(false)
                val commIsBt = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (audioManager.communicationDevice?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        audioManager.communicationDevice?.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                @Suppress("DEPRECATION")
                val legacySco = audioManager.isBluetoothScoOn
                if (scoConnectedDeferred.isCompleted || hfpAudio || (commIsBt && legacySco)) {
                    scoActive = true
                    break
                }
                // Re-try setCommunicationDevice once HFP becomes active
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !commIsBt) {
                    val btDevs = audioManager.availableCommunicationDevices.filter {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    }
                    val m = selectBestDevice(btDevs, preferred)
                    if (m != null) audioManager.setCommunicationDevice(m)
                }
                delay(120L)
            }

            // Extra settle time for watch mic DSP
            if (scoActive) delay(220L)

            val inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            Log.i(
                TAG,
                "GET_DEVICES_INPUTS: " +
                    inputs.joinToString { "${it.productName}(t=${it.type},a=${it.address})" }
            )
            val btInputs = inputs.filter {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
            val scoInput = selectBestDevice(btInputs, preferred)
            val finalConnected = scoActive || scoInput != null
            Log.i(
                TAG,
                "enableWatchBtSco done: scoActive=$scoActive scoInput=${scoInput?.productName} label=$chosenLabel"
            )
            return ScoSetupResult(
                connected = finalConnected,
                label = chosenLabel,
                inputDevice = scoInput
            )
        } finally {
            runCatching { context.unregisterReceiver(scoReceiver) }
        }
    }

    private fun selectBestDevice(devs: List<AudioDeviceInfo>, preferred: String): AudioDeviceInfo? {
        if (devs.isEmpty()) return null
        if (preferred.isNotBlank()) {
            devs.firstOrNull { d ->
                d.address.equals(preferred, ignoreCase = true) ||
                    d.productName?.toString()?.contains(preferred, ignoreCase = true) == true
            }?.let { return it }
        }
        devs.firstOrNull { d ->
            val n = d.productName?.toString().orEmpty()
            n.contains("watch", ignoreCase = true) || n.contains("redmi", ignoreCase = true)
        }?.let { return it }
        return devs.firstOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun releaseBtSco() {
        runCatching {
            val dev = activeVrDevice
            val proxy = activeHeadsetProxy
            if (dev != null && proxy != null) {
                runCatching { proxy.stopVoiceRecognition(dev) }
            }
            if (proxy != null) {
                val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                runCatching { adapter?.closeProfileProxy(BluetoothProfile.HEADSET, proxy) }
            }
            activeVrDevice = null
            activeHeadsetProxy = null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            }
            @Suppress("DEPRECATION")
            runCatching {
                audioManager.isBluetoothScoOn = false
                audioManager.stopBluetoothSco()
            }
            audioManager.mode = AudioManager.MODE_NORMAL
        }
    }

    private fun playBeep(tone: Int) {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 75)
            tg.startTone(tone, 140)
            Thread.sleep(160)
            tg.release()
        }
    }

    companion object {
        private const val TAG = "WatchBtRecorder"
        const val MODE_WATCH = "watch"
        const val MODE_PHONE = "phone"
    }
}

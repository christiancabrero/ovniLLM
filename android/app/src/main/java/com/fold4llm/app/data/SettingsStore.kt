package com.fold4llm.app.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class EngineSettings(
    val backendMode: String = "AUTO",       // AUTO, HTP0, HTP_DUAL, OPENCL, CPU
    val nCtx: Int = 2048,
    val nGpuLayers: Int = 99,
    val nThreads: Int = 4,
    val nBatch: Int = 256,
    val nUbatch: Int = 128,
    val kvQuant: String = "F16",            // F16, Q8_0, Q4_0
    val loadMode: String = "MMAP",          // MMAP, NONE, DIRECT_IO
    val lazyMode: String = "AUTO",          // AUTO, OFF, ON
    val moeCacheMb: Int = 0,                // 0 = disabled, >0 = device MoE cache MB
    val loadMtp: Boolean = false,
    val temperature: Float = 0.7f,
    val topP: Float = 0.9f,
    val topK: Int = 40,
    val minP: Float = 0.05f,
    val repeatPenalty: Float = 1.05f,
    val maxTokens: Int = 512,
    val enableThinking: Boolean = false,
    val maxSkinTempC: Float = 45.0f,
    val maxBatteryTempC: Float = 43.0f,
    val useExternalServer: Boolean = false,
    val externalServerUrl: String = "http://127.0.0.1:8080",
    // Voice mode (STT + TTS)
    val voiceAutoSpeak: Boolean = false,
    val voiceAutoSend: Boolean = true,
    val voiceSpeechRate: Float = 1.0f,
    val voiceLanguage: String = "es-ES",
    // Xiaomi Watch / Redmi Watch 6 Bluetooth Bridge
    val watchBridgeEnabled: Boolean = false,
    val watchDeviceAddress: String = "",
    val watchDeviceName: String = "",
    val watchAuthKey: String = "",
    val watchReplyMode: String = "BOTH",   // TEXT, AUDIO, BOTH
    val watchRouteAudioSco: Boolean = true,
    // Browser Agent default browser package (empty = system default)
    val preferredBrowserPkg: String = ""
)

object SettingsStore {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private fun file(context: Context): File = File(context.filesDir, "engine_settings.json")

    fun load(context: Context): EngineSettings {
        val f = file(context)
        if (!f.exists()) return EngineSettings()
        return runCatching { json.decodeFromString<EngineSettings>(f.readText()) }
            .getOrDefault(EngineSettings())
    }

    fun save(context: Context, settings: EngineSettings) {
        file(context).writeText(json.encodeToString(settings))
    }
}

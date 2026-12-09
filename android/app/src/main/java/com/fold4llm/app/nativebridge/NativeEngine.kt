package com.fold4llm.app.nativebridge

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

interface LoadProgressCallback {
    fun onProgress(progress: Float)
}

interface TokenStreamCallback {
    fun onToken(token: String)
}

@Serializable
data class BackendDeviceInfo(
    val index: Int = 0,
    val name: String = "",
    val description: String = "",
    val type: String = "",
    val freeMb: Long = 0,
    val totalMb: Long = 0
)

@Serializable
data class InitBackendsResponse(
    val ok: Boolean = false,
    val nativeLibDir: String = "",
    val devices: List<BackendDeviceInfo> = emptyList()
)

@Serializable
data class MemoryInfo(
    val memTotalMb: Long = 0,
    val memAvailMb: Long = 0,
    val swapTotalMb: Long = 0,
    val swapFreeMb: Long = 0,
    val rssMb: Long = 0,
    val pssMb: Long = 0,
    val swapPssMb: Long = 0,
    val dmaBufMb: Long = 0,
    val majflt: Long = 0,
    val minflt: Long = 0
)

@Serializable
data class ThermalInfo(
    val cpuMaxC: Float = -1f,
    val gpuMaxC: Float = -1f,
    val nspMaxC: Float = -1f,
    val ddrC: Float = -1f,
    val skinC: Float = -1f,
    val batteryC: Float = -1f
)

@Serializable
data class TelemetryResponse(
    val memory: MemoryInfo = MemoryInfo(),
    val thermal: ThermalInfo = ThermalInfo(),
    val loaded: Boolean = false,
    val activeBackend: String = "NONE",
    val nPast: Int = 0,
    val nCtx: Int = 0
)

@Serializable
data class HexagonProbeInfo(
    val libLoaded: Boolean = false,
    val rpcmemOk: Boolean = false,
    val unsignedPdOk: Boolean = false,
    val archVer: Long = 0,
    val hvx128bCount: Long = 0,
    val vtcmBytes: Long = 0,
    val asyncFastRpc: Long = 0,
    val note: String = ""
)

@Serializable
data class OpenClProbeInfo(
    val available: Boolean = false,
    val deviceName: String = "",
    val version: String = "",
    val computeUnits: Int = 0,
    val globalMemGib: Double = 0.0,
    val maxAllocGib: Double = 0.0
)

@Serializable
data class UfsRandomRow(
    val blockKb: Int = 0,
    val mbS: Double = 0.0,
    val iops: Double = 0.0,
    val p50Us: Double = 0.0,
    val p95Us: Double = 0.0
)

@Serializable
data class UfsProbeInfo(
    val ok: Boolean = false,
    val usedODirect: Boolean = false,
    val seqWriteMbs: Double = 0.0,
    val seqReadMbs: Double = 0.0,
    val error: String = "",
    val randomReads: List<UfsRandomRow> = emptyList()
)

@Serializable
data class HardwareProbeResponse(
    val hexagon: HexagonProbeInfo = HexagonProbeInfo(),
    val opencl: OpenClProbeInfo = OpenClProbeInfo(),
    val ufs: UfsProbeInfo = UfsProbeInfo(),
    val ggmlDevices: List<BackendDeviceInfo> = emptyList(),
    val memory: MemoryInfo = MemoryInfo(),
    val thermal: ThermalInfo = ThermalInfo()
)

@Serializable
data class LoadModelResponse(
    val ok: Boolean = false,
    val error: String = "",
    val loadMs: Double = 0.0,
    val backend: String = "",
    val architecture: String = "",
    val modelName: String = "",
    val nParams: Long = 0,
    val modelSizeBytes: Long = 0,
    val nLayers: Int = 0,
    val nLayerNextn: Int = 0,
    val nCtx: Int = 0,
    val memBefore: MemoryInfo = MemoryInfo(),
    val memAfter: MemoryInfo = MemoryInfo()
)

@Serializable
data class GenerateResponse(
    val ok: Boolean = false,
    val cancelled: Boolean = false,
    val error: String = "",
    val promptTokens: Int = 0,
    val genTokens: Int = 0,
    val prefillMs: Double = 0.0,
    val prefillTps: Double = 0.0,
    val decodeMs: Double = 0.0,
    val decodeTps: Double = 0.0,
    val ttftMs: Double = 0.0,
    val nPast: Int = 0,
    val text: String = "",
    val memory: MemoryInfo = MemoryInfo(),
    val thermal: ThermalInfo = ThermalInfo()
)

@Serializable
data class OpBreakdownRow(
    val backend: String = "",
    val op: String = "",
    val count: Long = 0
)

@Serializable
data class BenchRunResponse(
    val ok: Boolean = false,
    val rc: Int = 0,
    val error: String = "",
    val promptTokens: Int = 0,
    val genTokens: Int = 0,
    val prefillMs: Double = 0.0,
    val prefillTps: Double = 0.0,
    val decodeMs: Double = 0.0,
    val decodeTps: Double = 0.0,
    val ttftMs: Double = 0.0,
    val deltaMajflt: Long = 0,
    val deltaMinflt: Long = 0,
    val memoryBefore: MemoryInfo = MemoryInfo(),
    val memoryAfter: MemoryInfo = MemoryInfo(),
    val thermal: ThermalInfo = ThermalInfo(),
    val backendTotals: Map<String, Long> = emptyMap(),
    val opBreakdown: List<OpBreakdownRow> = emptyList()
)

object NativeEngine {
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
    }

    @Volatile
    private var loadedLib = false

    @Volatile
    var loadError: String? = null
        private set

    fun ensureLoaded(): Boolean {
        if (loadedLib) return true
        return try {
            System.loadLibrary("fold4_engine")
            loadedLib = true
            true
        } catch (t: Throwable) {
            loadError = "${t::class.java.simpleName}: ${t.message}"
            false
        }
    }

    private external fun nativeInitBackends(nativeLibDir: String, hexagonNdev: Int): String
    private external fun nativeRunHardwareProbe(scratchFilePath: String, ufsSizeMb: Int): String
    private external fun nativeGetTelemetry(): String
    private external fun nativeLoadModel(
        modelPath: String,
        backendMode: String,
        nCtx: Int,
        nGpuLayers: Int,
        nThreads: Int,
        nBatch: Int,
        nUbatch: Int,
        kvQuant: String,
        loadMode: String,
        lazyMode: String,
        moeCacheMb: Int,
        loadMtp: Boolean,
        progressCb: LoadProgressCallback?
    ): String

    private external fun nativeUnloadModel()
    private external fun nativeCancel()
    private external fun nativeClearContext()
    private external fun nativeApplyChatTemplate(
        roles: Array<String>,
        contents: Array<String>,
        addAssistant: Boolean
    ): String

    private external fun nativeGenerate(
        prompt: String,
        maxTokens: Int,
        temp: Float,
        topP: Float,
        topK: Int,
        minP: Float,
        repeatPenalty: Float,
        clearHistory: Boolean,
        tokenCb: TokenStreamCallback?
    ): String

    private external fun nativeRunBenchPrefillDecode(
        promptTokens: Int,
        genTokens: Int,
        dropCache: Boolean,
        traceOps: Boolean
    ): String

    fun initBackends(nativeLibDir: String, hexagonNdev: Int = 1): InitBackendsResponse {
        if (!ensureLoaded()) return InitBackendsResponse(ok = false)
        return json.decodeFromString(nativeInitBackends(nativeLibDir, hexagonNdev))
    }

    fun runHardwareProbe(scratchFilePath: String, ufsSizeMb: Int = 128): HardwareProbeResponse {
        if (!ensureLoaded()) return HardwareProbeResponse()
        return json.decodeFromString(nativeRunHardwareProbe(scratchFilePath, ufsSizeMb))
    }

    fun getTelemetry(): TelemetryResponse {
        if (!ensureLoaded()) return TelemetryResponse()
        return json.decodeFromString(nativeGetTelemetry())
    }

    fun loadModel(
        modelPath: String,
        backendMode: String,
        nCtx: Int,
        nGpuLayers: Int,
        nThreads: Int,
        nBatch: Int,
        nUbatch: Int,
        kvQuant: String,
        loadMode: String,
        lazyMode: String,
        moeCacheMb: Int,
        loadMtp: Boolean,
        progressCb: LoadProgressCallback?
    ): LoadModelResponse {
        if (!ensureLoaded()) return LoadModelResponse(ok = false, error = loadError ?: "Engine not loaded")
        return json.decodeFromString(
            nativeLoadModel(
                modelPath, backendMode, nCtx, nGpuLayers, nThreads, nBatch, nUbatch,
                kvQuant, loadMode, lazyMode, moeCacheMb, loadMtp, progressCb
            )
        )
    }

    fun unloadModel() {
        if (loadedLib) nativeUnloadModel()
    }

    fun cancel() {
        if (loadedLib) nativeCancel()
    }

    fun clearContext() {
        if (loadedLib) nativeClearContext()
    }

    fun applyChatTemplate(
        messages: List<Pair<String, String>>,
        addAssistant: Boolean = true
    ): String {
        if (!loadedLib || messages.isEmpty()) return ""
        val roles = messages.map { it.first }.toTypedArray()
        val contents = messages.map { it.second }.toTypedArray()
        return nativeApplyChatTemplate(roles, contents, addAssistant)
    }

    fun generate(
        prompt: String,
        maxTokens: Int,
        temp: Float,
        topP: Float,
        topK: Int,
        minP: Float,
        repeatPenalty: Float,
        clearHistory: Boolean,
        tokenCb: TokenStreamCallback?
    ): GenerateResponse {
        if (!ensureLoaded()) return GenerateResponse(ok = false, error = loadError ?: "Engine not loaded")
        return json.decodeFromString(
            nativeGenerate(prompt, maxTokens, temp, topP, topK, minP, repeatPenalty, clearHistory, tokenCb)
        )
    }

    fun runBenchPrefillDecode(
        promptTokens: Int,
        genTokens: Int,
        dropCache: Boolean = false,
        traceOps: Boolean = false
    ): BenchRunResponse {
        if (!ensureLoaded()) return BenchRunResponse(ok = false, error = loadError ?: "Engine not loaded")
        return json.decodeFromString(
            nativeRunBenchPrefillDecode(promptTokens, genTokens, dropCache, traceOps)
        )
    }
}

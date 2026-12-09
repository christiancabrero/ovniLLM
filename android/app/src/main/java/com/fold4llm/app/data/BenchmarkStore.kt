package com.fold4llm.app.data

import android.content.Context
import com.fold4llm.app.nativebridge.HardwareProbeResponse
import com.fold4llm.app.nativebridge.MemoryInfo
import com.fold4llm.app.nativebridge.OpBreakdownRow
import com.fold4llm.app.nativebridge.ThermalInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class MetricStats(
    val median: Double = 0.0,
    val iqr: Double = 0.0,
    val min: Double = 0.0,
    val max: Double = 0.0,
    val samples: List<Double> = emptyList()
)

@Serializable
data class PrefillRow(
    val promptTokens: Int,
    val tps: MetricStats,
    val latencyMs: MetricStats
)

@Serializable
data class NeedleRow(
    val contextTokens: Int,
    val positionRatio: Float,
    val needleCode: String,
    val passed: Boolean,
    val outputSnippet: String,
    val latencyMs: Double
)

@Serializable
data class StabilitySample(
    val round: Int,
    val elapsedSec: Double,
    val decodeTps: Double,
    val prefillTps: Double,
    val pssMb: Long,
    val dmaBufMb: Long,
    val skinC: Float,
    val batteryC: Float,
    val nspMaxC: Float,
    val cpuMaxC: Float,
    val error: String = ""
)

@Serializable
data class UfsStreamingComparison(
    val warmPrefillTps: Double = 0.0,
    val warmDecodeTps: Double = 0.0,
    val warmMajflt: Long = 0,
    val warmPssMb: Long = 0,
    val coldPrefillTps: Double = 0.0,
    val coldDecodeTps: Double = 0.0,
    val coldMajflt: Long = 0,
    val coldPssMb: Long = 0,
    val note: String = ""
)

@Serializable
data class BenchmarkReport(
    val id: String,
    val timestampIso: String,
    val deviceModel: String,
    val androidVersion: String,
    val soc: String,
    val kernel: String,
    val modelName: String,
    val modelSource: String,
    val modelSha256: String,
    val quantization: String,
    val totalParams: Long,
    val modelSizeBytes: Long,
    val backendUsed: String,
    val settings: EngineSettings,
    val warmupRuns: Int = 1,
    val repeatRuns: Int = 3,
    val hardwareProbe: HardwareProbeResponse? = null,
    // 1. Load
    val loadTimeMs: Double? = null,
    val loadMemBefore: MemoryInfo? = null,
    val loadMemAfter: MemoryInfo? = null,
    // 2. Prefill
    val prefillRows: List<PrefillRow> = emptyList(),
    // 3. Generation
    val decodeTps: MetricStats? = null,
    val ttftMs: MetricStats? = null,
    val genTokens: Int = 0,
    // 4. Needle
    val needleRows: List<NeedleRow> = emptyList(),
    // 5. Stability
    val stabilitySamples: List<StabilitySample> = emptyList(),
    val stabilityAbortedByThermal: Boolean = false,
    // 6. Backend op breakdown
    val backendOpTotals: Map<String, Long> = emptyMap(),
    val topOps: List<OpBreakdownRow> = emptyList(),
    // 7. Large tables / UFS cold vs warm
    val ufsComparison: UfsStreamingComparison? = null,
    // 8. MTP
    val mtpSupported: Boolean = false,
    val mtpStatusNote: String = "No soportado por el checkpoint/backend actual.",
    val peakPssMb: Long = 0,
    val peakDmaBufMb: Long = 0,
    val endThermal: ThermalInfo? = null
)

object BenchmarkStore {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private fun dir(context: Context): File {
        val d = File(context.filesDir, "benchmarks")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun save(context: Context, report: BenchmarkReport): File {
        val f = File(dir(context), "bench_${report.id}.json")
        f.writeText(json.encodeToString(report))
        return f
    }

    fun loadAll(context: Context): List<BenchmarkReport> {
        return dir(context).listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            ?.mapNotNull { f -> runCatching { json.decodeFromString<BenchmarkReport>(f.readText()) }.getOrNull() }
            ?: emptyList()
    }
}

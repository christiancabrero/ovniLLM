package com.fold4llm.app.engine

import android.content.Context
import android.os.Build
import com.fold4llm.app.data.BenchmarkReport
import com.fold4llm.app.data.BenchmarkStore
import com.fold4llm.app.data.EngineSettings
import com.fold4llm.app.data.MetricStats
import com.fold4llm.app.data.ModelEntry
import com.fold4llm.app.data.NeedleRow
import com.fold4llm.app.data.PrefillRow
import com.fold4llm.app.data.StabilitySample
import com.fold4llm.app.data.UfsStreamingComparison
import com.fold4llm.app.nativebridge.LoadModelResponse
import com.fold4llm.app.nativebridge.NativeEngine
import com.fold4llm.app.nativebridge.ThermalInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

object BenchmarkRunner {
    fun computeStats(samples: List<Double>): MetricStats {
        if (samples.isEmpty()) return MetricStats()
        val s = samples.sorted()
        val n = s.size
        val med = if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
        val q1 = s[(n * 0.25).toInt().coerceIn(0, n - 1)]
        val q3 = s[(n * 0.75).toInt().coerceIn(0, n - 1)]
        return MetricStats(
            median = med,
            iqr = q3 - q1,
            min = s.first(),
            max = s.last(),
            samples = samples
        )
    }

    private fun isThermallyUnsafe(t: ThermalInfo, settings: EngineSettings): Boolean {
        return (t.skinC > 0 && t.skinC >= settings.maxSkinTempC) ||
            (t.batteryC > 0 && t.batteryC >= settings.maxBatteryTempC)
    }

    private fun buildNeedlePrompt(approxTokens: Int, ratio: Float, code: String): String {
        val filler = "El registro técnico describe métricas locales de almacenamiento UFS, cachés de expertos y latencias de memoria unificada en dispositivos móviles. "
        val totalChunks = (approxTokens / 26).coerceAtLeast(8)
        val insertIdx = (totalChunks * ratio).toInt().coerceIn(1, totalChunks - 1)
        val userBody = StringBuilder("Lee el siguiente texto:\n")
        for (i in 0 until totalChunks) {
            if (i == insertIdx) {
                userBody.append("CLAVE_SECRETA_VERIFICACION: ").append(code).append(". ")
            }
            userBody.append("[").append(i).append("] ").append(filler)
        }
        userBody.append("\nResponde únicamente con el valor exacto de CLAVE_SECRETA_VERIFICACION.")

        val sysMsg = "Eres un asistente preciso. Extrae exactamente el código solicitado sin texto adicional."
        val usrMsg = userBody.toString()
        val templated = NativeEngine.applyChatTemplate(
            listOf("system" to sysMsg, "user" to usrMsg),
            addAssistant = true
        )
        if (templated.isNotBlank()) return templated

        return "<|im_start|>system\n$sysMsg<|im_end|>\n<|im_start|>user\n$usrMsg<|im_end|>\n<|im_start|>assistant\n"
    }

    fun runFullSuite(
        context: Context,
        model: ModelEntry,
        loadInfo: LoadModelResponse,
        settings: EngineSettings,
        repeatRuns: Int = 3,
        stabilityRounds: Int = 5,
        onStatus: (String) -> Unit
    ): BenchmarkReport {
        val tsId = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val tsIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date())
        var peakPss = maxOf(loadInfo.memAfter.pssMb, loadInfo.memBefore.pssMb)
        var peakDma = maxOf(loadInfo.memAfter.dmaBufMb, loadInfo.memBefore.dmaBufMb)

        fun trackMem(pss: Long, dma: Long) {
            if (pss > peakPss) peakPss = pss
            if (dma > peakDma) peakDma = dma
        }

        // 0. Hardware & UFS O_DIRECT probe
        onStatus("0/8 Sonda de hardware (Hexagon v75, OpenCL, UFS O_DIRECT)...")
        val scratchPath = File(context.cacheDir, "ufs_probe_128m.bin").absolutePath
        val hwProbe = NativeEngine.runHardwareProbe(scratchPath, 128)

        // Warmup run (discarded from medians)
        onStatus("Calentamiento inicial (1 ejecución descartada)...")
        NativeEngine.runBenchPrefillDecode(64, 16, dropCache = false, traceOps = false)

        // 2. Prefill across multiple prompt sizes
        val promptSizes = listOf(64, 256, 512).filter { it < settings.nCtx - 64 }
        val prefillRows = mutableListOf<PrefillRow>()
        for (pLen in promptSizes) {
            val tpsSamples = mutableListOf<Double>()
            val latSamples = mutableListOf<Double>()
            for (r in 1..repeatRuns) {
                onStatus("2/8 Prefill $pLen tok ($r/$repeatRuns)...")
                val res = NativeEngine.runBenchPrefillDecode(pLen, 4, dropCache = false, traceOps = false)
                if (!res.ok) break
                tpsSamples.add(res.prefillTps)
                latSamples.add(res.prefillMs)
                trackMem(res.memoryAfter.pssMb, res.memoryAfter.dmaBufMb)
            }
            if (tpsSamples.isNotEmpty()) {
                prefillRows.add(PrefillRow(pLen, computeStats(tpsSamples), computeStats(latSamples)))
            }
        }

        // 3. Sustained Generation (decode) + TTFT
        val genLen = 64
        val decodeSamples = mutableListOf<Double>()
        val ttftSamples = mutableListOf<Double>()
        for (r in 1..repeatRuns) {
            onStatus("3/8 Generación sostenida ($genLen tok, $r/$repeatRuns)...")
            val res = NativeEngine.runBenchPrefillDecode(128, genLen, dropCache = false, traceOps = false)
            if (!res.ok) break
            decodeSamples.add(res.decodeTps)
            ttftSamples.add(res.ttftMs)
            trackMem(res.memoryAfter.pssMb, res.memoryAfter.dmaBufMb)
        }

        // 4. Needle-in-a-Haystack at 10%, 50%, 90%
        val needleCtx = minOf(settings.nCtx - 128, 1024).coerceAtLeast(256)
        val needleRows = mutableListOf<NeedleRow>()
        for (ratio in listOf(0.10f, 0.50f, 0.90f)) {
            val code = "F4-${Random.nextInt(100000, 999999)}"
            onStatus("4/8 Aguja en contexto (${(ratio * 100).toInt()}%, $needleCtx tok)...")
            val prompt = buildNeedlePrompt(needleCtx, ratio, code)
            val gen = NativeEngine.generate(
                prompt = prompt,
                maxTokens = 32,
                temp = 0.0f,
                topP = 1.0f,
                topK = 1,
                minP = 0.0f,
                repeatPenalty = 1.0f,
                clearHistory = true,
                tokenCb = null
            )
            trackMem(gen.memory.pssMb, gen.memory.dmaBufMb)
            val passed = gen.ok && gen.text.contains(code)
            needleRows.add(
                NeedleRow(
                    contextTokens = needleCtx,
                    positionRatio = ratio,
                    needleCode = code,
                    passed = passed,
                    outputSnippet = gen.text.trim().take(80),
                    latencyMs = gen.prefillMs + gen.decodeMs
                )
            )
        }

        // 5. Prolonged stability with thermal guard
        val stabilitySamples = mutableListOf<StabilitySample>()
        var thermalAborted = false
        val stabStart = System.currentTimeMillis()
        for (round in 1..stabilityRounds) {
            val preTelemetry = NativeEngine.getTelemetry()
            if (isThermallyUnsafe(preTelemetry.thermal, settings)) {
                thermalAborted = true
                onStatus("5/8 Estabilidad detenida por límite térmico de seguridad.")
                break
            }
            onStatus("5/8 Estabilidad ronda $round/$stabilityRounds...")
            val res = NativeEngine.runBenchPrefillDecode(128, 48, dropCache = false, traceOps = false)
            val elapsedSec = (System.currentTimeMillis() - stabStart) / 1000.0
            trackMem(res.memoryAfter.pssMb, res.memoryAfter.dmaBufMb)
            stabilitySamples.add(
                StabilitySample(
                    round = round,
                    elapsedSec = elapsedSec,
                    decodeTps = res.decodeTps,
                    prefillTps = res.prefillTps,
                    pssMb = res.memoryAfter.pssMb,
                    dmaBufMb = res.memoryAfter.dmaBufMb,
                    skinC = res.thermal.skinC,
                    batteryC = res.thermal.batteryC,
                    nspMaxC = res.thermal.nspMaxC,
                    cpuMaxC = res.thermal.cpuMaxC,
                    error = if (res.ok) "" else "rc=${res.rc} ${res.error}"
                )
            )
            if (!res.ok || isThermallyUnsafe(res.thermal, settings)) {
                if (isThermallyUnsafe(res.thermal, settings)) thermalAborted = true
                break
            }
        }

        // 6. Backend operator breakdown
        onStatus("6/8 Trazando operadores reales por backend (NPU/GPU/CPU)...")
        val traceRes = NativeEngine.runBenchPrefillDecode(64, 16, dropCache = false, traceOps = true)
        trackMem(traceRes.memoryAfter.pssMb, traceRes.memoryAfter.dmaBufMb)

        // 7. UFS cold vs warm (page cache drop comparison)
        onStatus("7/8 Comparando lectura caliente vs fría desde UFS (fadvise + fallos de página)...")
        val warmRes = NativeEngine.runBenchPrefillDecode(64, 24, dropCache = false, traceOps = false)
        val coldRes = NativeEngine.runBenchPrefillDecode(64, 24, dropCache = true, traceOps = false)
        trackMem(coldRes.memoryAfter.pssMb, coldRes.memoryAfter.dmaBufMb)
        val ufsCmp = UfsStreamingComparison(
            warmPrefillTps = warmRes.prefillTps,
            warmDecodeTps = warmRes.decodeTps,
            warmMajflt = warmRes.deltaMajflt,
            warmPssMb = warmRes.memoryAfter.pssMb,
            coldPrefillTps = coldRes.prefillTps,
            coldDecodeTps = coldRes.decodeTps,
            coldMajflt = coldRes.deltaMajflt,
            coldPssMb = coldRes.memoryAfter.pssMb,
            note = "POSIX_FADV_DONTNEED aplicado sobre el GGUF antes de la corrida fría."
        )

        // 8. MTP status
        val mtpSupported = loadInfo.nLayerNextn > 0 && settings.loadMtp
        val mtpNote = if (loadInfo.nLayerNextn > 0) {
            "El checkpoint incluye ${loadInfo.nLayerNextn} capa(s) MTP; el flujo especulativo requiere activar loadMtp y soporte de borrador en el backend."
        } else {
            "Este GGUF no contiene tensores MTP integrados (n_layer_nextn=0)."
        }

        val endTelemetry = NativeEngine.getTelemetry()
        val report = BenchmarkReport(
            id = tsId,
            timestampIso = tsIso,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
            androidVersion = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
            soc = "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL} (${Build.HARDWARE})",
            kernel = System.getProperty("os.version") ?: "",
            modelName = model.displayName,
            modelSource = model.repoId,
            modelSha256 = model.verifiedSha256.ifBlank { model.expectedSha256 },
            quantization = model.quantization,
            totalParams = loadInfo.nParams,
            modelSizeBytes = loadInfo.modelSizeBytes,
            backendUsed = loadInfo.backend,
            settings = settings,
            warmupRuns = 1,
            repeatRuns = repeatRuns,
            hardwareProbe = hwProbe,
            loadTimeMs = loadInfo.loadMs,
            loadMemBefore = loadInfo.memBefore,
            loadMemAfter = loadInfo.memAfter,
            prefillRows = prefillRows,
            decodeTps = computeStats(decodeSamples),
            ttftMs = computeStats(ttftSamples),
            genTokens = genLen,
            needleRows = needleRows,
            stabilitySamples = stabilitySamples,
            stabilityAbortedByThermal = thermalAborted,
            backendOpTotals = traceRes.backendTotals,
            topOps = traceRes.opBreakdown.sortedByDescending { it.count }.take(18),
            ufsComparison = ufsCmp,
            mtpSupported = mtpSupported,
            mtpStatusNote = mtpNote,
            peakPssMb = peakPss,
            peakDmaBufMb = peakDma,
            endThermal = endTelemetry.thermal
        )

        BenchmarkStore.save(context, report)
        onStatus("Pruebas completadas y guardadas localmente.")
        return report
    }
}

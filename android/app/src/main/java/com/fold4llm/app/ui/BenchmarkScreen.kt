package com.fold4llm.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fold4llm.app.data.BenchmarkReport
import com.fold4llm.app.engine.AppUiState
import com.fold4llm.app.engine.EngineViewModel
import com.fold4llm.app.nativebridge.HardwareProbeResponse
import com.fold4llm.app.ui.theme.AccentAmber
import com.fold4llm.app.ui.theme.AccentCyan
import com.fold4llm.app.ui.theme.AccentEmerald
import com.fold4llm.app.ui.theme.AccentRose
import com.fold4llm.app.ui.theme.SurfaceDark
import com.fold4llm.app.ui.theme.SurfaceVariantDark
import com.fold4llm.app.ui.theme.TextSecondary

@Composable
fun BenchmarkScreen(
    state: AppUiState,
    viewModel: EngineViewModel
) {
    val report = state.activeReport
    val probe = state.hardwareProbe ?: report?.hardwareProbe

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize().padding(12.dp)
    ) {
        item {
            Surface(color = SurfaceDark, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("Suite de Pruebas Reproducibles (Android)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Todas las cifras se miden en tiempo real en este dispositivo y se guardan en JSON local. Ningún valor es copiado ni estimado.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.runHardwareProbeOnly() },
                            enabled = !state.isBenchmarking && !state.isGenerating && !state.isLoadingModel
                        ) {
                            Text("Sonda HW + UFS", fontSize = 12.sp)
                        }
                        Button(
                            onClick = { viewModel.runFullBenchmarkSuite() },
                            enabled = state.loadedModel != null && !state.isBenchmarking && !state.isGenerating && !state.isLoadingModel
                        ) {
                            Text("Ejecutar 8 Pruebas LLM", fontSize = 12.sp)
                        }
                    }
                    if (state.loadedModel == null) {
                        Text(
                            "Carga un modelo en la pestaña Modelos para habilitar las 8 pruebas de inferencia.",
                            color = AccentAmber,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }
        }

        // KPI header tiles (measured or "—")
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KpiCard(
                    title = "PREFILL (MED)",
                    value = report?.prefillRows?.lastOrNull()?.let { "${"%.1f".format(it.tps.median)} tok/s" } ?: "—",
                    sub = report?.prefillRows?.lastOrNull()?.let { "${it.promptTokens} tok · IQR ${"%.1f".format(it.tps.iqr)}" } ?: "Sin medir",
                    accent = AccentCyan,
                    modifier = Modifier.weight(1f)
                )
                KpiCard(
                    title = "DECODE (MED)",
                    value = report?.decodeTps?.let { "${"%.2f".format(it.median)} tok/s" } ?: "—",
                    sub = report?.ttftMs?.let { "TTFT ${"%.0f".format(it.median)} ms" } ?: "Sin medir",
                    accent = AccentEmerald,
                    modifier = Modifier.weight(1f)
                )
                KpiCard(
                    title = "RAM PICO",
                    value = report?.let { "${it.peakPssMb + it.peakDmaBufMb} MB" } ?: "—",
                    sub = report?.let { "PSS ${it.peakPssMb}+DMA ${it.peakDmaBufMb}" } ?: "Sin medir",
                    accent = AccentAmber,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Hardware & UFS probe card
        if (probe != null) {
            item { HardwareProbeCard(probe) }
        }

        // Full 8-suite report breakdown
        if (report != null) {
            item { FullReportCards(report) }
        }

        if (state.benchmarkHistory.size > 1) {
            item {
                Text(
                    "Historial guardado localmente (${state.benchmarkHistory.size})",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            items(state.benchmarkHistory, key = { it.id }) { item ->
                Surface(
                    color = if (item.id == report?.id) SurfaceVariantDark else SurfaceDark,
                    shape = RoundedCornerShape(10.dp),
                    onClick = { viewModel.selectReport(item) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("${item.modelName} · ${item.backendUsed}", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        Text(
                            "${item.timestampIso} · Prefill ${"%.1f".format(item.prefillRows.lastOrNull()?.tps?.median ?: 0.0)} tok/s · Decode ${"%.2f".format(item.decodeTps?.median ?: 0.0)} tok/s",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiCard(title: String, value: String, sub: String, accent: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Surface(color = SurfaceDark, shape = RoundedCornerShape(10.dp), modifier = modifier) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(title, fontSize = 10.sp, color = TextSecondary, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.height(4.dp))
            Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = accent, fontFamily = FontFamily.Monospace)
            Text(sub, fontSize = 10.sp, color = TextSecondary, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun HardwareProbeCard(p: HardwareProbeResponse) {
    Surface(color = SurfaceDark, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("0. Sonda Real Hardware & UFS (proceso APK)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = AccentCyan)
            Text(
                "Hexagon NPU: lib=${p.hexagon.libLoaded} · rpcmem=${p.hexagon.rpcmemOk} · unsignedPD=${p.hexagon.unsignedPdOk} · arch=0x${p.hexagon.archVer.toString(16)} · HVX128=${p.hexagon.hvx128bCount} · VTCM=${p.hexagon.vtcmBytes / (1024 * 1024)}MB",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = if (p.hexagon.unsignedPdOk) AccentEmerald else AccentRose
            )
            Text(
                "OpenCL GPU: ${if (p.opencl.available) "${p.opencl.deviceName} (${p.opencl.computeUnits} CUs, ${"%.2f".format(p.opencl.globalMemGib)} GiB)" else "No disponible"}",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                "Dispositivos GGML: ${p.ggmlDevices.joinToString(", ") { "${it.name}[${it.type}]" }}",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = AccentCyan
            )
            if (p.ufs.ok) {
                Text(
                    "UFS (${if (p.ufs.usedODirect) "O_DIRECT" else "fadvise"}): SeqWrite ${"%.0f".format(p.ufs.seqWriteMbs)} MB/s · SeqRead ${"%.0f".format(p.ufs.seqReadMbs)} MB/s",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = AccentEmerald
                )
                p.ufs.randomReads.forEach { r ->
                    Text(
                        "  RandRead ${r.blockKb}KB: ${"%.1f".format(r.mbS)} MB/s · ${"%.0f".format(r.iops)} IOPS · p50=${"%.0f".format(r.p50Us)}µs p95=${"%.0f".format(r.p95Us)}µs",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextSecondary
                    )
                }
            } else if (p.ufs.error.isNotBlank()) {
                Text("UFS error: ${p.ufs.error}", fontSize = 11.sp, color = AccentRose)
            }
        }
    }
}

@Composable
private fun FullReportCards(r: BenchmarkReport) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 1. Load
        SectionCard("1. Carga del modelo") {
            MonoLine("Modelo: ${r.modelName} (${r.quantization})")
            MonoLine("Origen: ${r.modelSource} · SHA: ${r.modelSha256.take(16).ifBlank { "sin hash" }}")
            MonoLine("Parámetros: ${"%.2f".format(r.totalParams / 1e9)}B · Pesos: ${formatBytes(r.modelSizeBytes)} · Backend: ${r.backendUsed}")
            MonoLine("Tiempo carga: ${"%.0f".format(r.loadTimeMs ?: 0.0)} ms")
            r.loadMemBefore?.let { b ->
                r.loadMemAfter?.let { a ->
                    MonoLine("RAM antes: PSS ${b.pssMb}MB + DMA ${b.dmaBufMb}MB (Libre ${b.memAvailMb}MB)")
                    MonoLine("RAM después: PSS ${a.pssMb}MB + DMA ${a.dmaBufMb}MB (Libre ${a.memAvailMb}MB) · ΔMajFlt=${a.majflt - b.majflt}")
                }
            }
        }

        // 2 & 3. Prefill & Generation
        SectionCard("2 & 3. Prefill vs Generación (warmup=${r.warmupRuns}, reps=${r.repeatRuns})") {
            r.prefillRows.forEach { p ->
                MonoLine("Prefill ${p.promptTokens} tok: med ${"%.1f".format(p.tps.median)} tok/s (IQR ${"%.1f".format(p.tps.iqr)}) · ${"%.0f".format(p.latencyMs.median)} ms")
            }
            r.decodeTps?.let { d ->
                MonoLine("Generación (${r.genTokens} tok): med ${"%.2f".format(d.median)} tok/s (IQR ${"%.2f".format(d.iqr)}, min ${"%.2f".format(d.min)}, max ${"%.2f".format(d.max)})")
            }
            r.ttftMs?.let { t ->
                MonoLine("TTFT: med ${"%.0f".format(t.median)} ms (IQR ${"%.0f".format(t.iqr)} ms)")
            }
        }

        // 4. Needle
        SectionCard("4. Recuperación de aguja (verificación exacta)") {
            r.needleRows.forEach { n ->
                Text(
                    text = "${if (n.passed) "PASS" else "FAIL"} · pos=${(n.positionRatio * 100).toInt()}% (ctx~${n.contextTokens}) · clave=${n.needleCode} · ${"%.0f".format(n.latencyMs)}ms · salida='${n.outputSnippet}'",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (n.passed) AccentEmerald else AccentRose
                )
            }
        }

        // 5. Stability
        SectionCard("5. Estabilidad y térmica (${if (r.stabilityAbortedByThermal) "CORTADA POR TÉRMICA" else "Completada"})") {
            r.stabilitySamples.forEach { s ->
                MonoLine(
                    "R${s.round} (${"%.0f".format(s.elapsedSec)}s): dec ${"%.2f".format(s.decodeTps)} tok/s · PSS+DMA ${s.pssMb + s.dmaBufMb}MB · Skin ${"%.1f".format(s.skinC)}° NSP ${"%.0f".format(s.nspMaxC)}° CPU ${"%.0f".format(s.cpuMaxC)}° ${s.error}"
                )
            }
        }

        // 6. Backend operator breakdown
        SectionCard("6. Operadores reales ejecutados por backend") {
            if (r.backendOpTotals.isEmpty()) {
                MonoLine("Sin traza de operadores registrada.")
            } else {
                val total = r.backendOpTotals.values.sum().coerceAtLeast(1L)
                r.backendOpTotals.forEach { (bk, cnt) ->
                    val pct = (cnt * 100.0) / total
                    MonoLine("$bk: $cnt ops (${"%.1f".format(pct)}%)")
                }
                Spacer(Modifier.height(4.dp))
                r.topOps.take(10).forEach { op ->
                    MonoLine("  [${op.backend}] ${op.op}: ${op.count}")
                }
            }
        }

        // 7. UFS Cold vs Warm
        r.ufsComparison?.let { u ->
            SectionCard("7. Tablas grandes / Streaming UFS (caliente vs frío)") {
                MonoLine("Page-cache caliente: Prefill ${"%.1f".format(u.warmPrefillTps)} · Decode ${"%.2f".format(u.warmDecodeTps)} tok/s · MajFlt=${u.warmMajflt} · PSS ${u.warmPssMb}MB")
                MonoLine("UFS frío (fadvise):  Prefill ${"%.1f".format(u.coldPrefillTps)} · Decode ${"%.2f".format(u.coldDecodeTps)} tok/s · MajFlt=${u.coldMajflt} · PSS ${u.coldPssMb}MB")
                MonoLine(u.note)
            }
        }

        // 8. MTP
        SectionCard("8. Multi-Token Prediction (MTP)") {
            MonoLine("Estado: ${if (r.mtpSupported) "Activo" else "No disponible"}")
            MonoLine(r.mtpStatusNote)
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Surface(color = SurfaceDark, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = AccentCyan)
            content()
        }
    }
}

@Composable
private fun MonoLine(text: String) {
    Text(text = text, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
}

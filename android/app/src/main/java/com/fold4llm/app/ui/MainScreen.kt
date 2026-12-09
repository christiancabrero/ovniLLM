package com.fold4llm.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fold4llm.app.engine.AppUiState
import com.fold4llm.app.engine.EngineViewModel
import com.fold4llm.app.ui.theme.AccentAmber
import com.fold4llm.app.ui.theme.AccentCyan
import com.fold4llm.app.ui.theme.AccentEmerald
import com.fold4llm.app.ui.theme.AccentRose
import com.fold4llm.app.ui.theme.BgDark
import com.fold4llm.app.ui.theme.SurfaceDark
import com.fold4llm.app.ui.theme.SurfaceVariantDark
import com.fold4llm.app.ui.theme.TextSecondary

@Composable
fun MainScreen(
    viewModel: EngineViewModel,
    onPickSafGguf: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    val navItems = listOf(
        Triple("Chat", Icons.AutoMirrored.Filled.Chat, 0),
        Triple("Modelos", Icons.Default.Memory, 1),
        Triple("Pruebas", Icons.Default.Speed, 2),
        Triple("Ajustes", Icons.Default.Settings, 3)
    )

    // BoxWithConstraints reacts on the exact frame of Fold <-> Unfold, split-screen, or density transitions
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(BgDark)) {
        val isExpandedWidth = maxWidth >= 600.dp

        Scaffold(
            containerColor = BgDark,
            contentWindowInsets = WindowInsets.systemBars,
            bottomBar = {
                if (!isExpandedWidth) {
                    NavigationBar(containerColor = SurfaceDark) {
                        navItems.forEach { (label, icon, idx) ->
                            NavigationBarItem(
                                selected = tab == idx,
                                onClick = { tab = idx },
                                icon = { Icon(icon, contentDescription = label) },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }
                }
            }
        ) { padding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding()
            ) {
                if (isExpandedWidth) {
                    NavigationRail(
                        containerColor = SurfaceDark,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        navItems.forEach { (label, icon, idx) ->
                            NavigationRailItem(
                                selected = tab == idx,
                                onClick = { tab = idx },
                                icon = { Icon(icon, contentDescription = label) },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }
                }

                Column(modifier = Modifier.fillMaxSize()) {
                    LiveTelemetryHud(
                        state = state,
                        isExpandedWidth = isExpandedWidth,
                        onUnload = { viewModel.unloadModel() },
                        onCancel = { viewModel.cancelActiveOperation() },
                        onDismissError = { viewModel.clearError() }
                    )

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (tab) {
                            0 -> ChatScreen(state = state, viewModel = viewModel, onGoModels = { tab = 1 })
                            1 -> ModelsScreen(
                                state = state,
                                viewModel = viewModel,
                                onPickSafGguf = onPickSafGguf,
                                onGoChat = { tab = 0 }
                            )
                            2 -> BenchmarkScreen(state = state, viewModel = viewModel)
                            3 -> SettingsScreen(state = state, viewModel = viewModel)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveTelemetryHud(
    state: AppUiState,
    isExpandedWidth: Boolean,
    onUnload: () -> Unit,
    onCancel: () -> Unit,
    onDismissError: () -> Unit
) {
    val mem = state.telemetry.memory
    val thm = state.telemetry.thermal
    val appMemMb = mem.pssMb + mem.dmaBufMb
    val isExtMode = state.settings.useExternalServer
    val backendColor = when {
        isExtMode && state.externalServer.reachable -> AccentEmerald
        isExtMode -> AccentAmber
        state.telemetry.activeBackend.contains("Hexagon", ignoreCase = true) -> AccentEmerald
        state.telemetry.activeBackend.contains("OpenCL", ignoreCase = true) -> AccentCyan
        state.telemetry.activeBackend.contains("CPU", ignoreCase = true) -> AccentAmber
        else -> TextSecondary
    }

    Surface(
        color = SurfaceDark,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val headerTitle = when {
                        isExtMode && state.externalServer.reachable ->
                            "Termux/Shell: ${state.externalServer.modelName.ifBlank { "llama-server" }}"
                        isExtMode ->
                            "Modo Termux/Shell (${state.settings.externalServerUrl})"
                        else ->
                            state.loadedModel?.displayName ?: "Sin modelo cargado (100% local)"
                    }
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isExtMode) {
                            "Backend: Servidor local loopback · ${if (state.externalServer.reachable) "CONECTADO" else "SIN CONEXIÓN"}"
                        } else {
                            buildString {
                                append("Backend: ${state.loadInfo?.backend ?: "Inactivo"}")
                                append(" · Ctx: ${state.telemetry.nPast}/${state.telemetry.nCtx}")
                            }
                        },
                        color = backendColor,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                if (state.isLoadingModel || state.isGenerating || state.isBenchmarking) {
                    TextButton(onClick = onCancel) {
                        Text("Detener", color = AccentRose, fontWeight = FontWeight.Bold)
                    }
                } else if (state.loadedModel != null) {
                    TextButton(onClick = onUnload) {
                        Text("Descargar RAM", color = AccentAmber, fontSize = 12.sp)
                    }
                }
            }

            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .background(SurfaceVariantDark, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val ramText = if (isExpandedWidth) {
                    "RAM App: ${appMemMb}MB (PSS ${mem.pssMb}+DMA ${mem.dmaBufMb}) · Libre ${mem.memAvailMb}MB"
                } else {
                    "RAM ${appMemMb}MB (P:${mem.pssMb} D:${mem.dmaBufMb}) · Lib:${mem.memAvailMb}MB"
                }
                Text(
                    text = ramText,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = when {
                        mem.pssMb >= 7600 || mem.dmaBufMb >= 1300 -> AccentRose
                        mem.pssMb >= 6500 || mem.dmaBufMb >= 1000 -> AccentAmber
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                )
                val tStr = buildString {
                    if (thm.nspMaxC > 0) append("NSP ${"%.0f".format(thm.nspMaxC)}° ")
                    if (thm.cpuMaxC > 0) append("CPU ${"%.0f".format(thm.cpuMaxC)}° ")
                    if (thm.skinC > 0) append("Skin ${"%.1f".format(thm.skinC)}°")
                    else if (thm.batteryC > 0) append("Bat ${"%.1f".format(thm.batteryC)}°")
                }.ifBlank { "Térmica —" }
                Text(
                    text = tStr,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (thm.skinC >= 43f || thm.batteryC >= 41f) AccentRose else AccentEmerald
                )
            }

            if (state.isLoadingModel) {
                LinearProgressIndicator(
                    progress = { state.loadProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    color = AccentCyan
                )
            } else if (state.isGenerating || state.isBenchmarking) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    color = AccentEmerald
                )
            }

            if (state.statusBanner.isNotBlank()) {
                Text(
                    text = state.statusBanner,
                    fontSize = 11.sp,
                    color = TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            state.errorBanner?.let { err ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .background(AccentRose.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = err,
                        color = AccentRose,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismissError) {
                        Text("OK", color = AccentRose, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

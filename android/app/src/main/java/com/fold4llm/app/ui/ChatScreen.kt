package com.fold4llm.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Watch
import androidx.core.content.ContextCompat
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fold4llm.app.engine.AppUiState
import com.fold4llm.app.engine.EngineViewModel
import com.fold4llm.app.ui.theme.AccentAmber
import com.fold4llm.app.ui.theme.AccentCyan
import com.fold4llm.app.ui.theme.AccentEmerald
import com.fold4llm.app.ui.theme.AccentRose
import com.fold4llm.app.ui.theme.SurfaceDark
import com.fold4llm.app.ui.theme.SurfaceVariantDark
import com.fold4llm.app.ui.theme.TextSecondary

private data class ParsedThinking(
    val thinking: String,
    val isStreamingThink: Boolean,
    val answer: String
)

private fun parseThinkingSections(raw: String): ParsedThinking {
    if (raw.isEmpty()) return ParsedThinking("", false, "")
    val openIdx = raw.indexOf("<think>")
    val closeIdx = raw.indexOf("</think>")

    // Case 1: complete <think>...</think>
    if (openIdx >= 0 && closeIdx > openIdx) {
        val thinkParts = mutableListOf<String>()
        val regex = Regex("(?s)<think>(.*?)</think>")
        regex.findAll(raw).forEach { m ->
            val t = m.groupValues[1].trim()
            if (t.isNotEmpty()) thinkParts.add(t)
        }
        val stripped = raw.replace(regex, "").trim()
        // Handle an additional unclosed <think> if streaming
        val trailingOpen = stripped.indexOf("<think>")
        return if (trailingOpen >= 0) {
            val extraThink = stripped.substring(trailingOpen + 7).trim()
            if (extraThink.isNotEmpty()) thinkParts.add(extraThink)
            ParsedThinking(
                thinking = thinkParts.joinToString("\n\n"),
                isStreamingThink = true,
                answer = stripped.substring(0, trailingOpen).trim()
            )
        } else {
            ParsedThinking(
                thinking = thinkParts.joinToString("\n\n"),
                isStreamingThink = false,
                answer = stripped
            )
        }
    }

    // Case 2: streaming <think> without </think> yet
    if (openIdx >= 0) {
        val before = raw.substring(0, openIdx).trim()
        val inside = raw.substring(openIdx + 7).trim()
        return ParsedThinking(thinking = inside, isStreamingThink = true, answer = before)
    }

    // Case 3: chat template already injected <think>, so output starts directly with thought + </think>
    if (closeIdx >= 0) {
        val inside = raw.substring(0, closeIdx).trim()
        val after = raw.substring(closeIdx + 8).trim()
        return ParsedThinking(thinking = inside, isStreamingThink = false, answer = after)
    }

    return ParsedThinking("", false, raw)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    state: AppUiState,
    viewModel: EngineViewModel,
    onGoModels: () -> Unit
) {
    val context = LocalContext.current
    var input by rememberSaveable { mutableStateOf("") }
    var activeThinkMsgId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showOriginalInModal by rememberSaveable { mutableStateOf(false) }
    var pendingWatchVoice by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val uiScope = rememberCoroutineScope()
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)

    val isAtBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
            last.index >= info.totalItemsCount - 1 &&
                (last.offset + last.size) <= (info.viewportEndOffset + 140)
        }
    }

    val audioPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (pendingWatchVoice) {
                pendingWatchVoice = false
                viewModel.toggleWatchVoiceCall()
            } else {
                viewModel.startVoiceDictation(fromWatch = false) { dictated ->
                    input = if (input.isBlank()) dictated else "$input $dictated"
                }
            }
        } else {
            pendingWatchVoice = false
            Toast.makeText(context, "Se necesita permiso de micrófono para dictar por voz", Toast.LENGTH_SHORT).show()
        }
    }

    fun launchDictation(fromWatch: Boolean) {
        if (!fromWatch && state.voice.isListening) {
            viewModel.stopVoiceDictation()
            return
        }
        if (fromWatch && state.watchCall.active) {
            viewModel.toggleWatchVoiceCall()
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            if (fromWatch) {
                viewModel.toggleWatchVoiceCall()
            } else {
                viewModel.startVoiceDictation(fromWatch = false) { dictated ->
                    input = if (input.isBlank()) dictated else "$input $dictated"
                }
            }
        } else {
            pendingWatchVoice = fromWatch
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Anchor to the VERY BOTTOM of the growing response when user is near bottom;
    // stop hijacking scroll as soon as user scrolls up, showing the "Ir abajo" button instead.
    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text?.length, imeBottom) {
        if (state.messages.isNotEmpty() && isAtBottom) {
            listState.scrollToItem(state.messages.lastIndex, scrollOffset = Int.MAX_VALUE / 2)
        }
    }

    val isReadyToChat = state.loadedModel != null || state.settings.useExternalServer
    val assistantTitle = if (state.settings.useExternalServer) {
        state.externalServer.modelName.ifBlank { "Servidor Local (Termux/Shell)" }
    } else {
        state.loadedModel?.displayName ?: "Modelo"
    }

    // Collapsible modal bottom sheet for <think> reasoning
    val modalMsg = activeThinkMsgId?.let { id -> state.messages.find { it.id == id } }
    if (modalMsg != null) {
        val parsed = parseThinkingSections(modalMsg.text)
        val hasTranslation = modalMsg.translatedThinking.isNotBlank()
        val displayedText = if (hasTranslation && !showOriginalInModal) {
            modalMsg.translatedThinking
        } else {
            parsed.thinking
        }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        ModalBottomSheet(
            onDismissRequest = { activeThinkMsgId = null },
            sheetState = sheetState,
            containerColor = SurfaceDark
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.72f)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Pensamiento del modelo (<think>)",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = AccentCyan
                        )
                        Text(
                            text = when {
                                modalMsg.isTranslatingThinking -> "Traduciendo al español localmente..."
                                hasTranslation && !showOriginalInModal -> "Mostrando traducción al español (100% local)"
                                parsed.isStreamingThink -> "Razonamiento en curso..."
                                else -> "Razonamiento interno original"
                            },
                            fontSize = 11.sp,
                            color = if (hasTranslation && !showOriginalInModal) AccentEmerald else TextSecondary
                        )
                    }
                    TextButton(onClick = { activeThinkMsgId = null }) {
                        Text("Cerrar")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = {
                            showOriginalInModal = false
                            viewModel.translateThinkingToSpanish(modalMsg.id, parsed.thinking)
                        },
                        enabled = !state.isGenerating && !modalMsg.isTranslatingThinking && parsed.thinking.isNotBlank()
                    ) {
                        Text(
                            if (modalMsg.isTranslatingThinking) "Traduciendo..."
                            else if (hasTranslation) "Re-traducir ES"
                            else "Traducir al español",
                            fontSize = 11.sp
                        )
                    }
                    if (hasTranslation) {
                        OutlinedButton(onClick = { showOriginalInModal = !showOriginalInModal }) {
                            Text(if (showOriginalInModal) "Ver traducción ES" else "Ver original", fontSize = 11.sp)
                        }
                    }
                    OutlinedButton(onClick = {
                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cb?.setPrimaryClip(ClipData.newPlainText("Pensamiento", displayedText))
                        Toast.makeText(context, "Pensamiento copiado", Toast.LENGTH_SHORT).show()
                    }) {
                        Text("Copiar", fontSize = 11.sp)
                    }
                }

                Surface(
                    color = SurfaceVariantDark,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    ) {
                        if (displayedText.isBlank()) {
                            Text(
                                text = "Esperando tokens de razonamiento...",
                                fontSize = 13.sp,
                                color = TextSecondary
                            )
                        } else {
                            RichMessageContent(rawText = displayedText)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        if (isReadyToChat) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FilterChip(
                    selected = state.settings.enableThinking,
                    onClick = {
                        viewModel.updateSettings(state.settings.copy(enableThinking = !state.settings.enableThinking))
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Psychology,
                            contentDescription = "Modo pensamiento",
                            tint = if (state.settings.enableThinking) AccentEmerald else TextSecondary
                        )
                    },
                    label = {
                        Text(
                            if (state.settings.enableThinking) "Pensamiento (<think>)"
                            else "Pensamiento: OFF",
                            fontSize = 11.sp
                        )
                    }
                )

                FilterChip(
                    selected = state.settings.voiceAutoSpeak,
                    onClick = {
                        val next = !state.settings.voiceAutoSpeak
                        viewModel.updateSettings(state.settings.copy(voiceAutoSpeak = next))
                        if (!next) viewModel.stopSpeaking()
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Default.RecordVoiceOver,
                            contentDescription = "Modo Voz",
                            tint = if (state.settings.voiceAutoSpeak) AccentEmerald else TextSecondary
                        )
                    },
                    label = {
                        Text(
                            if (state.settings.voiceAutoSpeak) "Modo Voz: ON"
                            else "Modo Voz: OFF",
                            fontSize = 11.sp
                        )
                    }
                )

                if (state.settings.voiceAutoSpeak || state.voice.isSpeaking) {
                    FilterChip(
                        selected = false,
                        onClick = { viewModel.cycleSpeechRate() },
                        label = { Text("${String.format("%.2f", state.settings.voiceSpeechRate)}×", fontSize = 11.sp) }
                    )
                }

                if (state.voice.isSpeaking) {
                    FilterChip(
                        selected = true,
                        onClick = { viewModel.stopSpeaking() },
                        leadingIcon = {
                            Icon(
                                Icons.Default.StopCircle,
                                contentDescription = "Parar lectura",
                                tint = AccentRose
                            )
                        },
                        label = { Text("Parar voz", fontSize = 11.sp, color = AccentRose) }
                    )
                }

                if (state.watchBridge.enabled || state.watchCall.active) {
                    val watchShort = state.watchBridge.selectedName.ifBlank { "Reloj BT" }.take(16)
                    val callOn = state.watchCall.active
                    FilterChip(
                        selected = callOn,
                        onClick = { launchDictation(fromWatch = true) },
                        leadingIcon = {
                            Icon(
                                if (callOn) Icons.Default.CallEnd else Icons.Default.Call,
                                contentDescription = if (callOn) "Colgar llamada reloj" else "Llamada IA con reloj",
                                tint = if (callOn) AccentRose else AccentEmerald
                            )
                        },
                        label = {
                            Text(
                                if (callOn) "Colgar $watchShort" else "Llamada $watchShort",
                                fontSize = 11.sp,
                                color = if (callOn) AccentRose else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    )
                }
            }

            if (state.watchCall.active) {
                Surface(
                    color = AccentEmerald.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Llamada IA · ${state.watchCall.btDeviceName}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AccentEmerald
                                )
                                Text(
                                    text = "${state.watchCall.phase} · Funciona con pantalla apagada (di 'colgar' para salir)",
                                    fontSize = 10.sp,
                                    color = TextSecondary
                                )
                            }
                            TextButton(onClick = { viewModel.toggleWatchVoiceCall() }) {
                                Text("Colgar", color = AccentRose, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (state.watchCall.liveLevel > 0.01f) {
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { state.watchCall.liveLevel.coerceIn(0.05f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(4.dp),
                                color = AccentEmerald
                            )
                        }
                    }
                }
            }
        } else {
            Surface(
                color = SurfaceDark,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "Inferencia local privada en Android",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Ningún prompt ni peso sale del teléfono. Carga un modelo en Modelos o activa el Modo Servidor Externo (Termux / Shell ADB) en Ajustes para modelos de 9–35B.",
                        color = TextSecondary,
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onGoModels) {
                        Text("Ir al Selector de Modelos")
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
            items(state.messages, key = { it.id }) { msg ->
                val bg = if (msg.isUser) AccentCyan.copy(alpha = 0.16f) else SurfaceDark
                val align = if (msg.isUser) Alignment.End else Alignment.Start
                val parsed = if (msg.isUser) ParsedThinking("", false, msg.text) else parseThinkingSections(msg.text)

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = align
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .background(bg, RoundedCornerShape(12.dp))
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (msg.isUser) "Tú" else assistantTitle,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (msg.isUser) AccentCyan else TextSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (msg.isUser && msg.text.isNotBlank()) {
                                    IconButton(
                                        onClick = {
                                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            val cleanQ = msg.text.removePrefix("[⌚ Reloj] ").trim()
                                            cb?.setPrimaryClip(ClipData.newPlainText("Pregunta", cleanQ))
                                            Toast.makeText(context, "Pregunta copiada", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = "Copiar pregunta",
                                            tint = AccentCyan,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { viewModel.retryUserMessage(msg.id) },
                                        enabled = !state.isGenerating && !state.isLoadingModel && isReadyToChat,
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "Reintentar pregunta",
                                            tint = if (!state.isGenerating && isReadyToChat) AccentEmerald else TextSecondary,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                                if (!msg.isUser && parsed.answer.isNotBlank()) {
                                    IconButton(
                                        onClick = {
                                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            cb?.setPrimaryClip(ClipData.newPlainText("Respuesta", parsed.answer))
                                            Toast.makeText(context, "Respuesta copiada", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = "Copiar respuesta",
                                            tint = TextSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    val isThisSpeaking = state.voice.isSpeaking && state.voice.speakingMessageId == msg.id
                                    IconButton(
                                        onClick = {
                                            if (isThisSpeaking) {
                                                viewModel.stopSpeaking()
                                            } else {
                                                viewModel.speakMessage(msg.id, parsed.answer, routeToWatch = false)
                                            }
                                        },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isThisSpeaking) Icons.Default.StopCircle else Icons.AutoMirrored.Filled.VolumeUp,
                                            contentDescription = if (isThisSpeaking) "Detener lectura" else "Leer en voz alta",
                                            tint = if (isThisSpeaking) AccentRose else AccentCyan,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (!msg.isUser && (parsed.thinking.isNotBlank() || parsed.isStreamingThink)) {
                            Spacer(Modifier.height(6.dp))
                            val words = parsed.thinking.split(Regex("\\s+")).count { it.isNotBlank() }
                            val pillLabel = when {
                                msg.isTranslatingThinking -> "Pensamiento (<think>) · Traduciendo al español..."
                                parsed.isStreamingThink -> "Pensamiento (<think>) · Razonando ($words palabras) ▾"
                                msg.translatedThinking.isNotBlank() -> "Pensamiento (<think>) · Traducido al español ($words palabras) ▾"
                                else -> "Pensamiento (<think>) · Ver razonamiento ($words palabras) ▾"
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AccentCyan.copy(alpha = 0.12f))
                                    .clickable {
                                        showOriginalInModal = false
                                        activeThinkMsgId = msg.id
                                    }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Default.Psychology,
                                    contentDescription = "Ver pensamiento",
                                    tint = if (msg.translatedThinking.isNotBlank()) AccentEmerald else AccentCyan
                                )
                                Text(
                                    text = pillLabel,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (msg.translatedThinking.isNotBlank()) AccentEmerald else AccentCyan
                                )
                            }
                        }

                        Spacer(Modifier.height(6.dp))
                        if (msg.isUser) {
                            Text(
                                text = parsed.answer.ifBlank { "..." },
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        } else if (parsed.answer.isNotBlank()) {
                            RichMessageContent(rawText = parsed.answer)
                        } else if (parsed.isStreamingThink) {
                            Text(
                                text = "Razonando internamente (pulsa en Pensamiento para desplegar)...",
                                fontSize = 13.sp,
                                color = TextSecondary
                            )
                        } else {
                            Text(
                                text = "...",
                                fontSize = 14.sp,
                                color = TextSecondary
                            )
                        }
                        if (msg.meta.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = msg.meta,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }
            }
            if (!isAtBottom && state.messages.isNotEmpty()) {
                FilledTonalButton(
                    onClick = {
                        uiScope.launch {
                            listState.scrollToItem(state.messages.lastIndex, scrollOffset = Int.MAX_VALUE / 2)
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                ) {
                    Text("↓ Ir abajo", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        if (state.voice.isListening || state.voice.isTranscribing || state.voice.isDownloadingWhisper || state.voice.partialTranscript.isNotBlank()) {
            Surface(
                color = if (state.voice.isListening) AccentRose.copy(alpha = 0.14f) else AccentCyan.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val audioSrc = state.voice.routedBluetoothDevice?.let { "BT SCO: $it" } ?: "Micrófono AudioRecord (16 kHz)"
                            val headerTxt = when {
                                state.voice.isDownloadingWhisper -> "Descargando Whisper local (${state.voice.whisperDownloadPct}%)..."
                                state.voice.isTranscribing -> "Transcribiendo con Whisper.cpp (100% local)..."
                                else -> "Grabando (${String.format("%.1f", state.voice.recordingSeconds)} s · $audioSrc)"
                            }
                            Text(
                                text = headerTxt,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (state.voice.isListening) AccentRose else AccentCyan
                            )
                            if (state.voice.partialTranscript.isNotBlank()) {
                                Text(
                                    text = state.voice.partialTranscript,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        if (state.voice.isListening) {
                            TextButton(onClick = { viewModel.stopVoiceDictation() }) {
                                Text("Transcribir", color = AccentRose, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (state.voice.isListening) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { state.voice.audioLevel.coerceIn(0.05f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(5.dp),
                            color = AccentRose
                        )
                    } else if (state.voice.isDownloadingWhisper) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { (state.voice.whisperDownloadPct / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(5.dp),
                            color = AccentCyan
                        )
                    } else if (state.voice.isTranscribing) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(5.dp),
                            color = AccentCyan
                        )
                    }
                }
            }
        }

        // Compact Agentic Tools bar: Browser Agent (open/search/tabs) + Vision/Gallery Inspector
        var showBrowserDialog by remember { mutableStateOf(false) }
        var browserQuery by remember { mutableStateOf("") }
        var attachedImg by remember { mutableStateOf<com.fold4llm.app.tools.InspectedImage?>(null) }
        val trackedTabs by com.fold4llm.app.tools.BrowserAgentHelper.tabs.collectAsState()
        val imgPicker = rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                attachedImg = com.fold4llm.app.tools.ImageInspectorHelper.inspectUri(context, uri)
            }
        }

        if (showBrowserDialog) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showBrowserDialog = false },
                containerColor = SurfaceDark,
                title = { Text("Agente de Navegador", fontWeight = FontWeight.Bold, color = AccentCyan) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = browserQuery,
                            onValueChange = { browserQuery = it },
                            label = { Text("URL o búsqueda web...", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    val q = browserQuery.trim()
                                    if (q.isNotBlank()) {
                                        val isUrl = q.startsWith("http") || (q.contains(".") && !q.contains(" "))
                                        if (isUrl) {
                                            com.fold4llm.app.tools.BrowserAgentHelper.openUrl(context, q, state.settings.preferredBrowserPkg)
                                        } else {
                                            com.fold4llm.app.tools.BrowserAgentHelper.searchWeb(context, q, state.settings.preferredBrowserPkg)
                                        }
                                        browserQuery = ""
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Abrir / Buscar", fontSize = 12.sp) }
                            OutlinedButton(onClick = {
                                input = if (input.isBlank()) "Resume estas pestañas abiertas:\n${com.fold4llm.app.tools.BrowserAgentHelper.formatTabsSummary()}"
                                else "$input\n${com.fold4llm.app.tools.BrowserAgentHelper.formatTabsSummary()}"
                                showBrowserDialog = false
                            }) { Text("Pasar al LLM", fontSize = 11.sp) }
                        }
                        Text("Pestañas abiertas (${trackedTabs.size}):", fontSize = 11.sp, color = TextSecondary)
                        trackedTabs.take(5).forEach { t ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("${t.openedAt} · ${t.title}", fontSize = 11.sp, color = AccentEmerald, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    com.fold4llm.app.tools.BrowserAgentHelper.openUrl(context, t.url, state.settings.preferredBrowserPkg)
                                }) { Text("Abrir", fontSize = 10.sp) }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showBrowserDialog = false }) { Text("Cerrar") } }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { showBrowserDialog = true },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.height(30.dp)
            ) { Text("Web (${trackedTabs.size})", fontSize = 11.sp, color = AccentCyan) }
            OutlinedButton(
                onClick = {
                    val latest = com.fold4llm.app.tools.ImageInspectorHelper.loadLatestGalleryPhoto(context)
                    if (latest != null) attachedImg = latest
                },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.height(30.dp)
            ) { Text("Última foto", fontSize = 11.sp, color = AccentEmerald) }
            OutlinedButton(
                onClick = { imgPicker.launch(arrayOf("image/*")) },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.height(30.dp)
            ) { Text("Imagen / Infografía", fontSize = 11.sp, color = AccentEmerald) }
        }

        attachedImg?.let { img ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp)
                    .background(SurfaceDark, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Imagen: ${img.displayName} (${img.width}x${img.height} · ${img.aspectLabel})",
                    fontSize = 11.sp,
                    color = AccentEmerald,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { attachedImg = null }) { Text("X", fontSize = 11.sp, color = AccentRose) }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SurfaceVariantDark, RoundedCornerShape(12.dp))
                .padding(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { viewModel.clearChat() },
                enabled = !state.isGenerating && state.messages.isNotEmpty()
            ) {
                Icon(Icons.Default.DeleteSweep, contentDescription = "Limpiar chat")
            }

            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("Escribe o dicta un prompt 100% local...", fontSize = 13.sp) },
                maxLines = 4,
                modifier = Modifier.weight(1f)
            )

            IconButton(
                onClick = { launchDictation(fromWatch = false) },
                enabled = !state.isGenerating && !state.isLoadingModel
            ) {
                Icon(
                    imageVector = if (state.voice.isListening) Icons.Default.MicOff else Icons.Default.Mic,
                    contentDescription = if (state.voice.isListening) "Detener dictado" else "Dictar pregunta por voz",
                    tint = if (state.voice.isListening) AccentRose else AccentEmerald
                )
            }

            if (state.isGenerating) {
                IconButton(onClick = { viewModel.cancelActiveOperation() }) {
                    Icon(Icons.Default.Stop, contentDescription = "Detener", tint = AccentRose)
                }
            } else {
                IconButton(
                    onClick = {
                        val imgCtx = attachedImg?.promptContext
                        val txt = if (imgCtx != null) "$imgCtx\n${input.ifBlank { "Analiza esta imagen / infografía." }}" else input
                        input = ""
                        attachedImg = null
                        viewModel.sendChatMessage(txt)
                    },
                    enabled = isReadyToChat && (input.isNotBlank() || attachedImg != null) && !state.isLoadingModel
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Enviar", tint = AccentCyan)
                }
            }
        }
    }
}

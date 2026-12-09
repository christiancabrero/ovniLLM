package com.fold4llm.app.engine

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fold4llm.app.data.BenchmarkReport
import com.fold4llm.app.data.BenchmarkStore
import com.fold4llm.app.data.EngineSettings
import com.fold4llm.app.data.ModelCatalog
import com.fold4llm.app.data.ModelEntry
import com.fold4llm.app.data.SettingsStore
import com.fold4llm.app.nativebridge.BackendDeviceInfo
import com.fold4llm.app.nativebridge.HardwareProbeResponse
import com.fold4llm.app.nativebridge.LoadModelResponse
import com.fold4llm.app.nativebridge.LoadProgressCallback
import com.fold4llm.app.nativebridge.NativeEngine
import com.fold4llm.app.nativebridge.TelemetryResponse
import com.fold4llm.app.nativebridge.TokenStreamCallback
import com.fold4llm.app.service.InferenceService
import com.fold4llm.app.service.ModelDownloadService
import com.fold4llm.app.voice.VoiceManager
import com.fold4llm.app.voice.VoiceUiState
import com.fold4llm.app.watch.WatchBridgeManager
import com.fold4llm.app.watch.WatchBridgeUiState
import com.fold4llm.app.watch.WatchCallBridge
import com.fold4llm.app.watch.WatchCallUiState
import com.fold4llm.app.watch.WatchIncomingCommand
import com.fold4llm.app.watch.WatchVoiceCallService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class ChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val meta: String = "",
    val translatedThinking: String = "",
    val isTranslatingThinking: Boolean = false
)

data class AppUiState(
    val engineReady: Boolean = false,
    val engineInitError: String? = null,
    val discoveredDevices: List<BackendDeviceInfo> = emptyList(),
    val models: List<ModelEntry> = emptyList(),
    val loadedModel: ModelEntry? = null,
    val loadInfo: LoadModelResponse? = null,
    val isLoadingModel: Boolean = false,
    val loadProgress: Float = 0f,
    val isGenerating: Boolean = false,
    val isBenchmarking: Boolean = false,
    val statusBanner: String = "Inicializando motor nativo...",
    val errorBanner: String? = null,
    val settings: EngineSettings = EngineSettings(),
    val telemetry: TelemetryResponse = TelemetryResponse(),
    val messages: List<ChatMessage> = emptyList(),
    val hardwareProbe: HardwareProbeResponse? = null,
    val benchmarkHistory: List<BenchmarkReport> = emptyList(),
    val activeReport: BenchmarkReport? = null,
    val externalServer: ExternalServerStatus = ExternalServerStatus(),
    val voice: VoiceUiState = VoiceUiState(),
    val watchBridge: WatchBridgeUiState = WatchBridgeUiState(),
    val watchCall: WatchCallUiState = WatchCallUiState()
)

class EngineViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private val voiceManager = VoiceManager(appContext)
    private val watchBridge = WatchBridgeManager(appContext)
    private val watchBtRecorder = com.fold4llm.app.watch.WatchBtRecorder(appContext)

    private var nextMsgId = 1L

    init {
        val savedSettings = SettingsStore.load(appContext)
        val catalog = ModelCatalog.loadAll(appContext)
        val history = BenchmarkStore.loadAll(appContext)
        voiceManager.setSpeechRate(savedSettings.voiceSpeechRate)
        voiceManager.applyTtsLanguage(savedSettings.voiceLanguage)
        watchBridge.refreshEnvironment(savedSettings.watchDeviceAddress, savedSettings.watchDeviceName)
        watchBridge.setCommandHandler { cmd -> handleWatchCommand(cmd) }
        WatchCallBridge.onPromptFromWatchCall = { prompt -> generateReplyForWatchCall(prompt) }
        WatchCallBridge.onReplyForWatchNotification = { q, a ->
            watchBridge.postWatchAssistantNotification(
                title = "Fold4 LLM · ${q.take(36)}",
                body = a.take(420),
                isReply = true
            )
        }
        _uiState.update {
            it.copy(
                settings = savedSettings,
                models = catalog,
                benchmarkHistory = history,
                activeReport = history.firstOrNull(),
                voice = voiceManager.state.value,
                watchBridge = watchBridge.state.value
            )
        }
        observeVoiceAndWatch()
        if (savedSettings.watchBridgeEnabled && watchBridge.hasBluetoothConnectPermission()) {
            watchBridge.startBridge(savedSettings.watchDeviceAddress, savedSettings.watchDeviceName)
        }
        initNativeEngine()
        observeDownloads()
        startTelemetryLoop()
    }

    private fun observeVoiceAndWatch() {
        viewModelScope.launch {
            voiceManager.state.collect { vs ->
                _uiState.update { it.copy(voice = vs) }
            }
        }
        viewModelScope.launch {
            watchBridge.state.collect { ws ->
                _uiState.update { it.copy(watchBridge = ws) }
            }
        }
        viewModelScope.launch {
            WatchVoiceCallService.state.collect { cs ->
                _uiState.update { it.copy(watchCall = cs) }
            }
        }
    }

    override fun onCleared() {
        watchBridge.stopBridge()
        voiceManager.release()
        super.onCleared()
    }

    private fun initNativeEngine() {
        viewModelScope.launch(Dispatchers.IO) {
            val libDir = appContext.applicationInfo.nativeLibraryDir
            // Always register 4 virtual Hexagon HTP sessions (~14 GB virtual IOVA) so
            // 35B MoE models (~8.8 GiB) can offload 100% to Hexagon v75 without restarting.
            val res = NativeEngine.initBackends(libDir, 4)
            val err = NativeEngine.loadError
            _uiState.update {
                it.copy(
                    engineReady = res.ok,
                    engineInitError = if (res.ok) null else (err ?: "Error inicializando backends"),
                    discoveredDevices = res.devices,
                    statusBanner = if (res.ok) {
                        val names = res.devices.joinToString(", ") { d -> d.name }
                        "Backends detectados: $names"
                    } else {
                        "Fallo al iniciar motor nativo"
                    }
                )
            }
        }
    }

    private fun observeDownloads() {
        viewModelScope.launch {
            ModelDownloadService.state.collect { dl ->
                if (dl.completedModelId != null && dl.completedPath != null) {
                    val updated = _uiState.value.models.map { m ->
                        if (m.id == dl.completedModelId) {
                            m.copy(localPath = dl.completedPath, verifiedSha256 = dl.completedSha256 ?: "")
                        } else m
                    }
                    ModelCatalog.saveAll(appContext, updated)
                    _uiState.update { it.copy(models = updated, statusBanner = "Modelo descargado y verificado (SHA-256).") }
                }
            }
        }
    }

    private fun startTelemetryLoop() {
        viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                if (_uiState.value.engineReady) {
                    val t = NativeEngine.getTelemetry()
                    _uiState.update { it.copy(telemetry = t) }
                }
                delay(1500L)
            }
        }
    }

    fun refreshCatalog() {
        val list = ModelCatalog.loadAll(appContext)
        _uiState.update { it.copy(models = list) }
    }

    fun updateSettings(newSettings: EngineSettings) {
        val prev = _uiState.value.settings
        SettingsStore.save(appContext, newSettings)
        _uiState.update { it.copy(settings = newSettings) }
        if (prev.voiceSpeechRate != newSettings.voiceSpeechRate) {
            voiceManager.setSpeechRate(newSettings.voiceSpeechRate)
        }
        if (prev.voiceLanguage != newSettings.voiceLanguage) {
            voiceManager.applyTtsLanguage(newSettings.voiceLanguage)
        }
        if (newSettings.useExternalServer && (!prev.useExternalServer || prev.externalServerUrl != newSettings.externalServerUrl)) {
            probeExternalServer()
        }
    }

    // ---- Voice Mode (STT + TTS) ----

    fun startVoiceDictation(
        fromWatch: Boolean = false,
        onTextForEditor: ((String) -> Unit)? = null
    ) {
        val s = _uiState.value.settings
        val useWatchSco = fromWatch && s.watchRouteAudioSco
        val btTarget = s.watchDeviceName.ifBlank { s.watchDeviceAddress }.ifBlank { null }
        if (fromWatch) {
            watchBridge.sendStatus("listening", activeModelLabel())
        }
        voiceManager.startListening(
            languageTag = s.voiceLanguage,
            useBluetoothSco = useWatchSco,
            preferredBtDevice = btTarget,
            onResult = { transcript ->
                if (fromWatch) {
                    val cmdId = System.currentTimeMillis().toString()
                    watchBridge.sendTranscript(cmdId, transcript)
                    sendChatMessage(
                        userText = transcript,
                        watchCommand = WatchIncomingCommand(
                            type = "prompt",
                            id = cmdId,
                            text = transcript,
                            replyMode = s.watchReplyMode,
                            source = "WATCH_VOICE"
                        )
                    )
                } else if (s.voiceAutoSend && (_uiState.value.loadedModel != null || s.useExternalServer)) {
                    sendChatMessage(transcript)
                } else {
                    onTextForEditor?.invoke(transcript)
                }
            },
            onError = { err ->
                _uiState.update { it.copy(statusBanner = err) }
                if (fromWatch) {
                    watchBridge.sendStatus("idle", activeModelLabel())
                }
            }
        )
    }

    fun stopVoiceDictation() {
        voiceManager.stopListening()
    }

    fun speakMessage(messageId: Long, rawText: String, routeToWatch: Boolean = false) {
        val s = _uiState.value.settings
        val btTarget = s.watchDeviceName.ifBlank { s.watchDeviceAddress }.ifBlank { null }
        voiceManager.speak(
            rawText = rawText,
            messageId = messageId,
            routeToBluetoothSco = routeToWatch && s.watchRouteAudioSco,
            preferredBtDevice = btTarget
        )
    }

    fun stopSpeaking() {
        voiceManager.stopSpeaking()
    }

    fun cycleSpeechRate() {
        val rates = listOf(0.85f, 1.0f, 1.25f, 1.5f)
        val cur = _uiState.value.settings.voiceSpeechRate
        val next = rates.firstOrNull { it > cur + 0.05f } ?: rates.first()
        updateSettings(_uiState.value.settings.copy(voiceSpeechRate = next))
    }

    // ---- Xiaomi Watch Bluetooth Bridge ----

    fun refreshWatchDevices() {
        val s = _uiState.value.settings
        watchBridge.refreshEnvironment(s.watchDeviceAddress, s.watchDeviceName)
        val ws = watchBridge.state.value
        if (s.watchDeviceAddress.isBlank() && ws.selectedAddress.isNotBlank()) {
            updateSettings(s.copy(watchDeviceAddress = ws.selectedAddress, watchDeviceName = ws.selectedName))
        }
    }

    fun selectWatchDevice(address: String, name: String) {
        watchBridge.selectDevice(address, name)
        updateSettings(_uiState.value.settings.copy(watchDeviceAddress = address, watchDeviceName = name))
    }

    fun setWatchBridgeEnabled(enabled: Boolean) {
        val s = _uiState.value.settings
        if (enabled) {
            watchBridge.refreshEnvironment(s.watchDeviceAddress, s.watchDeviceName)
            val ws = watchBridge.state.value
            val addr = s.watchDeviceAddress.ifBlank { ws.selectedAddress }
            val name = s.watchDeviceName.ifBlank { ws.selectedName }
            updateSettings(s.copy(watchBridgeEnabled = true, watchDeviceAddress = addr, watchDeviceName = name))
            watchBridge.startBridge(addr, name)
        } else {
            updateSettings(s.copy(watchBridgeEnabled = false))
            watchBridge.stopBridge()
        }
    }

    fun triggerWatchVoiceAsk() {
        if (!_uiState.value.watchBridge.enabled) {
            setWatchBridgeEnabled(true)
        }
        startVoiceDictation(fromWatch = true)
    }

    fun toggleWatchVoiceCall() {
        if (WatchVoiceCallService.state.value.active) {
            WatchVoiceCallService.hangup(appContext)
            _uiState.update { it.copy(statusBanner = "Llamada IA con reloj finalizada.") }
            return
        }
        val s = _uiState.value.settings
        if (!s.useExternalServer && _uiState.value.loadedModel == null) {
            _uiState.update { it.copy(errorBanner = "Carga primero un modelo en Modelos antes de iniciar la llamada con el reloj.") }
            return
        }
        val wb = _uiState.value.watchBridge
        val devName = s.watchDeviceName.ifBlank { wb.selectedName }
        val devAddr = s.watchDeviceAddress.ifBlank { wb.selectedAddress }
        val wantsText = s.watchReplyMode != "AUDIO"
        WatchVoiceCallService.startCall(
            context = appContext,
            deviceName = devName,
            deviceAddress = devAddr,
            language = s.voiceLanguage,
            speechRate = s.voiceSpeechRate,
            sendTextNotif = wantsText
        )
        _uiState.update { it.copy(statusBanner = "Iniciando llamada IA en ${devName.ifBlank { "reloj BT" }} (funciona con pantalla apagada)...") }
    }

    private suspend fun generateReplyForWatchCall(promptText: String): String {
        val sNow = _uiState.value.settings
        val useExt = sNow.useExternalServer
        val model = _uiState.value.loadedModel
        if (!useExt && model == null) {
            return "No hay ningún modelo cargado en el teléfono."
        }
        val done = CompletableDeferred<String>()
        val priorMessages = _uiState.value.messages
        val userMsg = ChatMessage(id = nextMsgId++, isUser = true, text = "[📞 Reloj] $promptText")
        val assistantId = nextMsgId++
        val assistantPlaceholder = ChatMessage(id = assistantId, isUser = false, text = "")

        _uiState.update {
            it.copy(
                messages = it.messages + userMsg + assistantPlaceholder,
                isGenerating = true,
                errorBanner = null,
                statusBanner = "Llamada reloj · Generando respuesta..."
            )
        }

        val sb = StringBuilder()
        val onTok: (String) -> Unit = { tok ->
            sb.append(tok)
            val current = sb.toString()
            _uiState.update { st ->
                st.copy(messages = st.messages.map { m -> if (m.id == assistantId) m.copy(text = current) else m })
            }
        }

        try {
            val res = if (useExt) {
                val chatMsgs = mutableListOf<Pair<String, String>>()
                chatMsgs.add("system" to "Eres un asistente útil, directo y breve en una llamada de voz. Responde de forma natural y concisa en el idioma del usuario.")
                priorMessages.takeLast(6).forEach { m ->
                    val cleaned = stripThinkBlocks(m.text).removePrefix("[📞 Reloj] ").removePrefix("[⌚ Reloj] ")
                    if (cleaned.isNotBlank()) chatMsgs.add((if (m.isUser) "user" else "assistant") to cleaned)
                }
                chatMsgs.add("user" to promptText)
                LocalServerClient.streamChat(
                    rawBaseUrl = sNow.externalServerUrl,
                    messages = chatMsgs,
                    maxTokens = sNow.maxTokens.coerceAtMost(320),
                    temperature = sNow.temperature,
                    topP = sNow.topP,
                    topK = sNow.topK,
                    minP = sNow.minP,
                    repeatPenalty = sNow.repeatPenalty,
                    onToken = onTok
                )
            } else {
                val prompt = buildFormattedConversationPrompt(model!!, priorMessages, promptText, enableThinking = false)
                NativeEngine.generate(
                    prompt = prompt,
                    maxTokens = sNow.maxTokens.coerceAtMost(320),
                    temp = sNow.temperature,
                    topP = sNow.topP,
                    topK = sNow.topK,
                    minP = sNow.minP,
                    repeatPenalty = sNow.repeatPenalty,
                    clearHistory = true,
                    tokenCb = object : TokenStreamCallback {
                        override fun onToken(token: String) = onTok(token)
                    }
                )
            }

            val finalRaw = if (sb.isNotEmpty()) sb.toString() else res.text
            val cleanAnswer = stripThinkBlocks(finalRaw)
            val meta = if (res.ok) {
                val tag = if (res.cancelled) "Detenido" else "Llamada reloj"
                "$tag · Decode ${String.format("%.1f", res.decodeTps)} tok/s (${res.genTokens} tok)"
            } else {
                "Error: ${res.error}"
            }
            _uiState.update { st ->
                st.copy(
                    isGenerating = false,
                    statusBanner = meta,
                    messages = st.messages.map { m ->
                        if (m.id == assistantId) m.copy(text = finalRaw, meta = meta) else m
                    }
                )
            }
            done.complete(cleanAnswer.ifBlank { "No pude generar una respuesta." })
            return done.await()
        } catch (t: Throwable) {
            NativeEngine.cancel()
            val partial = sb.toString()
            _uiState.update { st ->
                st.copy(
                    isGenerating = false,
                    statusBanner = "Llamada interrumpida",
                    messages = st.messages.map { m ->
                        if (m.id == assistantId) m.copy(text = partial.ifBlank { "(Llamada colgada)" }, meta = "Colgado") else m
                    }
                )
            }
            throw t
        } finally {
            _uiState.update { it.copy(isGenerating = false) }
        }
    }

    fun sendWatchInteractiveNotification() {
        val modelLabel = activeModelLabel()
        watchBridge.postWatchAssistantNotification(
            title = "Fold4 LLM · $modelLabel",
            body = "Pulsa 'Responder' o 'Voz reloj' desde tu reloj para preguntar al modelo local.",
            isReply = true
        )
        _uiState.update { it.copy(statusBanner = "Notificación interactiva enviada al reloj.") }
    }

    fun sendWatchTestDelayed(delaySeconds: Int = 5) {
        _uiState.update { it.copy(statusBanner = "Notificación de prueba al reloj en $delaySeconds s (apaga la pantalla ahora)...") }
        viewModelScope.launch(Dispatchers.IO) {
            delay(delaySeconds * 1000L)
            val modelLabel = activeModelLabel()
            watchBridge.postWatchAssistantNotification(
                title = "Prueba Reloj · $modelLabel",
                body = "Conexión con Fold4 LLM verificada. Responde desde tu reloj para preguntar al modelo.",
                isReply = true
            )
            _uiState.update { it.copy(statusBanner = "Notificación diferida enviada al reloj.") }
        }
    }

    fun retryUserMessage(userMessageId: Long) {
        if (_uiState.value.isGenerating || _uiState.value.isBenchmarking) return
        val msgs = _uiState.value.messages
        val idx = msgs.indexOfFirst { it.id == userMessageId && it.isUser }
        if (idx < 0) return
        val promptText = msgs[idx].text.removePrefix("[⌚ Reloj] ").trim()
        if (promptText.isEmpty()) return

        // Trim from this user turn onward so retrying cleanly regenerates without duplicate history
        val kept = msgs.subList(0, idx)
        _uiState.update { it.copy(messages = kept) }
        sendChatMessage(promptText)
    }

    private fun activeModelLabel(): String {
        val st = _uiState.value
        return if (st.settings.useExternalServer) {
            st.externalServer.modelName.ifBlank { "Servidor Local" }
        } else {
            st.loadedModel?.displayName ?: "Sin modelo"
        }
    }

    private fun handleWatchCommand(cmd: WatchIncomingCommand) {
        when (cmd.type) {
            "ping" -> {
                val ready = _uiState.value.loadedModel != null || _uiState.value.settings.useExternalServer
                watchBridge.sendJsonToWatch(
                    org.json.JSONObject()
                        .put("type", "pong")
                        .put("model", activeModelLabel())
                        .put("ready", ready)
                )
            }
            "cancel" -> {
                if (WatchVoiceCallService.state.value.active) {
                    WatchVoiceCallService.hangup(appContext)
                }
                cancelActiveOperation()
                voiceManager.stopSpeaking()
                voiceManager.stopListening()
                watchBridge.sendStatus("idle", activeModelLabel())
            }
            "voice_start" -> {
                toggleWatchVoiceCall()
            }
            "bt_rec_start" -> {
                val pref = _uiState.value.settings.watchDeviceName.ifBlank { "REDMI Watch 6" }
                watchBtRecorder.startRecording(
                    preferredWatchName = pref,
                    micMode = cmd.micMode,
                    onStarted = { dev ->
                        watchBridge.sendJsonToWatch(
                            org.json.JSONObject()
                                .put("type", "bt_rec_started")
                                .put("detail", "Grabando ($dev)...")
                        )
                    },
                    onStopped = { sec, hasAudio ->
                        watchBridge.sendJsonToWatch(
                            org.json.JSONObject()
                                .put("type", "bt_rec_ready")
                                .put("sec", sec)
                                .put("ok", hasAudio)
                        )
                    }
                )
            }
            "bt_rec_stop" -> {
                watchBtRecorder.stopRecording()
            }
            "bt_rec_play" -> {
                watchBtRecorder.playLastRecording()
            }
            "bt_rec_discard" -> {
                watchBtRecorder.discardRecording()
                watchBridge.sendStatus("idle", activeModelLabel())
            }
            "models_list" -> {
                sendModelsListToWatch()
            }
            "model_load" -> {
                val targetId = cmd.text.ifBlank { cmd.id }
                val target = _uiState.value.models.firstOrNull {
                    it.isDownloaded && (it.id == targetId || it.fileName == targetId)
                }
                if (target != null) {
                    watchBridge.sendStatus("thinking", "Cargando ${target.displayName.take(22)}...")
                    loadModel(target)
                    viewModelScope.launch(Dispatchers.IO) {
                        // Poll until load finishes then push updated list to watch
                        var tries = 0
                        while (tries < 60 && _uiState.value.isLoadingModel) {
                            kotlinx.coroutines.delay(500L)
                            tries++
                        }
                        sendModelsListToWatch()
                    }
                } else {
                    watchBridge.sendStatus("idle", "Modelo no encontrado en disco")
                }
            }
            "model_unload" -> {
                unloadModel()
                sendModelsListToWatch()
            }
            "get_full_answer" -> {
                val full = watchBridge.lastFullAnswer
                if (full.isNotBlank()) {
                    viewModelScope.launch(Dispatchers.IO) {
                        val chunkSize = 550
                        var idx = 0
                        var part = 0
                        while (idx < full.length) {
                            val end = (idx + chunkSize).coerceAtMost(full.length)
                            val slice = full.substring(idx, end)
                            watchBridge.sendJsonToWatch(
                                org.json.JSONObject()
                                    .put("type", "answer_chunk")
                                    .put("part", part)
                                    .put("text", slice)
                                    .put("final", end >= full.length)
                            )
                            idx = end
                            part++
                            kotlinx.coroutines.delay(140L)
                        }
                    }
                }
            }
            "get_answer_code" -> {
                val code = watchBridge.lastCodeBlock.ifBlank { watchBridge.lastFullAnswer }
                val ext = watchBridge.lastCodeExt.ifBlank { "txt" }
                if (code.isNotBlank()) {
                    val fname = "codigo_${System.currentTimeMillis() % 10000}.$ext"
                    watchBridge.sendFileViaBridge(fname, "doc", code.toByteArray(Charsets.UTF_8))
                }
            }
            "bt_rec_send" -> {
                val pcm = watchBtRecorder.consumeRecordedFloatPcm()
                if (pcm == null || pcm.isEmpty()) {
                    watchBridge.sendFinalResponse(cmd.id, "Voz", "No hay grabación lista para enviar.", 0.0, false)
                    return
                }
                viewModelScope.launch(Dispatchers.IO) {
                    watchBridge.sendStatus("transcribing", activeModelLabel())
                    val whisperFile = java.io.File(ModelCatalog.modelsDir(appContext), com.fold4llm.app.voice.VoiceManager.WHISPER_FILE_NAME)
                    if (!whisperFile.exists() || !com.fold4llm.app.nativebridge.WhisperEngine.load(whisperFile.absolutePath)) {
                        watchBridge.sendFinalResponse(cmd.id, "Voz", "Falta modelo Whisper local.", 0.0, true)
                        return@launch
                    }
                    val langCode = _uiState.value.settings.voiceLanguage.substringBefore("-").ifBlank { "es" }
                    val transcript = com.fold4llm.app.nativebridge.WhisperEngine.transcribe(pcm, langCode, nThreads = 4)
                        .replace(Regex("\\[.*?\\]|\\(.*?\\)"), "")
                        .trim()
                    if (transcript.isBlank()) {
                        watchBridge.sendFinalResponse(cmd.id, "Voz", "No se detectó voz clara en la grabación.", 0.0, false)
                        return@launch
                    }
                    watchBridge.sendTranscript(cmd.id, transcript)
                    watchBridge.sendStatus("thinking", activeModelLabel())
                    val answer = runCatching { generateReplyForWatchCall(transcript) }
                        .getOrElse { "Error: ${it.message}" }
                    watchBridge.sendFinalResponse(cmd.id, transcript, answer, 0.0, true)
                    if (cmd.replyMode != "TEXT") {
                        voiceManager.speak(answer, null)
                    }
                }
            }
            "prompt" -> {
                if (cmd.text.isNotBlank()) {
                    if (cmd.source == "VELA_BRIDGE") {
                        viewModelScope.launch(Dispatchers.IO) {
                            watchBridge.sendTranscript(cmd.id, cmd.text)
                            watchBridge.sendStatus("thinking", activeModelLabel())
                            val answer = runCatching { generateReplyForWatchCall(cmd.text) }
                                .getOrElse { "Error: ${it.message}" }
                            watchBridge.sendFinalResponse(cmd.id, cmd.text, answer, 0.0, true)
                            if (cmd.replyMode == "AUDIO" || cmd.replyMode == "BOTH") {
                                voiceManager.speak(answer, null)
                            }
                        }
                    } else {
                        sendChatMessage(userText = cmd.text, watchCommand = cmd)
                    }
                }
            }
            "audio_file" -> {
                val bytes = cmd.audioBytes
                if (bytes != null && bytes.isNotEmpty()) {
                    viewModelScope.launch(Dispatchers.IO) {
                        watchBridge.sendStatus("transcribing", activeModelLabel())
                        val pcm = com.fold4llm.app.voice.AudioDecoder.decodeTo16kMonoFloat(appContext, bytes, cmd.audioExt)
                        if (pcm == null || pcm.isEmpty()) {
                            watchBridge.sendFinalResponse(cmd.id, "Audio", "No se pudo decodificar el audio del reloj.", 0.0, true)
                            return@launch
                        }
                        val whisperFile = java.io.File(ModelCatalog.modelsDir(appContext), com.fold4llm.app.voice.VoiceManager.WHISPER_FILE_NAME)
                        if (!whisperFile.exists() || !com.fold4llm.app.nativebridge.WhisperEngine.load(whisperFile.absolutePath)) {
                            watchBridge.sendFinalResponse(cmd.id, "Audio", "Falta el modelo Whisper local.", 0.0, true)
                            return@launch
                        }
                        val langCode = _uiState.value.settings.voiceLanguage.substringBefore("-").ifBlank { "es" }
                        val transcript = com.fold4llm.app.nativebridge.WhisperEngine.transcribe(pcm, langCode, nThreads = 4)
                            .replace(Regex("\\[.*?\\]|\\(.*?\\)"), "")
                            .trim()
                        if (transcript.isBlank()) {
                            watchBridge.sendFinalResponse(cmd.id, "Audio", "No se detectó voz en la grabación.", 0.0, false)
                            return@launch
                        }
                        watchBridge.sendTranscript(cmd.id, transcript)
                        watchBridge.sendStatus("thinking", activeModelLabel())
                        val answer = runCatching { generateReplyForWatchCall(transcript) }
                            .getOrElse { "Error: ${it.message}" }
                        watchBridge.sendFinalResponse(cmd.id, transcript, answer, 0.0, true)
                        if (cmd.replyMode != "TEXT") {
                            voiceManager.speak(answer, null)
                        }
                    }
                }
            }
            "translate" -> {
                if (cmd.text.isNotBlank()) {
                    val lang = cmd.targetLang.ifBlank { "Inglés" }
                    viewModelScope.launch(Dispatchers.IO) {
                        val prompt = "Traduce el siguiente texto al idioma $lang. Devuelve únicamente la traducción limpia, sin explicaciones ni comillas:\n\n${cmd.text}"
                        val translated = runCatching { generateReplyForWatchCall(prompt) }
                            .getOrElse { "Error traduciendo: ${it.message}" }
                            .trim()
                        watchBridge.sendJsonToWatch(
                            org.json.JSONObject()
                                .put("type", "translation_result")
                                .put("id", cmd.id)
                                .put("original", cmd.text)
                                .put("translated", translated)
                                .put("targetLang", lang)
                                .put("text", "[$lang]\n$translated")
                        )
                    }
                }
            }
        }
    }

    private fun sendModelsListToWatch() {
        val loaded = _uiState.value.loadedModel
        val downloaded = _uiState.value.models.filter { it.isDownloaded }.take(12)
        val arr = org.json.JSONArray()
        downloaded.forEach { m ->
            val gb = String.format(java.util.Locale.US, "%.1fG", m.expectedSizeBytes / 1_000_000_000.0)
            arr.put(
                org.json.JSONObject()
                    .put("id", m.id)
                    .put("n", m.displayName.take(26))
                    .put("gb", gb)
                    .put("on", loaded?.id == m.id)
            )
        }
        watchBridge.sendJsonToWatch(
            org.json.JSONObject()
                .put("type", "models_list_resp")
                .put("loadedId", loaded?.id ?: "")
                .put("loadedName", loaded?.displayName?.take(28) ?: "Ninguno")
                .put("items", arr)
        )
    }

    fun probeExternalServer() {
        val url = _uiState.value.settings.externalServerUrl
        viewModelScope.launch(Dispatchers.IO) {
            val status = LocalServerClient.probe(url)
            _uiState.update {
                it.copy(
                    externalServer = status,
                    statusBanner = status.detail,
                    errorBanner = if (!status.reachable && it.settings.useExternalServer) status.detail else null
                )
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorBanner = null) }
    }

    fun downloadModel(model: ModelEntry) {
        if (model.downloadUrl.isBlank()) return
        ModelDownloadService.startDownload(
            appContext,
            model.id,
            model.downloadUrl,
            model.fileName,
            model.expectedSha256
        )
    }

    fun cancelDownload() {
        ModelDownloadService.cancelDownload(appContext)
    }

    fun toggleFavorite(modelId: String) {
        val updated = _uiState.value.models.map { m ->
            if (m.id == modelId) m.copy(isFavorite = !m.isFavorite) else m
        }
        ModelCatalog.saveAll(appContext, updated)
        val toggled = updated.find { it.id == modelId }
        _uiState.update { st ->
            st.copy(
                models = updated,
                loadedModel = st.loadedModel?.let { lm -> if (lm.id == modelId && toggled != null) toggled else lm },
                statusBanner = if (toggled?.isFavorite == true) {
                    "Marcado como favorito: ${toggled.displayName}"
                } else {
                    "Quitado de favoritos: ${toggled?.displayName ?: ""}"
                }
            )
        }
    }

    fun addModelFromLibrary(entry: ModelEntry, startDownloadNow: Boolean = false) {
        val current = _uiState.value.models
        val existing = current.find { it.id == entry.id || it.fileName == entry.fileName }
        val target = existing ?: run {
            val mDir = ModelCatalog.modelsDir(appContext)
            val candidate = File(mDir, entry.fileName)
            val resolved = if (candidate.exists() && candidate.length() > 1024L) {
                entry.copy(localPath = candidate.absolutePath)
            } else entry
            val updated = current + resolved
            ModelCatalog.saveAll(appContext, updated)
            _uiState.update {
                it.copy(
                    models = updated,
                    statusBanner = "Añadido a tu lista: ${resolved.displayName}"
                )
            }
            resolved
        }
        if (startDownloadNow && !target.isDownloaded && target.downloadUrl.isNotBlank()) {
            downloadModel(target)
        }
    }

    fun registerLocalPath(path: String, displayName: String, license: String, origin: String) {
        val f = File(path.trim())
        if (!f.exists() || !f.isFile) {
            _uiState.update { it.copy(errorBanner = "El archivo no existe o no es legible: $path") }
            return
        }
        val entry = ModelEntry(
            id = "path-${System.currentTimeMillis()}",
            displayName = displayName.ifBlank { f.nameWithoutExtension },
            repoId = origin.ifBlank { "Ruta local (sin duplicar)" },
            fileName = f.name,
            downloadUrl = "",
            license = license.ifBlank { "Verificar en origen" },
            totalParams = "Ver metadatos GGUF al cargar",
            activeParams = "—",
            quantization = ModelCatalog.inferQuantFromName(f.name),
            expectedSizeBytes = f.length(),
            localPath = f.absolutePath,
            importedWithoutCopy = true,
            provenanceNotes = "Importado por ruta directa sin duplicar bytes en UFS."
        )
        val updated = _uiState.value.models + entry
        ModelCatalog.saveAll(appContext, updated)
        _uiState.update { it.copy(models = updated, statusBanner = "Modelo importado sin duplicar: ${f.name}") }
    }

    fun importFromSafUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val resolvedPath = resolveZeroCopyPath(uri)
            if (resolvedPath != null && File(resolvedPath).canRead()) {
                val f = File(resolvedPath)
                registerLocalPath(f.absolutePath, f.nameWithoutExtension, "Verificar licencia", "Importado SAF (sin duplicar)")
                return@launch
            }
            // Fallback: copy only if direct path cannot be opened due to scoped storage
            val name = queryFileName(uri) ?: "imported_${System.currentTimeMillis()}.gguf"
            val dest = File(ModelCatalog.modelsDir(appContext), name)
            _uiState.update { it.copy(statusBanner = "Scoped Storage impide acceso directo; copiando $name a directorio privado...") }
            runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { inp ->
                    dest.outputStream().use { out -> inp.copyTo(out, 1024 * 1024) }
                }
            }.onSuccess {
                registerLocalPath(dest.absolutePath, dest.nameWithoutExtension, "Verificar licencia", "Importado SAF (copia privada)")
            }.onFailure { t ->
                _uiState.update { it.copy(errorBanner = "Error importando GGUF: ${t.message}") }
            }
        }
    }

    private fun queryFileName(uri: Uri): String? {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return null
    }

    private fun resolveZeroCopyPath(uri: Uri): String? {
        val docId = uri.lastPathSegment ?: return null
        if (docId.startsWith("primary:")) {
            return "/storage/emulated/0/" + docId.removePrefix("primary:")
        }
        return null
    }

    fun deleteModelFile(model: ModelEntry) {
        if (_uiState.value.loadedModel?.id == model.id) {
            unloadModel()
        }
        if (model.localPath.isNotBlank() && !model.importedWithoutCopy) {
            runCatching { File(model.localPath).delete() }
        }
        val updated = _uiState.value.models.map {
            if (it.id == model.id) it.copy(localPath = "", verifiedSha256 = "") else it
        }
        ModelCatalog.saveAll(appContext, updated)
        _uiState.update { it.copy(models = updated, statusBanner = "Archivo de modelo eliminado.") }
    }

    fun loadModel(model: ModelEntry) {
        if (!model.isDownloaded) {
            _uiState.update { it.copy(errorBanner = "El archivo GGUF no está descargado o no existe en disco.") }
            return
        }
        if (_uiState.value.isLoadingModel || _uiState.value.isGenerating || _uiState.value.isBenchmarking) return

        viewModelScope.launch(Dispatchers.IO) {
            val s = _uiState.value.settings
            InferenceService.start(appContext, "Cargando ${model.displayName}", "Backend: ${s.backendMode}")
            _uiState.update {
                it.copy(
                    isLoadingModel = true,
                    loadProgress = 0f,
                    errorBanner = null,
                    statusBanner = "Cargando ${model.displayName}..."
                )
            }
            val cb = object : LoadProgressCallback {
                override fun onProgress(progress: Float) {
                    _uiState.update { st -> st.copy(loadProgress = progress) }
                }
            }
            val res = NativeEngine.loadModel(
                modelPath = model.localPath,
                backendMode = s.backendMode,
                nCtx = s.nCtx,
                nGpuLayers = s.nGpuLayers,
                nThreads = s.nThreads,
                nBatch = s.nBatch,
                nUbatch = s.nUbatch,
                kvQuant = s.kvQuant,
                loadMode = s.loadMode,
                lazyMode = s.lazyMode,
                moeCacheMb = s.moeCacheMb,
                loadMtp = s.loadMtp,
                progressCb = cb
            )
            if (res.ok) {
                InferenceService.start(
                    appContext,
                    "Modelo cargado: ${model.displayName}",
                    "${res.backend} · PSS ${res.memAfter.pssMb} MB · DMA ${res.memAfter.dmaBufMb} MB",
                    holdWakeLock = false
                )
                _uiState.update {
                    it.copy(
                        isLoadingModel = false,
                        loadProgress = 1f,
                        loadedModel = model,
                        loadInfo = res,
                        messages = emptyList(),
                        statusBanner = "Cargado en ${String.format("%.0f", res.loadMs)} ms · ${res.backend} · PSS ${res.memAfter.pssMb} MB + DMA ${res.memAfter.dmaBufMb} MB"
                    )
                }
            } else {
                InferenceService.finish(appContext)
                _uiState.update {
                    it.copy(
                        isLoadingModel = false,
                        loadProgress = 0f,
                        loadedModel = null,
                        loadInfo = null,
                        errorBanner = res.error,
                        statusBanner = "Error cargando modelo"
                    )
                }
            }
        }
    }

    fun unloadModel() {
        viewModelScope.launch(Dispatchers.IO) {
            NativeEngine.unloadModel()
            InferenceService.finish(appContext)
            val t = NativeEngine.getTelemetry()
            _uiState.update {
                it.copy(
                    loadedModel = null,
                    loadInfo = null,
                    isGenerating = false,
                    telemetry = t,
                    statusBanner = "Modelo descargado de memoria · RAM libre: ${t.memory.memAvailMb} MB"
                )
            }
        }
    }

    fun cancelActiveOperation() {
        NativeEngine.cancel()
        LocalServerClient.cancel()
        _uiState.update { it.copy(statusBanner = "Cancelando operación...") }
    }

    fun clearChat() {
        viewModelScope.launch(Dispatchers.IO) {
            NativeEngine.clearContext()
            _uiState.update { it.copy(messages = emptyList(), statusBanner = "Contexto limpiado.") }
        }
    }

    fun sendChatMessage(userText: String, watchCommand: WatchIncomingCommand? = null) {
        val trimmed = userText.trim()
        if (trimmed.isEmpty()) return
        val sNow = _uiState.value.settings
        val useExt = sNow.useExternalServer
        val model = _uiState.value.loadedModel
        if (!useExt && model == null) {
            val err = "Carga primero un modelo en la pestaña Modelos o activa el Modo Servidor Externo en Ajustes."
            _uiState.update { it.copy(errorBanner = err) }
            if (watchCommand != null) {
                watchBridge.sendFinalResponse(
                    id = watchCommand.id,
                    question = trimmed,
                    answer = "No hay ningún modelo cargado en Fold4 MoE LLM.",
                    tokPerSec = 0.0,
                    sendWatchNotification = true
                )
            }
            return
        }
        if (_uiState.value.isGenerating || _uiState.value.isBenchmarking) return

        voiceManager.stopSpeaking()

        val priorMessages = _uiState.value.messages
        val userLabelPrefix = if (watchCommand != null) "[⌚ Reloj] " else ""
        val userMsg = ChatMessage(id = nextMsgId++, isUser = true, text = userLabelPrefix + trimmed)
        val assistantId = nextMsgId++
        val assistantPlaceholder = ChatMessage(id = assistantId, isUser = false, text = "")

        val activeLabel = if (useExt) {
            "Termux/Shell (${sNow.externalServerUrl})"
        } else {
            _uiState.value.loadInfo?.backend ?: ""
        }

        _uiState.update {
            it.copy(
                messages = it.messages + userMsg + assistantPlaceholder,
                isGenerating = true,
                errorBanner = null,
                statusBanner = if (watchCommand != null) "Respondiendo al reloj ($activeLabel)..." else "Generando localmente ($activeLabel)..."
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            val s = _uiState.value.settings
            val titleName = if (useExt) {
                _uiState.value.externalServer.modelName.ifBlank { "Servidor local" }
            } else {
                model?.displayName ?: "Modelo"
            }
            InferenceService.start(appContext, "Generando: $titleName", "Inferencia 100% local")
            if (watchCommand != null) {
                watchBridge.sendStatus("thinking", titleName)
            }

            val sb = StringBuilder()
            var lastStreamedWatchLen = 0
            val onTok: (String) -> Unit = { token ->
                sb.append(token)
                val current = sb.toString()
                _uiState.update { st ->
                    st.copy(
                        messages = st.messages.map { m ->
                            if (m.id == assistantId) m.copy(text = current) else m
                        }
                    )
                }
                if (watchCommand != null) {
                    val cleanNow = stripThinkBlocks(current)
                    if (cleanNow.length > lastStreamedWatchLen) {
                        val delta = cleanNow.substring(lastStreamedWatchLen)
                        lastStreamedWatchLen = cleanNow.length
                        watchBridge.sendStreamChunk(watchCommand.id, delta)
                    }
                }
            }

            val res = if (useExt) {
                val chatMsgs = mutableListOf<Pair<String, String>>()
                val sysPrompt = if (s.enableThinking) {
                    "Eres un asistente útil, directo y preciso. Piensa y razona siempre en español dentro de las etiquetas <think>...</think> y responde también en español."
                } else {
                    "Eres un asistente útil, directo y preciso. Responde siempre en el mismo idioma que el usuario."
                }
                chatMsgs.add("system" to sysPrompt)
                priorMessages.takeLast(8).forEach { m ->
                    val cleaned = stripThinkBlocks(m.text)
                    if (cleaned.isNotBlank()) {
                        chatMsgs.add((if (m.isUser) "user" else "assistant") to cleaned)
                    }
                }
                chatMsgs.add("user" to trimmed)
                LocalServerClient.streamChat(
                    rawBaseUrl = s.externalServerUrl,
                    messages = chatMsgs,
                    maxTokens = s.maxTokens,
                    temperature = s.temperature,
                    topP = s.topP,
                    topK = s.topK,
                    minP = s.minP,
                    repeatPenalty = s.repeatPenalty,
                    onToken = onTok
                )
            } else {
                val prompt = buildFormattedConversationPrompt(model!!, priorMessages, trimmed, s.enableThinking)
                val cb = object : TokenStreamCallback {
                    override fun onToken(token: String) = onTok(token)
                }
                NativeEngine.generate(
                    prompt = prompt,
                    maxTokens = s.maxTokens,
                    temp = s.temperature,
                    topP = s.topP,
                    topK = s.topK,
                    minP = s.minP,
                    repeatPenalty = s.repeatPenalty,
                    clearHistory = true,
                    tokenCb = cb
                )
            }

            if (useExt) {
                InferenceService.finish(appContext)
            } else {
                InferenceService.start(
                    appContext,
                    "Modelo cargado: ${model!!.displayName}",
                    "Listo · PSS ${res.memory.pssMb} MB · DMA ${res.memory.dmaBufMb} MB",
                    holdWakeLock = false
                )
            }

            val meta = if (res.ok) {
                val statusTag = if (res.cancelled) "Detenido" else (if (useExt) "OK (Termux/Shell)" else "OK")
                val preStr = if (res.prefillTps > 0.0) " · Prefill ${String.format("%.1f", res.prefillTps)} tok/s" else ""
                "$statusTag · TTFT ${String.format("%.0f", res.ttftMs)} ms$preStr · Decode ${String.format("%.1f", res.decodeTps)} tok/s (${res.genTokens} tok)"
            } else {
                "Error: ${res.error}"
            }

            val finalRawText = if (sb.isNotEmpty()) sb.toString() else res.text
            val cleanAnswer = stripThinkBlocks(finalRawText)

            _uiState.update { st ->
                st.copy(
                    isGenerating = false,
                    errorBanner = if (res.ok) null else res.error,
                    statusBanner = meta,
                    messages = st.messages.map { m ->
                        if (m.id == assistantId) {
                            m.copy(
                                text = finalRawText,
                                meta = meta
                            )
                        } else m
                    }
                )
            }

            if (res.ok && !res.cancelled && cleanAnswer.isNotBlank()) {
                if (watchCommand != null) {
                    val replyMode = watchCommand.replyMode.ifBlank { s.watchReplyMode }.uppercase()
                    val wantsText = replyMode == "TEXT" || replyMode == "BOTH"
                    val wantsAudio = replyMode == "AUDIO" || replyMode == "BOTH"
                    watchBridge.sendFinalResponse(
                        id = watchCommand.id,
                        question = trimmed,
                        answer = cleanAnswer,
                        tokPerSec = res.decodeTps,
                        sendWatchNotification = wantsText
                    )
                    if (wantsAudio) {
                        watchBridge.sendStatus("speaking", titleName)
                        val btTarget = s.watchDeviceName.ifBlank { s.watchDeviceAddress }.ifBlank { null }
                        voiceManager.speak(
                            rawText = cleanAnswer,
                            messageId = assistantId,
                            routeToBluetoothSco = s.watchRouteAudioSco,
                            preferredBtDevice = btTarget,
                            onDone = { watchBridge.sendStatus("idle", titleName) }
                        )
                    } else {
                        watchBridge.sendStatus("idle", titleName)
                    }
                } else if (s.voiceAutoSpeak) {
                    voiceManager.speak(
                        rawText = cleanAnswer,
                        messageId = assistantId,
                        routeToBluetoothSco = false
                    )
                }
            } else if (watchCommand != null) {
                watchBridge.sendStatus("idle", titleName)
            }
        }
    }

    private fun stripThinkBlocks(text: String): String {
        val noClosed = text.replace(Regex("(?s)<think>.*?</think>"), "")
        val idx = noClosed.indexOf("<think>")
        return (if (idx >= 0) noClosed.substring(0, idx) else noClosed).trim()
    }

    fun translateThinkingToSpanish(messageId: Long, rawThinking: String) {
        val trimmed = rawThinking.trim()
        if (trimmed.isEmpty()) return
        val s = _uiState.value.settings
        val useExt = s.useExternalServer
        val model = _uiState.value.loadedModel
        if (!useExt && model == null) return
        if (_uiState.value.isGenerating || _uiState.value.isBenchmarking) return

        _uiState.update { st ->
            st.copy(
                isGenerating = true,
                statusBanner = "Traduciendo razonamiento <think> al español (100% local)...",
                messages = st.messages.map { m ->
                    if (m.id == messageId) m.copy(isTranslatingThinking = true) else m
                }
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            val sysMsg = "Eres un traductor técnico preciso. Traduce fielmente al español natural el texto de razonamiento que te entregue el usuario. Devuelve únicamente la traducción en español, sin comentarios ni etiquetas <think>."
            val userMsg = "Traduce al español:\n\n$trimmed"
            val sb = StringBuilder()

            val res = if (useExt) {
                LocalServerClient.streamChat(
                    rawBaseUrl = s.externalServerUrl,
                    messages = listOf("system" to sysMsg, "user" to userMsg),
                    maxTokens = (trimmed.length / 2 + 128).coerceIn(192, 1024),
                    temperature = 0.2f,
                    topP = 0.9f,
                    topK = 40,
                    minP = 0.05f,
                    repeatPenalty = 1.05f,
                    onToken = { tok -> sb.append(tok) }
                )
            } else {
                val baseFormatted = NativeEngine.applyChatTemplate(
                    listOf("system" to sysMsg, "user" to userMsg),
                    addAssistant = true
                ).ifBlank {
                    "<|im_start|>system\n$sysMsg<|im_end|>\n<|im_start|>user\n$userMsg<|im_end|>\n<|im_start|>assistant\n"
                }
                val usesQwenThinking = model != null &&
                    (model.architecture.contains("qwen3", ignoreCase = true) ||
                        model.architecture.contains("qwen4", ignoreCase = true)) &&
                    !model.fileName.contains("Instruct-2507", ignoreCase = true)
                val finalPrompt = if (usesQwenThinking && !baseFormatted.endsWith("<think>\n</think>\n")) {
                    "$baseFormatted<think>\n</think>\n"
                } else baseFormatted

                NativeEngine.generate(
                    prompt = finalPrompt,
                    maxTokens = (trimmed.length / 2 + 128).coerceIn(192, 1024),
                    temp = 0.2f,
                    topP = 0.9f,
                    topK = 40,
                    minP = 0.05f,
                    repeatPenalty = 1.05f,
                    clearHistory = true,
                    tokenCb = object : TokenStreamCallback {
                        override fun onToken(token: String) {
                            sb.append(token)
                        }
                    }
                )
            }

            val translated = stripThinkBlocks(if (sb.isNotEmpty()) sb.toString() else res.text).trim()
            _uiState.update { st ->
                st.copy(
                    isGenerating = false,
                    statusBanner = if (res.ok && translated.isNotBlank()) "Pensamiento traducido al español localmente." else "No se pudo traducir el pensamiento.",
                    messages = st.messages.map { m ->
                        if (m.id == messageId) {
                            m.copy(
                                isTranslatingThinking = false,
                                translatedThinking = if (res.ok && translated.isNotBlank()) translated else m.translatedThinking
                            )
                        } else m
                    }
                )
            }
        }
    }

    private fun buildFormattedConversationPrompt(
        model: ModelEntry,
        history: List<ChatMessage>,
        latestUserText: String,
        enableThinking: Boolean
    ): String {
        val pairs = mutableListOf<Pair<String, String>>()
        val sysPrompt = if (enableThinking) {
            "Eres un asistente útil, directo y preciso. Piensa y razona siempre en español dentro de <think>...</think> y responde también en español."
        } else {
            "Eres un asistente útil, directo y preciso. Responde siempre en el mismo idioma que el usuario."
        }
        pairs.add("system" to sysPrompt)
        history.takeLast(8).forEach { m ->
            val cleaned = stripThinkBlocks(m.text)
            if (cleaned.isNotBlank()) {
                pairs.add((if (m.isUser) "user" else "assistant") to cleaned)
            }
        }
        pairs.add("user" to latestUserText)

        val formatted = NativeEngine.applyChatTemplate(pairs, addAssistant = true)
        if (formatted.isNotBlank()) {
            val usesQwenThinking = (model.architecture.contains("qwen3", ignoreCase = true) ||
                model.architecture.contains("qwen4", ignoreCase = true)) &&
                !model.fileName.contains("Instruct-2507", ignoreCase = true)
            return if (!enableThinking && usesQwenThinking && !formatted.endsWith("<think>\n</think>\n")) {
                "$formatted<think>\n</think>\n"
            } else {
                formatted
            }
        }
        // Fallback ChatML
        val sb = StringBuilder()
        pairs.forEach { (r, c) -> sb.append("<|im_start|>").append(r).append("\n").append(c).append("<|im_end|>\n") }
        sb.append("<|im_start|>assistant\n")
        return sb.toString()
    }

    fun runHardwareProbeOnly() {
        if (_uiState.value.isBenchmarking || _uiState.value.isGenerating) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isBenchmarking = true, statusBanner = "Ejecutando sonda de Hexagon v75, OpenCL y UFS O_DIRECT...") }
            val scratch = File(appContext.cacheDir, "ufs_probe_128m.bin").absolutePath
            val probe = NativeEngine.runHardwareProbe(scratch, 128)
            _uiState.update {
                it.copy(
                    isBenchmarking = false,
                    hardwareProbe = probe,
                    statusBanner = "Sonda completada · Hexagon=${probe.hexagon.unsignedPdOk} · UFS SeqRead=${String.format("%.0f", probe.ufs.seqReadMbs)} MB/s"
                )
            }
        }
    }

    fun runFullBenchmarkSuite() {
        val model = _uiState.value.loadedModel
        val loadInfo = _uiState.value.loadInfo
        if (model == null || loadInfo == null) {
            _uiState.update { it.copy(errorBanner = "Carga primero un modelo para ejecutar la suite de pruebas del LLM.") }
            return
        }
        if (_uiState.value.isBenchmarking || _uiState.value.isGenerating) return

        viewModelScope.launch(Dispatchers.IO) {
            InferenceService.start(appContext, "Suite de Pruebas", model.displayName)
            _uiState.update { it.copy(isBenchmarking = true, errorBanner = null) }
            runCatching {
                BenchmarkRunner.runFullSuite(
                    context = appContext,
                    model = model,
                    loadInfo = loadInfo,
                    settings = _uiState.value.settings,
                    onStatus = { msg -> _uiState.update { it.copy(statusBanner = msg) } }
                )
            }.onSuccess { report ->
                val history = BenchmarkStore.loadAll(appContext)
                _uiState.update {
                    it.copy(
                        isBenchmarking = false,
                        hardwareProbe = report.hardwareProbe,
                        activeReport = report,
                        benchmarkHistory = history,
                        statusBanner = "Suite guardada: Prefill ${String.format("%.1f", report.prefillRows.lastOrNull()?.tps?.median ?: 0.0)} tok/s · Decode ${String.format("%.1f", report.decodeTps?.median ?: 0.0)} tok/s"
                    )
                }
            }.onFailure { t ->
                _uiState.update {
                    it.copy(
                        isBenchmarking = false,
                        errorBanner = "Error en suite de pruebas: ${t.message}"
                    )
                }
            }
            InferenceService.finish(appContext)
        }
    }

    fun selectReport(report: BenchmarkReport) {
        _uiState.update { it.copy(activeReport = report) }
    }
}

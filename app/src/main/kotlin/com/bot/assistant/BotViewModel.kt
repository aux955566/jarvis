package com.bot.assistant

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.bot.assistant.core.ai.AssistantRequest
import com.bot.assistant.core.domain.agent.AgentKind
import com.bot.assistant.core.domain.agent.AgentTrigger
import com.bot.assistant.core.domain.agent.LlmCompleter
import com.bot.assistant.core.domain.agent.MainAgent
import com.bot.assistant.core.domain.agent.ScreenAgent
import com.bot.assistant.core.domain.agent.ScreenSafetyPolicy
import com.bot.assistant.core.domain.agent.StepResult
import com.bot.assistant.core.domain.agent.StepStatus
import com.bot.assistant.core.domain.agent.SubAgent
import com.bot.assistant.platform.android.JarvisAccessibilityService
import com.bot.assistant.core.ai.HuggingFaceModelManager
import com.bot.assistant.core.ai.JarvisPersonality
import com.bot.assistant.core.ai.LlamaCppNative
import com.bot.assistant.core.ai.LlmTurn
import com.bot.assistant.core.ai.LocalLLMManager
import com.bot.assistant.core.ai.LocalModelConfig
import com.bot.assistant.core.ai.OnlineAiConfig
import com.bot.assistant.core.ai.StructuredActionParser
import com.bot.assistant.core.domain.ActionProposal
import com.bot.assistant.core.domain.ActionType
import com.bot.assistant.core.domain.AppLanguage
import com.bot.assistant.core.domain.ApprovalGrant
import com.bot.assistant.core.domain.AssistantNetworkMode
import com.bot.assistant.core.domain.AssistantResult
import com.bot.assistant.core.domain.AuditEvent
import com.bot.assistant.core.domain.ChatMessage
import com.bot.assistant.core.domain.CommandRouter
import com.bot.assistant.core.domain.ConversationEvent
import com.bot.assistant.core.domain.ConversationSummary
import com.bot.assistant.core.domain.MessageSender
import com.bot.assistant.core.domain.NoteItem
import com.bot.assistant.core.domain.OfflineUtilities
import com.bot.assistant.core.domain.OnlineAiProvider
import com.bot.assistant.core.domain.OperationMode
import com.bot.assistant.core.domain.OutputMode
import com.bot.assistant.core.domain.ReminderItem
import com.bot.assistant.core.domain.RiskLevel
import com.bot.assistant.core.domain.RouteValidationResult
import com.bot.assistant.core.domain.TimerItem
import com.bot.assistant.core.domain.UserSettings
import com.bot.assistant.core.security.ActionRateLimiter
import com.bot.assistant.core.security.ApprovalEngine
import com.bot.assistant.core.security.ApprovalPolicy
import com.bot.assistant.core.security.ParameterHasher
import com.bot.assistant.core.security.PolicyDecision
import com.bot.assistant.core.security.PromptInjectionGuard
import com.bot.assistant.core.voice.DuplicateCommandGuard
import com.bot.assistant.core.voice.SpeechResult
import com.bot.assistant.core.voice.VoiceDiagnosticsSnapshot
import com.bot.assistant.core.voice.VoiceForegroundService
import com.bot.assistant.core.voice.WhisperModelDownloader
import com.bot.assistant.feature.assistant.AssistantUiState
import com.bot.assistant.feature.hud.AssistantVisualState
import com.bot.assistant.feature.settings.HfDownloadUiState
import com.bot.assistant.feature.settings.HfPresetUi
import com.bot.assistant.feature.settings.ModelUiSummary
import com.bot.assistant.feature.settings.PermissionItemUi
import com.bot.assistant.feature.settings.SelfTestItemUi
import com.bot.assistant.feature.settings.TtsVoiceOption
import com.bot.assistant.platform.android.ActionExecution
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
class BotViewModel(private val container: AppContainer) : ViewModel() {

    val settings: StateFlow<UserSettings> = container.settingsRepository.observeSettings()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserSettings())

    private val _activeConversationId = MutableStateFlow(ChatMessage.DEFAULT_CONVERSATION_ID)
    val activeConversationId: StateFlow<String> = _activeConversationId.asStateFlow()

    val conversations: StateFlow<List<ConversationSummary>> = container.historyRepository.observeConversations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val messages: StateFlow<List<ChatMessage>> = _activeConversationId
        .flatMapLatest { convId -> container.historyRepository.observeMessagesForConversation(convId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val auditEvents: StateFlow<List<AuditEvent>> = container.auditRepository.observeEvents()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val reminders: StateFlow<List<ReminderItem>> = container.taskRepository.observeReminders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val timers: StateFlow<List<TimerItem>> = container.taskRepository.observeTimers()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val notes: StateFlow<List<NoteItem>> = container.taskRepository.observeNotes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _assistantState = MutableStateFlow(AssistantUiState(appName = JarvisPersonality.ASSISTANT_NAME))
    val assistantState: StateFlow<AssistantUiState> = _assistantState.asStateFlow()

    private val _llmSummary = MutableStateFlow(
        ModelUiSummary(name = null, sizeText = "0 B", statusDetail = container.localLLMManager.state.statusDetail)
    )
    val llmSummary: StateFlow<ModelUiSummary> = _llmSummary.asStateFlow()

    private val _whisperSummary = MutableStateFlow(
        ModelUiSummary(name = null, sizeText = "0 B", statusDetail = container.speechRecognitionManager.whisperState.statusDetail)
    )
    val whisperSummary: StateFlow<ModelUiSummary> = _whisperSummary.asStateFlow()

    private val _androidOfflineVoices = MutableStateFlow<List<TtsVoiceOption>>(emptyList())
    val androidOfflineVoices: StateFlow<List<TtsVoiceOption>> = _androidOfflineVoices.asStateFlow()

    private val _ttsStatusText = MutableStateFlow("Local Piper/HF neural TTS ready + verified offline Android voices.")
    val ttsStatusText: StateFlow<String> = _ttsStatusText.asStateFlow()

    private val _sherpaTtsLabel = MutableStateFlow(container.textToSpeechManager.loadedSherpaVoiceLabel)
    val sherpaTtsLabel: StateFlow<String> = _sherpaTtsLabel.asStateFlow()

    private val _sttStatusText = MutableStateFlow(container.speechRecognitionManager.statusSummary())
    val sttStatusText: StateFlow<String> = _sttStatusText.asStateFlow()

    private val _wakeWordStatusText = MutableStateFlow(container.wakeWordManager.availabilityDetail())
    val wakeWordStatusText: StateFlow<String> = _wakeWordStatusText.asStateFlow()

    private val _ramWarningText = MutableStateFlow("Checking device RAM…")
    val ramWarningText: StateFlow<String> = _ramWarningText.asStateFlow()

    private val _ramStatusText = MutableStateFlow("Checking…")
    val ramStatusText: StateFlow<String> = _ramStatusText.asStateFlow()

    private val _micPermissionGranted = MutableStateFlow(false)
    val micPermissionGranted: StateFlow<Boolean> = _micPermissionGranted.asStateFlow()

    private val requestedPermissions = mutableSetOf<String>()
    private val _permissions = MutableStateFlow<List<PermissionItemUi>>(emptyList())
    val permissions: StateFlow<List<PermissionItemUi>> = _permissions.asStateFlow()

    private val _internetAvailable = MutableStateFlow(false)
    val internetAvailable: StateFlow<Boolean> = _internetAvailable.asStateFlow()

    private val _selfTestResults = MutableStateFlow<List<SelfTestItemUi>>(emptyList())
    val selfTestResults: StateFlow<List<SelfTestItemUi>> = _selfTestResults.asStateFlow()

    private val _selfTestBusy = MutableStateFlow(false)
    val selfTestBusy: StateFlow<Boolean> = _selfTestBusy.asStateFlow()

    val hfPresets: List<HfPresetUi> = HuggingFaceModelManager.PRESETS.map {
        HfPresetUi(
            id = it.id,
            title = it.title,
            sizeLabel = it.approxSizeLabel,
            minRamLabel = it.minRamLabel,
            description = it.description
        )
    }

    private val _hfDownloadState = MutableStateFlow(HfDownloadUiState())
    val hfDownloadState: StateFlow<HfDownloadUiState> = _hfDownloadState.asStateFlow()

    val foregroundServiceRunning: StateFlow<Boolean> = VoiceForegroundService.isServiceRunning

    private val consumedProposalIds = mutableSetOf<String>()
    private val duplicateGuard = DuplicateCommandGuard(windowMs = 2_500L)
    private val pipelineStages = ArrayDeque<String>()
    private val _voiceDiagnostics = MutableStateFlow(VoiceDiagnosticsSnapshot())
    val voiceDiagnostics: StateFlow<VoiceDiagnosticsSnapshot> = _voiceDiagnostics.asStateFlow()

    private var inactivityJob: Job? = null
    private val actionRateLimiter = ActionRateLimiter()
    private val activeTimerJobs = mutableListOf<Job>()
    private var listeningJob: Job? = null
    private var llmJob: Job? = null
    private var agentJob: Job? = null
    private var hfDownloadJob: Job? = null
    private var whisperDownloadJob: Job? = null

    private var knownGgufPath: String? = null
    private var knownWhisperPath: String? = null
    private var startupAutoLoadDone = false

    private fun logPipelineStage(stage: String, detail: String, errorNote: String? = null) {
        val ts = java.time.LocalTime.now().toString().take(8)
        synchronized(pipelineStages) {
            pipelineStages.addFirst("[$ts] $stage: $detail")
            while (pipelineStages.size > 14) pipelineStages.removeLast()
        }
        refreshVoiceDiagnostics(errorOverride = errorNote)
    }

    fun refreshVoiceDiagnostics(errorOverride: String? = null, qwenMs: Long? = null, ttsMs: Long? = null) {
        val am = container.appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val inputDev = runCatching {
            am?.getDevices(AudioManager.GET_DEVICES_INPUTS)
                ?.firstOrNull { it.type != AudioDeviceInfo.TYPE_TELEPHONY }
                ?.productName?.toString()?.ifBlank { "Built-in Microphone" }
                ?: "Built-in Microphone"
        }.getOrDefault("Default Microphone")
        val outputDev = runCatching {
            am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?.productName?.toString()?.ifBlank { "Built-in Speaker" }
                ?: "Built-in Speaker"
        }.getOrDefault("Default Speaker")

        val w = container.speechRecognitionManager.whisperState
        val micGrantedNow = container.audioCaptureManager.hasRecordAudioPermission()
        val langCap = if (!w.isModelLoaded) "" else if (w.isMultilingual) " (Multilingual)" else " (English-only)"
        val logsCopy = synchronized(pipelineStages) { pipelineStages.toList() }
        val prev = _voiceDiagnostics.value

        _voiceDiagnostics.value = prev.copy(
            micStatus = if (container.audioCaptureManager.activeOwner() != null) "ACTIVE (${container.audioCaptureManager.activeOwner()})" else if (micGrantedNow) "READY (16kHz Mono)" else "PERMISSION MISSING",
            micPermission = if (micGrantedNow) "GRANTED" else "DENIED",
            whisperStatus = if (w.isModelLoaded) "LOADED: ${w.modelName}$langCap" else if (w.isNativeReady) "READY (NO .bin)" else "JNI UNAVAILABLE",
            whisperInferenceStatus = if (_assistantState.value.visualState == AssistantVisualState.TRANSCRIBING) "RUNNING" else "IDLE",
            whisperLatencyMs = w.lastInferenceMs,
            detectedLanguage = w.lastDetectedLanguage,
            lastRawTranscript = w.lastRawTranscript,
            lastCleanedTranscript = w.lastCleanedTranscript,
            qwenStatus = if (container.localLLMService.isReady()) "LOADED: ${container.localLLMService.state.modelName}" else "NOT LOADED",
            qwenLatencyMs = qwenMs ?: prev.qwenLatencyMs,
            ttsStatus = container.textToSpeechManager.loadedSherpaVoiceLabel,
            ttsLatencyMs = ttsMs ?: prev.ttsLatencyMs,
            inputDevice = inputDev,
            outputDevice = outputDev,
            lastErrorOrRecovery = errorOverride ?: prev.lastErrorOrRecovery,
            pipelineLog = logsCopy
        )
    }

    init {
        VoiceForegroundService.onWakeWordCallback = { handleWakeWordDetected() }
        container.textToSpeechManager.onSpeechFinished = {
            container.conversationManager.onSpeechOutputFinished(container.clock.now())
            _assistantState.update {
                it.copy(
                    isSpeaking = false,
                    isSpeechPaused = false,
                    visualState = if (it.pendingProposal != null) AssistantVisualState.APPROVAL_REQUIRED else AssistantVisualState.IDLE
                )
            }
        }

        viewModelScope.launch {
            container.historyRepository.createConversation(ChatMessage.DEFAULT_CONVERSATION_ID, "General Chat")
            container.assistantEngine.initialize()
            rescanStoredModels(autoLoad = true)
            refreshDiagnostics()
            logPipelineStage("INIT", "Voice pipeline ready (OFFLINE-first)")
        }

        viewModelScope.launch {
            settings.collect { s ->
                container.textToSpeechManager.preferSherpaTts = s.preferSherpaTts
                container.textToSpeechManager.selectedAndroidVoiceName = s.selectedAndroidTtsVoiceName
                container.textToSpeechManager.speechRate = s.ttsSpeechRate
                container.textToSpeechManager.volume = s.ttsVolume
                if (!s.savedPiperTtsDir.isNullOrBlank()) {
                    container.textToSpeechManager.setCustomPiperDir(s.savedPiperTtsDir)
                }
                if (!s.savedGgufModelPath.isNullOrBlank()) knownGgufPath = s.savedGgufModelPath
                if (!s.savedWhisperModelPath.isNullOrBlank()) knownWhisperPath = s.savedWhisperModelPath
                _assistantState.update {
                    it.copy(
                        reduceMotion = s.reduceMotion,
                        ttsEnabled = s.ttsEnabled,
                        outputMode = s.outputMode,
                        cloudEnabled = s.networkMode != AssistantNetworkMode.OFFLINE,
                        languageLabel = s.language.displayLabel,
                        operationMode = s.operationMode,
                        networkMode = s.networkMode,
                        networkModeLabel = s.networkMode.displayLabel
                    )
                }
                refreshModelSummaries(s)
            }
        }
        viewModelScope.launch {
            conversations.collect { list ->
                val active = list.firstOrNull { it.id == _activeConversationId.value }
                _assistantState.update {
                    it.copy(
                        conversations = list,
                        activeConversationId = _activeConversationId.value,
                        activeConversationTitle = active?.title ?: "General Chat"
                    )
                }
            }
        }
        viewModelScope.launch {
            messages.collect { msgs ->
                if (settings.value.historyEnabled || msgs.isNotEmpty()) {
                    _assistantState.update { it.copy(messages = msgs) }
                }
            }
        }
        viewModelScope.launch {
            VoiceForegroundService.isServiceRunning.collect { running ->
                _assistantState.update { it.copy(foregroundServiceRunning = running, wakeWordEnabled = running) }
            }
        }
    }

    fun refreshPermissions(activity: Activity? = null) {
        _micPermissionGranted.value = container.audioCaptureManager.hasRecordAudioPermission()
        _permissions.value = container.permissionService.inspectAll(activity, requestedPermissions)
    }

    fun markPermissionRequested(permission: String, activity: Activity? = null) {
        requestedPermissions.add(permission)
        refreshPermissions(activity)
    }

    fun openAppSettings() {
        runCatching { container.appContext.startActivity(container.permissionService.openAppSettingsIntent()) }
    }

    fun openBatterySettings() {
        runCatching { container.appContext.startActivity(container.permissionService.openBatterySettingsIntent()) }
    }

    fun refreshDiagnostics() {
        refreshPermissions()
        refreshVoiceDiagnostics()
        _internetAvailable.value = container.actionBoundary.isInternetAvailable()
        _sttStatusText.value = container.speechRecognitionManager.statusSummary()
        _wakeWordStatusText.value = container.wakeWordManager.availabilityDetail()
        _sherpaTtsLabel.value = container.textToSpeechManager.loadedSherpaVoiceLabel
        val ramMb = container.getDeviceTotalRamMb()
        _ramStatusText.value = if (ramMb > 0) "${ramMb} MB" else "Unknown"
        _ramWarningText.value = container.localLLMManager.inspectRamAdequacy(ramMb)
        _assistantState.update { it.copy(deviceLocked = container.isDeviceLocked()) }
        refreshModelSummaries(settings.value)
    }

    private fun findStoredModel(subDir: String, ext: String): File? {
        val dir = File(container.appContext.filesDir, subDir)
        if (!dir.exists() || !dir.isDirectory) return null
        return dir.listFiles()
            ?.filter { it.isFile && it.length() > 0L && it.name.endsWith(ext, ignoreCase = true) }
            ?.maxByOrNull { it.lastModified() }
    }

    fun rescanStoredModels(autoLoad: Boolean = false) {
        viewModelScope.launch {
            val foundGguf = withContext(Dispatchers.IO) { findStoredModel("models/llm", ".gguf") }
            if (foundGguf != null) {
                knownGgufPath = foundGguf.absolutePath
                container.settingsRepository.setSavedGgufModelPath(foundGguf.absolutePath)
                if (autoLoad && !startupAutoLoadDone && !container.localLLMService.isReady()) {
                    loadGgufFile(foundGguf.absolutePath)
                }
            }
            val foundWhisper = withContext(Dispatchers.IO) { findStoredModel("models/whisper", ".bin") }
            if (foundWhisper != null) {
                knownWhisperPath = foundWhisper.absolutePath
                container.settingsRepository.setSavedWhisperModelPath(foundWhisper.absolutePath)
                if (autoLoad && !startupAutoLoadDone && !container.speechRecognitionManager.isWhisperReady()) {
                    container.speechRecognitionManager.loadWhisperModel(foundWhisper.absolutePath)
                }
            }
            val savedTtsDir = settings.value.savedPiperTtsDir
            if (!savedTtsDir.isNullOrBlank()) {
                container.textToSpeechManager.setCustomPiperDir(savedTtsDir)
            }
            startupAutoLoadDone = true
            refreshModelSummaries(settings.value)
        }
    }

    private fun refreshModelSummaries(currentSettings: UserSettings = settings.value) {
        val llm = container.localLLMManager.state
        val ggufFile = (knownGgufPath ?: currentSettings.savedGgufModelPath)
            ?.let { File(it) }
            ?.takeIf { it.exists() && it.length() > 0L }
            ?: findStoredModel("models/llm", ".gguf")?.also { knownGgufPath = it.absolutePath }

        val llmBadge = when {
            llm.isModelLoaded -> "LOADED"
            ggufFile != null && (llm.statusDetail.contains("fail", true) || llm.statusDetail.contains("not a valid", true)) -> "LOAD ERROR"
            ggufFile != null -> "UPLOADED"
            else -> "NOT UPLOADED"
        }
        val llmDetail = when {
            llm.isModelLoaded -> llm.statusDetail
            ggufFile != null && (llm.statusDetail.contains("fail", true) || llm.statusDetail.contains("not a valid", true)) -> llm.statusDetail
            ggufFile != null -> "Model file uploaded in app storage (${ggufFile.name}). Tap 'Load Model' to activate."
            else -> llm.statusDetail
        }
        val prevLlm = _llmSummary.value
        _llmSummary.value = ModelUiSummary(
            name = llm.modelName ?: ggufFile?.name ?: prevLlm.name,
            sizeText = LocalLLMManager.formatBytes(if (llm.modelFileSizeBytes > 0) llm.modelFileSizeBytes else ggufFile?.length() ?: 0L),
            hasFile = ggufFile != null,
            isLoaded = llm.isModelLoaded,
            isBusy = prevLlm.isBusy,
            badgeText = if (prevLlm.isBusy) prevLlm.badgeText else llmBadge,
            copyProgress = if (prevLlm.isBusy) prevLlm.copyProgress else null,
            statusDetail = if (prevLlm.isBusy) prevLlm.statusDetail else llmDetail
        )

        val w = container.speechRecognitionManager.whisperState
        val wFile = (knownWhisperPath ?: currentSettings.savedWhisperModelPath)
            ?.let { File(it) }
            ?.takeIf { it.exists() && it.length() > 0L }
            ?: findStoredModel("models/whisper", ".bin")?.also { knownWhisperPath = it.absolutePath }

        val wBadge = when {
            w.isModelLoaded -> "LOADED"
            wFile != null -> "UPLOADED"
            else -> "FALLBACK"
        }
        val prevW = _whisperSummary.value
        _whisperSummary.value = ModelUiSummary(
            name = w.modelName ?: wFile?.name ?: prevW.name,
            sizeText = LocalLLMManager.formatBytes(if (w.modelSizeBytes > 0) w.modelSizeBytes else wFile?.length() ?: 0L),
            hasFile = wFile != null,
            isLoaded = w.isModelLoaded,
            isBusy = prevW.isBusy,
            badgeText = if (prevW.isBusy) prevW.badgeText else wBadge,
            copyProgress = if (prevW.isBusy) prevW.copyProgress else null,
            statusDetail = if (prevW.isBusy) prevW.statusDetail else if (w.isModelLoaded) w.statusDetail else if (wFile != null) "Uploaded ${wFile.name}. Ready to load." else w.statusDetail
        )

        val onlineReady = isOnlineAiConfigured(currentSettings) && container.actionBoundary.isInternetAvailable()
        val llmChip = when {
            llm.isModelLoaded -> "LLM: ON"
            ggufFile != null && llmBadge == "LOAD ERROR" -> "LLM: ERR"
            ggufFile != null -> "LLM: FILE"
            onlineReady && currentSettings.networkMode != AssistantNetworkMode.OFFLINE -> "LLM: CLOUD"
            else -> "LLM: OFF"
        }
        val sttChip = when {
            w.isModelLoaded -> "STT: WHISPER"
            container.audioCaptureManager.hasRecordAudioPermission() -> "STT: READY"
            else -> "STT: MIC?"
        }
        val ttsChip = if (currentSettings.preferSherpaTts) "TTS: PIPER" else "TTS: ANDROID"
        val activeEngine = when {
            currentSettings.networkMode == AssistantNetworkMode.ONLINE && onlineReady ->
                if (currentSettings.onlineProvider == OnlineAiProvider.GEMINI) "Gemini" else "Online AI"
            llm.isModelLoaded -> "llama.cpp"
            currentSettings.networkMode == AssistantNetworkMode.HYBRID && onlineReady -> "Hybrid AI"
            else -> "Rule+Chat"
        }
        _assistantState.update {
            it.copy(
                activeEngineLabel = activeEngine,
                llmHealthBadge = llmChip,
                sttHealthBadge = sttChip,
                ttsHealthBadge = ttsChip,
                networkMode = currentSettings.networkMode,
                networkModeLabel = currentSettings.networkMode.displayLabel
            )
        }
    }

    // --- GGUF Import / Load / Unload / Remove ---

    fun importGgufFromUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                container.appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            _llmSummary.update {
                it.copy(
                    isBusy = true,
                    badgeText = "COPYING",
                    copyProgress = 0f,
                    statusDetail = "Preparing .gguf import…"
                )
            }
            val result = copyUriToPrivateFile(uri, "models/llm", "local_model.gguf") { copied, total ->
                val pct = if (total > 0L) (copied.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                val progressText = if (total > 0L) {
                    "Copying: ${LocalLLMManager.formatBytes(copied)} / ${LocalLLMManager.formatBytes(total)}"
                } else {
                    "Copying: ${LocalLLMManager.formatBytes(copied)}…"
                }
                _llmSummary.update {
                    it.copy(
                        isBusy = true,
                        badgeText = if (pct != null) "COPYING ${(pct * 100).toInt()}%" else "COPYING",
                        copyProgress = pct,
                        statusDetail = progressText
                    )
                }
            }
            result.fold(
                onSuccess = { dest ->
                    knownGgufPath = dest.absolutePath
                    container.settingsRepository.setSavedGgufModelPath(dest.absolutePath)
                    _llmSummary.update {
                        it.copy(
                            name = dest.name,
                            sizeText = LocalLLMManager.formatBytes(dest.length()),
                            hasFile = true,
                            isBusy = true,
                            badgeText = "LOADING",
                            copyProgress = null,
                            statusDetail = "Uploaded ${dest.name}. Loading into llama.cpp…"
                        )
                    }
                    loadGgufFile(dest.absolutePath)
                },
                onFailure = { err ->
                    _llmSummary.update {
                        it.copy(
                            isBusy = false,
                            badgeText = "COPY ERROR",
                            copyProgress = null,
                            statusDetail = "Import failed: ${err.message ?: err.javaClass.simpleName}"
                        )
                    }
                }
            )
        }
    }

    private suspend fun loadGgufFile(path: String) {
        val ctxTokens = settings.value.llmContextTokens
        val file = File(path)
        _llmSummary.update {
            it.copy(
                name = file.name,
                sizeText = LocalLLMManager.formatBytes(file.length()),
                hasFile = file.exists(),
                isBusy = true,
                badgeText = "LOADING",
                copyProgress = null,
                statusDetail = "Loading ${file.name} into llama.cpp (ctx=$ctxTokens)…"
            )
        }
        val status = try {
            withContext(Dispatchers.IO) {
                container.localLLMManager.initialize(
                    LocalModelConfig(modelPath = path, maxContextTokens = ctxTokens)
                )
            }
        } finally {
            _llmSummary.update { it.copy(isBusy = false, copyProgress = null) }
        }
        _assistantState.update {
            it.copy(statusMessage = if (status is com.bot.assistant.core.ai.EngineStatus.Ready) "Local GGUF LLM Loaded" else "Model uploaded • Check status")
        }
        refreshModelSummaries(settings.value)
    }

    fun toggleLoadGguf() {
        viewModelScope.launch {
            if (container.localLLMManager.isReady()) {
                container.localLLMManager.close()
                refreshModelSummaries(settings.value)
            } else {
                val saved = knownGgufPath
                    ?: settings.value.savedGgufModelPath
                    ?: findStoredModel("models/llm", ".gguf")?.absolutePath
                    ?: return@launch
                knownGgufPath = saved
                loadGgufFile(saved)
            }
        }
    }

    fun removeGguf() {
        viewModelScope.launch {
            container.localLLMManager.close()
            val dir = File(container.appContext.filesDir, "models/llm")
            withContext(Dispatchers.IO) {
                (knownGgufPath ?: settings.value.savedGgufModelPath)?.let { runCatching { File(it).delete() } }
                dir.listFiles()?.forEach { runCatching { it.delete() } }
            }
            knownGgufPath = null
            container.settingsRepository.setSavedGgufModelPath(null)
            refreshModelSummaries(settings.value)
        }
    }

    fun setLlmContextTokens(tokens: Int) {
        viewModelScope.launch { container.settingsRepository.setLlmContextTokens(tokens) }
    }

    // --- Whisper GGML Import / Unload / Remove ---

    fun importWhisperFromUri(uri: Uri) {
        viewModelScope.launch {
            _whisperSummary.update { it.copy(isBusy = true, badgeText = "COPYING", copyProgress = 0f, statusDetail = "Copying Whisper GGML .bin…") }
            val result = copyUriToPrivateFile(uri, "models/whisper", "ggml-whisper.bin") { copied, total ->
                val pct = if (total > 0L) (copied.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                _whisperSummary.update {
                    it.copy(
                        isBusy = true,
                        badgeText = if (pct != null) "COPYING ${(pct * 100).toInt()}%" else "COPYING",
                        copyProgress = pct
                    )
                }
            }
            result.fold(
                onSuccess = { dest ->
                    knownWhisperPath = dest.absolutePath
                    container.settingsRepository.setSavedWhisperModelPath(dest.absolutePath)
                    container.speechRecognitionManager.loadWhisperModel(dest.absolutePath)
                    _whisperSummary.update { it.copy(isBusy = false, copyProgress = null) }
                    refreshDiagnostics()
                },
                onFailure = { err ->
                    _whisperSummary.update {
                        it.copy(
                            isBusy = false,
                            badgeText = "COPY ERROR",
                            copyProgress = null,
                            statusDetail = "Whisper import failed: ${err.message ?: err.javaClass.simpleName}"
                        )
                    }
                }
            )
        }
    }

    fun unloadWhisper() {
        viewModelScope.launch {
            container.speechRecognitionManager.unloadWhisperModel()
            refreshDiagnostics()
        }
    }

    fun removeWhisper() {
        viewModelScope.launch {
            container.speechRecognitionManager.unloadWhisperModel()
            withContext(Dispatchers.IO) {
                (knownWhisperPath ?: settings.value.savedWhisperModelPath)?.let { runCatching { File(it).delete() } }
                File(container.appContext.filesDir, "models/whisper").listFiles()?.forEach { runCatching { it.delete() } }
            }
            knownWhisperPath = null
            container.settingsRepository.setSavedWhisperModelPath(null)
            refreshDiagnostics()
        }
    }

    fun downloadWhisperPreset(presetId: String) {
        val preset = WhisperModelDownloader.PRESETS.firstOrNull { it.id == presetId } ?: return
        if (whisperDownloadJob?.isActive == true) return
        if (!container.actionBoundary.isInternetAvailable()) {
            _whisperSummary.update {
                it.copy(
                    isBusy = false,
                    badgeText = "NO INTERNET",
                    statusDetail = "Internet connection nahi mila. Wi-Fi/Data ON karke dubara download karein."
                )
            }
            return
        }
        whisperDownloadJob = viewModelScope.launch {
            _whisperSummary.update {
                it.copy(
                    isBusy = true,
                    badgeText = "DOWNLOADING",
                    copyProgress = 0f,
                    statusDetail = "Connecting to Hugging Face for ${preset.title}…"
                )
            }
            val targetDir = File(container.appContext.filesDir, "models/whisper")
            val result = WhisperModelDownloader.downloadWhisperModel(preset, targetDir) { downloaded, total ->
                val pct = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                val progressText = if (total > 0L) {
                    "Downloading ${preset.fileName}: ${LocalLLMManager.formatBytes(downloaded)} / ${LocalLLMManager.formatBytes(total)}"
                } else {
                    "Downloading ${preset.fileName}: ${LocalLLMManager.formatBytes(downloaded)}…"
                }
                _whisperSummary.update {
                    it.copy(
                        isBusy = true,
                        badgeText = if (pct != null) "DOWNLOADING ${(pct * 100).toInt()}%" else "DOWNLOADING",
                        copyProgress = pct,
                        statusDetail = progressText
                    )
                }
            }
            result.fold(
                onSuccess = { dest ->
                    knownWhisperPath = dest.absolutePath
                    container.settingsRepository.setSavedWhisperModelPath(dest.absolutePath)
                    val loaded = container.speechRecognitionManager.loadWhisperModel(dest.absolutePath)
                    _whisperSummary.update { it.copy(isBusy = false, copyProgress = null) }
                    _assistantState.update {
                        it.copy(
                            voiceErrorMessage = if (loaded) "" else it.voiceErrorMessage,
                            statusMessage = if (loaded) "Whisper offline STT ready (${dest.name})" else "Whisper download OK • load check needed"
                        )
                    }
                    refreshDiagnostics()
                },
                onFailure = { err ->
                    _whisperSummary.update {
                        it.copy(
                            isBusy = false,
                            badgeText = "DOWNLOAD ERROR",
                            copyProgress = null,
                            statusDetail = "Whisper download failed: ${err.message ?: err.javaClass.simpleName}"
                        )
                    }
                }
            )
        }
    }

    fun cancelWhisperDownload() {
        WhisperModelDownloader.cancelDownload()
        whisperDownloadJob?.cancel()
        whisperDownloadJob = null
        _whisperSummary.update {
            it.copy(
                isBusy = false,
                badgeText = "CANCELLED",
                copyProgress = null,
                statusDetail = "Whisper download cancelled."
            )
        }
    }

    private suspend fun copyUriToPrivateFile(
        uri: Uri,
        subDir: String,
        fallbackName: String,
        onProgress: (copied: Long, total: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = container.appContext.contentResolver
            var totalBytes = -1L
            val displayName = resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) totalBytes = c.getLong(sizeIdx)
                    c.getString(0)
                } else null
            }?.let { PromptInjectionGuard.sanitizeFileName(it, fallbackName) } ?: fallbackName
            val requiredExt = fallbackName.substringAfterLast('.', "")
            val safeFileName = if (requiredExt.isNotBlank() && !displayName.endsWith(".$requiredExt", ignoreCase = true)) {
                "$displayName.$requiredExt"
            } else {
                displayName
            }

            val dir = File(container.appContext.filesDir, subDir).apply { mkdirs() }
            if (totalBytes > 0L && dir.usableSpace < totalBytes + 32L * 1024L * 1024L) {
                error("Not enough storage (${LocalLLMManager.formatBytes(dir.usableSpace)} free, need ${LocalLLMManager.formatBytes(totalBytes)}).")
            }
            val dest = File(dir, safeFileName)
            val tmp = File(dir, "$safeFileName.part")
            if (tmp.exists()) tmp.delete()

            val input = resolver.openInputStream(uri)
                ?: error("Cannot read selected file stream from Android picker.")
            input.use { inStream ->
                FileOutputStream(tmp).use { outStream ->
                    val buf = ByteArray(128 * 1024)
                    var copied = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = inStream.read(buf)
                        if (n <= 0) break
                        outStream.write(buf, 0, n)
                        copied += n
                        if (copied - lastReport >= 4L * 1024L * 1024L) {
                            lastReport = copied
                            onProgress(copied, totalBytes)
                        }
                    }
                    onProgress(copied, totalBytes)
                }
            }
            if (tmp.length() == 0L) {
                tmp.delete()
                error("Copied file is empty (0 bytes).")
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            dest
        }
    }

    // --- Voice / Wake Word ---

    private fun handleWakeWordDetected() {
        val now = container.clock.now()
        container.conversationManager.setWakeWordEnabled(true, now)
        if (container.conversationManager.onWakeWordDetected(now) is ConversationEvent.WakeWordResponse) {
            viewModelScope.launch {
                logPipelineStage("WAKE", "Keyword 'Hey JARVIS' detected")
                recordMessageIfEnabled(MessageSender.ASSISTANT, JarvisPersonality.WAKE_WORD_REPLY, settings.value.historyEnabled)
                if (shouldSpeakReply(settings.value)) {
                    speakText(JarvisPersonality.WAKE_WORD_REPLY, containsPrivateData = false)
                    // Wait for TTS greeting to finish (max 1.8s) + 180ms acoustic settle so mic does NOT record JARVIS's own voice!
                    var waited = 0L
                    while (_assistantState.value.isSpeaking && waited < 1_800L) {
                        delay(80L)
                        waited += 80L
                    }
                    delay(180L)
                }
                startVoiceListeningInternal()
            }
        }
    }

    fun onMicPermissionResult(granted: Boolean) {
        _micPermissionGranted.value = granted
        if (granted) startVoiceListeningInternal()
        else {
            viewModelScope.launch {
                recordMessageIfEnabled(MessageSender.SYSTEM, "Mic permission denied. Aap typing se offline commands use kar sakte hain.", settings.value.historyEnabled)
                _assistantState.update { it.copy(visualState = AssistantVisualState.IDLE, statusMessage = "Mic denied • Typing active") }
            }
        }
    }

    fun onMicButtonPressed() {
        if (_assistantState.value.isSpeaking) stopSpeaking()
        llmJob?.cancel()
        container.localLLMManager.stopGeneration()
        container.conversationManager.onManualMicButtonPressed(container.clock.now())
        startVoiceListeningInternal()
    }

    private fun startVoiceListeningInternal() {
        val currentSettings = settings.value
        val hasInternet = container.actionBoundary.isInternetAvailable()
        val whisperReady = container.speechRecognitionManager.isWhisperReady()

        // Manual Voice Mode with local Whisper: start recording until user explicitly presses Stop!
        if (currentSettings.operationMode == OperationMode.MANUAL && whisperReady && currentSettings.networkMode != AssistantNetworkMode.ONLINE) {
            if (container.speechRecognitionManager.isManualWhisperRecording()) {
                // User pressed Stop — transition to TRANSCRIBING -> Local LLM!
                listeningJob?.cancel()
                _assistantState.update {
                    it.copy(
                        isListening = false,
                        manualRecordingActive = false,
                        visualState = AssistantVisualState.TRANSCRIBING,
                        statusMessage = "Transcribing audio (whisper.cpp)…"
                    )
                }
                listeningJob = viewModelScope.launch {
                    val result = container.speechRecognitionManager.stopManualWhisperAndTranscribe(currentSettings.language.tag)
                    handleSpeechResult(result, currentSettings)
                }
                return
            }

            listeningJob?.cancel()
            val started = container.speechRecognitionManager.startManualWhisperRecording()
            if (!started) {
                _assistantState.update {
                    it.copy(
                        isListening = false,
                        manualRecordingActive = false,
                        visualState = AssistantVisualState.ERROR,
                        voiceErrorMessage = "Microphone capture start nahi ho paya. Permission aur mic check karein.",
                        statusMessage = "Mic error"
                    )
                }
                return
            }
            _assistantState.update {
                it.copy(
                    isListening = true,
                    manualRecordingActive = true,
                    voiceErrorMessage = "",
                    visualState = AssistantVisualState.LISTENING,
                    statusMessage = "Recording… Stop dabakar transcribe karein",
                    deviceLocked = container.isDeviceLocked()
                )
            }
            return
        }

        // Automatic VAD listening (or Android recognizer fallback)
        listeningJob?.cancel()
        val allowOnlineStt = currentSettings.networkMode != AssistantNetworkMode.OFFLINE && hasInternet
        val preferOnlineFirst = currentSettings.networkMode == AssistantNetworkMode.ONLINE && hasInternet
        _assistantState.update {
            it.copy(
                isListening = true,
                manualRecordingActive = false,
                voiceErrorMessage = "",
                visualState = AssistantVisualState.LISTENING,
                statusMessage = if (preferOnlineFirst) "Listening (online)…" else "Listening (${currentSettings.networkMode.displayLabel})…",
                deviceLocked = container.isDeviceLocked()
            )
        }
        restartInactivityTimer()
        listeningJob = viewModelScope.launch {
            val result = container.speechRecognitionManager.listenOnce(
                languageTag = currentSettings.language.tag,
                allowOnlineFallback = allowOnlineStt,
                preferOnlineFirst = preferOnlineFirst
            )
            handleSpeechResult(result, currentSettings)
        }
    }

    private fun handleSpeechResult(result: SpeechResult, currentSettings: UserSettings) {
        when (result) {
            is SpeechResult.Text -> {
                if (duplicateGuard.isDuplicate(result.value)) {
                    logPipelineStage("DEDUP", "Ignored duplicate command: '${result.value}'")
                    _assistantState.update { it.copy(isListening = false, manualRecordingActive = false, visualState = AssistantVisualState.IDLE) }
                    return
                }
                logPipelineStage("STT", "Recognized: '${result.value}' (${container.speechRecognitionManager.whisperState.lastInferenceMs}ms)")
                _assistantState.update { it.copy(isListening = false, manualRecordingActive = false, voiceErrorMessage = "", lastTranscript = result.value) }
                handleUtterance(result.value, confidence = 0.0f, isFromSpeech = true)
            }
            is SpeechResult.TextWithConfidence -> {
                if (duplicateGuard.isDuplicate(result.value)) {
                    logPipelineStage("DEDUP", "Ignored duplicate command: '${result.value}'")
                    _assistantState.update { it.copy(isListening = false, manualRecordingActive = false, visualState = AssistantVisualState.IDLE) }
                    return
                }
                logPipelineStage("STT", "Recognized: '${result.value}' (${container.speechRecognitionManager.whisperState.lastInferenceMs}ms, lang=${container.speechRecognitionManager.whisperState.lastDetectedLanguage})")
                _assistantState.update { it.copy(isListening = false, manualRecordingActive = false, voiceErrorMessage = "", lastTranscript = result.value) }
                handleUtterance(result.value, confidence = result.confidence, isFromSpeech = true)
            }
            is SpeechResult.NoMatch -> {
                logPipelineStage("VAD/STT", "No speech matched / silence filtered")
                _assistantState.update { it.copy(isListening = false, manualRecordingActive = false, voiceErrorMessage = "", visualState = AssistantVisualState.IDLE, statusMessage = "Kuch sunai nahi diya • Ready") }
            }
            is SpeechResult.Unavailable -> {
                logPipelineStage("STT ERR", result.reason, errorNote = result.reason)
                viewModelScope.launch { recordMessageIfEnabled(MessageSender.SYSTEM, result.reason, currentSettings.historyEnabled) }
                _assistantState.update {
                    it.copy(
                        isListening = false,
                        manualRecordingActive = false,
                        visualState = AssistantVisualState.OFFLINE_MODEL_MISSING,
                        voiceErrorMessage = result.reason,
                        statusMessage = "Voice input error • Tap Fix"
                    )
                }
            }
        }
        // Automatically resume wake-word standby if user had Wake Word / AUTO mode active
        if ((currentSettings.wakeWordEnabled || currentSettings.operationMode == OperationMode.AUTO) &&
            container.audioCaptureManager.hasRecordAudioPermission()
        ) {
            if (!VoiceForegroundService.isServiceRunning.value) {
                VoiceForegroundService.start(container.appContext)
            } else {
                viewModelScope.launch { VoiceForegroundService.resumeWakeWordIfRunning() }
            }
        }
    }

    fun stopListening() {
        val currentSettings = settings.value
        // If user is finishing a manual Whisper recording, transcribe instead of throwing audio away!
        if (container.speechRecognitionManager.isManualWhisperRecording()) {
            listeningJob?.cancel()
            _assistantState.update {
                it.copy(
                    isListening = false,
                    manualRecordingActive = false,
                    visualState = AssistantVisualState.TRANSCRIBING,
                    statusMessage = "Transcribing audio (whisper.cpp)…"
                )
            }
            listeningJob = viewModelScope.launch {
                val result = container.speechRecognitionManager.stopManualWhisperAndTranscribe(currentSettings.language.tag)
                handleSpeechResult(result, currentSettings)
            }
            return
        }

        listeningJob?.cancel()
        inactivityJob?.cancel()
        llmJob?.cancel()
        if (agentJob?.isActive == true) stopAgent()
        container.localLLMService.stopGeneration()
        container.speechRecognitionManager.cancelActiveRecognition()
        viewModelScope.launch { container.audioCaptureManager.stop() }
        if (VoiceForegroundService.isServiceRunning.value) VoiceForegroundService.stop(container.appContext)
        container.conversationManager.onStopListeningPressed(container.clock.now())
        _assistantState.update {
            it.copy(
                isListening = false,
                manualRecordingActive = false,
                visualState = AssistantVisualState.IDLE,
                statusMessage = JarvisPersonality.STOP_LISTENING_REPLY
            )
        }
    }

    fun toggleWakeWordService(enable: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setWakeWordEnabled(enable)
            if (enable) {
                if (!container.audioCaptureManager.hasRecordAudioPermission()) {
                    _wakeWordStatusText.value = "Grant RECORD_AUDIO permission first."
                    return@launch
                }
                container.conversationManager.setWakeWordEnabled(true, container.clock.now())
                VoiceForegroundService.start(container.appContext)
            } else {
                container.conversationManager.setWakeWordEnabled(false, container.clock.now())
                VoiceForegroundService.stop(container.appContext)
            }
            _wakeWordStatusText.value = container.wakeWordManager.availabilityDetail()
        }
    }

    private fun restartInactivityTimer() {
        inactivityJob?.cancel()
        inactivityJob = viewModelScope.launch {
            delay(container.conversationManager.inactivityTimeout.toMillis())
            if (container.conversationManager.checkInactivityTimeout(container.clock.now()) is ConversationEvent.ReturnedToIdleByTimeout) {
                container.speechRecognitionManager.cancelActiveRecognition()
                _assistantState.update {
                    it.copy(
                        isListening = false,
                        manualRecordingActive = false,
                        pendingProposal = null,
                        pendingProposalDigest = "",
                        approvalBusy = false,
                        approvalError = null,
                        visualState = AssistantVisualState.IDLE,
                        statusMessage = "Idle (timeout)"
                    )
                }
            }
        }
    }

    // --- Command / Local LLM Brain Flow ---

    fun onInputChange(value: String) = _assistantState.update { it.copy(inputText = value) }

    fun submitCommand(overrideText: String? = null) {
        val text = (overrideText ?: _assistantState.value.inputText).trim()
        if (text.isEmpty()) return
        if (overrideText == null) _assistantState.update { it.copy(inputText = "") }
        handleUtterance(text, confidence = 1.0f, isFromSpeech = false)
    }

    private fun handleUtterance(text: String, confidence: Float, isFromSpeech: Boolean) {
        val now = container.clock.now()
        container.conversationManager.setDeviceLocked(container.isDeviceLocked())

        val lowerClean = text.trim().lowercase()
        if (lowerClean == "switch to text mode" || lowerClean == "text mode" || lowerClean == "text mode on" || lowerClean == "text mode mein jao") {
            stopListening()
            stopSpeaking()
            setOutputMode(OutputMode.TEXT_ONLY)
            closeVoiceModal()
            logPipelineStage("MODE", "Switched to TEXT_ONLY mode")
            viewModelScope.launch {
                recordMessageIfEnabled(MessageSender.ASSISTANT, "Text mode active hai. Ab main sirf text mein jawab doonga.", settings.value.historyEnabled)
            }
            return
        }

        if (agentJob?.isActive == true) {
            if (AgentTrigger.isStopCommand(text)) stopAgent()
            else _assistantState.update { it.copy(statusMessage = "Agent kaam kar raha hai. 'ruk jao' boliye ya STOP dabaiye.") }
            return
        }
        if (lowerClean == "phone control on" || lowerClean == "phone control chalu karo") {
            openPhoneControlSettings()
            return
        }

        when (val convEvent = container.conversationManager.onUserUtterance(text, confidence, isFromSpeech, now)) {
            is ConversationEvent.StopListening -> {
                stopListening()
                viewModelScope.launch {
                    recordMessageIfEnabled(MessageSender.USER, text, settings.value.historyEnabled)
                    recordMessageIfEnabled(MessageSender.ASSISTANT, JarvisPersonality.STOP_LISTENING_REPLY, settings.value.historyEnabled)
                }
            }
            is ConversationEvent.CancelActiveAction -> {
                val pending = _assistantState.value.pendingProposal
                if (pending != null) cancelProposal(pending.id) else stopListening()
            }
            is ConversationEvent.ConfirmedPendingAction -> {
                val pending = _assistantState.value.pendingProposal ?: return
                if (isFromSpeech) {
                    when (val outcome = ApprovalEngine.evaluateSpokenConfirmation(pending, text, confidence, now, false)) {
                        is ApprovalEngine.SpeechApprovalOutcome.Approved -> approveProposal(pending.id, false)
                        is ApprovalEngine.SpeechApprovalOutcome.Cancelled -> cancelProposal(pending.id)
                        is ApprovalEngine.SpeechApprovalOutcome.Rejected -> _assistantState.update { it.copy(approvalError = outcome.reason) }
                    }
                } else approveProposal(pending.id, false)
            }
            is ConversationEvent.RejectUncertainConfirmation -> {
                viewModelScope.launch { recordMessageIfEnabled(MessageSender.SYSTEM, convEvent.reason, settings.value.historyEnabled) }
                _assistantState.update { it.copy(approvalError = convEvent.reason, statusMessage = "Confirmation unclear") }
            }
            is ConversationEvent.ProcessUserText -> processAssistantText(convEvent.text)
            else -> Unit
        }
    }

    private fun shouldSpeakReply(currentSettings: UserSettings): Boolean =
        currentSettings.ttsEnabled && currentSettings.outputMode != OutputMode.TEXT_ONLY

    private fun isOnlineAiConfigured(s: UserSettings): Boolean {
        val isLocalOllama = s.onlineBaseUrl.contains("127.0.0.1") ||
            s.onlineBaseUrl.contains("localhost") ||
            s.onlineBaseUrl.contains("192.168.") ||
            s.onlineBaseUrl.contains("10.")
        return s.onlineApiKey.isNotBlank() || isLocalOllama
    }

    private fun canTryOnline(s: UserSettings): Boolean =
        s.networkMode != AssistantNetworkMode.OFFLINE &&
            isOnlineAiConfigured(s) &&
            container.actionBoundary.isInternetAvailable()

    private fun isLlmDiagnosticQuery(lower: String): Boolean =
        (lower.contains("llm") && (lower.contains("error") || lower.contains("connect") || lower.contains("nahi") ||
            lower.contains("fail") || lower.contains("problem") || lower.contains("issue") ||
            lower.contains("test") || lower.contains("check") || lower.contains("status") || lower.contains("why"))) ||
            lower.contains("model kyun") ||
            lower.contains("self test") ||
            lower.contains("self-test") ||
            lower.contains("run diagnostic")

    private fun processAssistantText(text: String) {
        val currentSettings = settings.value
        val modeLabel = currentSettings.networkMode.displayLabel
        _assistantState.update {
            it.copy(
                visualState = AssistantVisualState.THINKING,
                statusMessage = "Thinking ($modeLabel)…",
                approvalError = null
            )
        }

        viewModelScope.launch {
            recordMessageIfEnabled(MessageSender.USER, text, currentSettings.historyEnabled)

            val lower = text.lowercase()
            if (isLlmDiagnosticQuery(lower)) {
                val diag = buildOfflineLlmDiagnosticItem(runPromptTest = container.localLLMService.isReady())
                val reply = buildString {
                    append("Live LLM Status: [${diag.statusBadge}]\n")
                    append(diag.detail)
                    if (diag.fixHint.isNotBlank()) {
                        append("\n\nKaise fix karein:\n")
                        append(diag.fixHint)
                    }
                }
                _selfTestResults.update { prev ->
                    listOf(diag) + prev.filterNot { it.label == diag.label }
                }
                recordMessageIfEnabled(MessageSender.ASSISTANT, reply, currentSettings.historyEnabled)
                _assistantState.update { it.copy(visualState = AssistantVisualState.IDLE, statusMessage = "LLM check: ${diag.statusBadge}") }
                if (shouldSpeakReply(currentSettings)) speakText(reply, false)
                return@launch
            }

            // Explicit device actions (battery, torch, timer, apps, calls, etc.) go through deterministic CommandRouter.
            // General conversation, questions, greetings & follow-ups ALWAYS go to the Local LLM brain when loaded!
            val engineResult = container.assistantEngine.respond(AssistantRequest(text, currentSettings.language.tag))
            // Critical requests stay on the fast path so the policy engine blocks them.
            val critical = engineResult is AssistantResult.ProposedAction && engineResult.proposal.risk == RiskLevel.CRITICAL
            if (!critical && AgentTrigger.shouldDelegate(text, engineResult is AssistantResult.ProposedAction)) {
                runAgents(AgentTrigger.strip(text), currentSettings)
                return@launch
            }
            if (engineResult is AssistantResult.ProposedAction) {
                handleProposal(engineResult.text, engineResult.proposal, currentSettings)
                return@launch
            }
            if (engineResult is AssistantResult.NeedsInput) {
                recordMessageIfEnabled(MessageSender.SYSTEM, engineResult.prompt, currentSettings.historyEnabled)
                _assistantState.update { it.copy(visualState = AssistantVisualState.IDLE, statusMessage = "Waiting for input") }
                return@launch
            }

            // Route ALL non-device-action utterances through Local LLM (never silently fall back to cloud in OFFLINE mode!)
            val isLiveQuery = JarvisPersonality.isLiveInternetQuery(lower)
            when (currentSettings.networkMode) {
                AssistantNetworkMode.OFFLINE -> {
                    if (container.localLLMService.isReady()) {
                        streamLocalLlm(text, currentSettings)
                    } else if (engineResult is AssistantResult.Message && !isLiveQuery) {
                        // Only basic help/greeting hint when no LLM is loaded yet.
                        recordMessageIfEnabled(MessageSender.ASSISTANT, engineResult.text, currentSettings.historyEnabled)
                        _assistantState.update { it.copy(visualState = AssistantVisualState.OFFLINE_MODEL_MISSING, statusMessage = "No Local LLM loaded") }
                        if (shouldSpeakReply(currentSettings)) speakText(engineResult.text, false)
                    } else {
                        val diag = buildOfflineLlmDiagnosticItem(runPromptTest = false)
                        val honestMsg = buildString {
                            append("Abhi koi Local LLM model loaded nahi hai (OFFLINE mode mein cloud call disabled hai).\n")
                            append("Status: ${diag.detail}")
                            if (diag.fixHint.isNotBlank()) append("\n\nFix: ${diag.fixHint}")
                        }
                        recordMessageIfEnabled(MessageSender.SYSTEM, honestMsg, currentSettings.historyEnabled)
                        _assistantState.update { it.copy(visualState = AssistantVisualState.OFFLINE_MODEL_MISSING, statusMessage = "Load .gguf model in Settings") }
                        if (shouldSpeakReply(currentSettings)) speakText("Abhi koi local LLM model loaded nahi hai. Settings mein model import ya download karein.", false)
                    }
                }
                AssistantNetworkMode.HYBRID -> {
                    when {
                        isLiveQuery && canTryOnline(currentSettings) -> callOnlineAi(text, currentSettings)
                        container.localLLMService.isReady() -> streamLocalLlm(text, currentSettings)
                        canTryOnline(currentSettings) -> callOnlineAi(text, currentSettings)
                        else -> {
                            val honestMsg = "Local LLM loaded nahi hai aur Online AI configured/connected nahi hai. Models & Hybrid AI mein .gguf model download karein ya API key set karein."
                            recordMessageIfEnabled(MessageSender.SYSTEM, honestMsg, currentSettings.historyEnabled)
                            _assistantState.update { it.copy(visualState = AssistantVisualState.OFFLINE_MODEL_MISSING, statusMessage = "No AI model active") }
                        }
                    }
                }
                AssistantNetworkMode.ONLINE -> {
                    when {
                        canTryOnline(currentSettings) -> callOnlineAi(text, currentSettings)
                        container.localLLMService.isReady() -> streamLocalLlm(text, currentSettings)
                        else -> {
                            val honestMsg = "Online AI configured/reachable nahi hai aur Local LLM bhi loaded nahi hai. Settings check karein."
                            recordMessageIfEnabled(MessageSender.SYSTEM, honestMsg, currentSettings.historyEnabled)
                            _assistantState.update { it.copy(visualState = AssistantVisualState.OFFLINE_MODEL_MISSING, statusMessage = "Online & Local unavailable") }
                        }
                    }
                }
            }
        }
    }

    // --- Main agent + sub-agents ---

    fun openPhoneControlSettings() {
        runCatching { container.appContext.startActivity(JarvisAccessibilityService.settingsIntent()) }
    }

    fun stopAgent() {
        agentJob?.cancel()
        container.localLLMService.stopGeneration()
        JarvisAccessibilityService.instance?.hideStopButton()
        _assistantState.update { it.copy(visualState = AssistantVisualState.IDLE, statusMessage = "Agent rok diya") }
    }

    /** Local model first. Screen text leaves the phone only if the user chose ONLINE mode. */
    private fun agentLlm(s: UserSettings) = LlmCompleter { system, user, maxTokens ->
        val useOnline = s.networkMode == AssistantNetworkMode.ONLINE && canTryOnline(s)
        if (useOnline) {
            val res = container.onlineAiEngine.chat(
                config = OnlineAiConfig(
                    provider = s.onlineProvider,
                    apiKey = s.onlineApiKey,
                    baseUrl = s.onlineBaseUrl,
                    modelName = s.onlineModelName
                ),
                systemPrompt = system,
                userMessage = user,
                history = listOf(LlmTurn("user", user)),
                temperature = 0.1f,
                maxTokens = maxTokens
            )
            if (res.ok) res.text else null
        } else {
            container.localLLMManager.complete(system, user, maxTokens)
        }
    }

    private fun runAgents(request: String, currentSettings: UserSettings) {
        val service = JarvisAccessibilityService.instance
        val llm = agentLlm(currentSettings)
        val progress: (String) -> Unit = { line ->
            logPipelineStage("AGENT", line)
            _assistantState.update { it.copy(statusMessage = line.take(80)) }
        }

        val phone = SubAgent { goal, _ -> runPhoneStep(goal, currentSettings) }
        val screen = SubAgent { goal, original ->
            if (service == null) {
                openPhoneControlSettings()
                StepResult(StepStatus.STOPPED, "Phone control OFF hai. Accessibility mein JARVIS ON karke dobara boliye.")
            } else {
                ScreenAgent(llm, service, container.appContext.packageName, onProgress = progress).run(goal, original)
            }
        }
        val answer = SubAgent { goal, original ->
            val text = llm.complete(JarvisPersonality.SYSTEM_PROMPT, "$original\nTask: $goal", currentSettings.llmMaxTokens)
            // Text from the ANSWER agent is only shown, never executed.
            if (text == null || text.startsWith("ACTION:")) StepResult(StepStatus.FAILED, "Jawab nahi bana paaya.")
            else StepResult(StepStatus.DONE, text)
        }

        agentJob = viewModelScope.launch {
            service?.showStopButton { stopAgent() }
            try {
                val main = MainAgent(llm, mapOf(AgentKind.PHONE to phone, AgentKind.SCREEN to screen, AgentKind.ANSWER to answer), progress)
                val report = main.handle(request)
                report.results.forEach { (task, result) ->
                    recordAudit(null, "agent_${task.agent.name.lowercase()}", result.status.name, null, task.goal)
                }
                recordMessageIfEnabled(MessageSender.ASSISTANT, report.summary, currentSettings.historyEnabled)
                val waiting = _assistantState.value.pendingProposal != null
                _assistantState.update {
                    it.copy(
                        visualState = if (waiting) AssistantVisualState.APPROVAL_REQUIRED else AssistantVisualState.IDLE,
                        statusMessage = if (waiting) "Approval needed" else "Agent finished"
                    )
                }
                if (shouldSpeakReply(currentSettings)) speakText(report.summary, false)
            } finally {
                service?.hideStopButton()
            }
        }
    }

    /** PHONE sub-agent: same rule engine, allowlist and approval gate as a single command. */
    private suspend fun runPhoneStep(goal: String, currentSettings: UserSettings): StepResult {
        val result = container.assistantEngine.respond(AssistantRequest(goal, currentSettings.language.tag))
        if (result !is AssistantResult.ProposedAction) return StepResult(StepStatus.NOT_HANDLED, goal)
        // Opening an app inside an agent run the user just asked for needs no extra tap.
        val service = JarvisAccessibilityService.instance
        if (result.proposal.actionType == ActionType.OPEN_APP.wireName && service != null && !service.isLocked()) {
            val pkg = result.proposal.parameters["package_name"].orEmpty()
            val label = result.proposal.parameters["app_label"].orEmpty()
            val resolvedPkg = service.resolvePackage(label)
            if (!ScreenSafetyPolicy.isBlockedPackage(pkg) &&
                !resolvedPkg.isNullOrBlank() &&
                resolvedPkg == pkg &&
                service.openApp(label)
            ) {
                return StepResult(StepStatus.DONE, "$label khul gaya.")
            }
        }
        handleProposal(result.text, result.proposal, currentSettings)
        val state = _assistantState.value
        return when {
            state.pendingProposal != null -> StepResult(StepStatus.NEEDS_APPROVAL, result.proposal.summary)
            state.visualState == AssistantVisualState.ERROR ->
                StepResult(StepStatus.STOPPED, "${result.proposal.summary}: ${state.statusMessage}")
            else -> StepResult(StepStatus.DONE, result.proposal.summary).also { kotlinx.coroutines.delay(900) }
        }
    }

    private fun buildLlmHistoryForPrompt(currentUserText: String, maxTurns: Int): List<LlmTurn> {
        val past = messages.value
            .filter { it.sender == MessageSender.USER || it.sender == MessageSender.ASSISTANT }
            .dropLastWhile { it.sender == MessageSender.USER && it.text == currentUserText }
            .map { LlmTurn(if (it.sender == MessageSender.USER) "user" else "assistant", it.text) }
        val bounded = LocalLLMManager.trimHistory(past, maxTurns)
        return bounded + LlmTurn("user", currentUserText)
    }

    private fun callOnlineAi(userText: String, currentSettings: UserSettings) {
        llmJob?.cancel()
        llmJob = viewModelScope.launch {
            val providerLabel = if (currentSettings.onlineProvider == OnlineAiProvider.GEMINI) "Gemini" else "Online AI"
            _assistantState.update {
                it.copy(
                    visualState = AssistantVisualState.GENERATING,
                    statusMessage = "Contacting $providerLabel…"
                )
            }
            val onlineHistory = buildLlmHistoryForPrompt(userText, currentSettings.maxContextTurns)
            val res = container.onlineAiEngine.chat(
                config = OnlineAiConfig(
                    provider = currentSettings.onlineProvider,
                    apiKey = currentSettings.onlineApiKey,
                    baseUrl = currentSettings.onlineBaseUrl,
                    modelName = currentSettings.onlineModelName
                ),
                systemPrompt = JarvisPersonality.SYSTEM_PROMPT,
                userMessage = userText,
                history = onlineHistory,
                temperature = currentSettings.llmTemperature,
                maxTokens = currentSettings.llmMaxTokens
            )
            if (!res.ok) {
                val errMsg = "$providerLabel error: ${res.errorDetail}"
                recordMessageIfEnabled(MessageSender.SYSTEM, errMsg, currentSettings.historyEnabled)
                _assistantState.update { it.copy(visualState = AssistantVisualState.ERROR, statusMessage = "$providerLabel error") }
                return@launch
            }
            val parsed = StructuredActionParser.parseProposal(res.text, container.idGenerator.newId(), container.clock.now())
            if (parsed is StructuredActionParser.ParseOutcome.Parsed) {
                handleProposal("$providerLabel proposed action (${res.latencyMs}ms):", parsed.proposal, currentSettings)
            } else {
                recordMessageIfEnabled(MessageSender.ASSISTANT, res.text, currentSettings.historyEnabled)
                _assistantState.update { it.copy(visualState = AssistantVisualState.IDLE, statusMessage = "$providerLabel (${res.latencyMs}ms)") }
                if (shouldSpeakReply(currentSettings)) speakText(res.text, false)
            }
        }
    }

    private fun streamLocalLlm(userText: String, currentSettings: UserSettings) {
        // Prevent duplicate overlapping inference on the single loaded llama.cpp context.
        if (llmJob?.isActive == true) {
            container.localLLMService.stopGeneration()
            llmJob?.cancel()
        }
        val convId = _activeConversationId.value
        val history = buildLlmHistoryForPrompt(userText, currentSettings.maxContextTurns)
        llmJob = viewModelScope.launch {
            val startMs = System.currentTimeMillis()
            val buffer = StringBuilder()
            _assistantState.update {
                it.copy(
                    visualState = AssistantVisualState.GENERATING,
                    statusMessage = "Generating (llama.cpp CPU)…"
                )
            }
            val msgId = container.idGenerator.newId()
            try {
                container.localLLMService.generateStream(
                    history = history,
                    maxTokens = currentSettings.llmMaxTokens,
                    temperature = currentSettings.llmTemperature
                ).collect { token ->
                    buffer.append(token)
                    _assistantState.update { st ->
                        val updated = st.messages.filterNot { it.id == msgId } +
                            ChatMessage(msgId, MessageSender.ASSISTANT, buffer.toString(), container.clock.now(), convId)
                        st.copy(messages = updated)
                    }
                }
            } finally {
                container.localLLMService.markGenerationFinished()
            }
            val finalText = buffer.toString().trim()
            val latencyMs = System.currentTimeMillis() - startMs
            if (finalText.isEmpty()) {
                val nativeErr = container.localLLMService.lastError()
                logPipelineStage("QWEN", "Empty output (${latencyMs}ms)", errorNote = nativeErr.ifBlank { "LLM returned empty output" })
                refreshVoiceDiagnostics(qwenMs = latencyMs)
                val diag = buildOfflineLlmDiagnosticItem(runPromptTest = false)
                val assistMsg = buildString {
                    append("Local LLM se koi output nahi mila.")
                    if (nativeErr.isNotBlank()) append("\nError: $nativeErr")
                    append("\nLive LLM Assist [${diag.statusBadge}]: ${diag.detail}")
                    if (diag.fixHint.isNotBlank()) append("\nFix: ${diag.fixHint}")
                }
                _selfTestResults.update { prev -> listOf(diag) + prev.filterNot { it.label == diag.label } }
                recordMessageIfEnabled(MessageSender.SYSTEM, assistMsg, currentSettings.historyEnabled)
                _assistantState.update { it.copy(visualState = AssistantVisualState.ERROR, statusMessage = "Local LLM empty • Check assist") }
                return@launch
            }
            logPipelineStage("QWEN", "Generated ${finalText.length} chars (${latencyMs}ms)")
            refreshVoiceDiagnostics(qwenMs = latencyMs)
            // Check if LLM emitted a structured ACTION proposal -> ALWAYS gate via CommandRouter + ApprovalEngine!
            val parsed = StructuredActionParser.parseProposal(finalText, container.idGenerator.newId(), container.clock.now())
            if (parsed is StructuredActionParser.ParseOutcome.Parsed) {
                handleProposal("Local LLM proposed action (${latencyMs}ms):", parsed.proposal, currentSettings)
            } else {
                recordMessageIfEnabled(MessageSender.ASSISTANT, finalText, currentSettings.historyEnabled)
                _assistantState.update { it.copy(visualState = AssistantVisualState.IDLE, statusMessage = "llama.cpp (${latencyMs}ms)") }
                if (shouldSpeakReply(currentSettings)) speakText(finalText, false)
            }
        }
    }

    private suspend fun handleProposal(assistantText: String, proposal: ActionProposal, currentSettings: UserSettings) {
        val now = container.clock.now()
        val route = CommandRouter.route(proposal, now)
        if (route is RouteValidationResult.Rejected && proposal.risk != RiskLevel.CRITICAL) {
            recordMessageIfEnabled(MessageSender.SYSTEM, route.reason, currentSettings.historyEnabled)
            recordAudit(proposal.id, proposal.actionType, "REJECTED", proposal.risk, route.reason)
            _assistantState.update { it.copy(visualState = AssistantVisualState.ERROR, statusMessage = "Rejected by CommandRouter") }
            return
        }

        val digest = ParameterHasher.digest(proposal)
        recordAudit(proposal.id, proposal.actionType, "PROPOSED", proposal.risk, proposal.summary)

        val effectiveOptIns = effectiveLowRiskOptIns(currentSettings)
        val isLocked = currentSettings.lockScreenProtectionEnabled && container.isDeviceLocked()
        when (val decision = ApprovalEngine.evaluateExecution(proposal, null, now, digest, effectiveOptIns, consumedProposalIds, deviceLocked = isLocked)) {
            is PolicyDecision.Allow -> {
                recordMessageIfEnabled(MessageSender.ASSISTANT, assistantText, currentSettings.historyEnabled)
                executeAuthorizedProposal(proposal, null, currentSettings)
            }
            is PolicyDecision.RequireHumanApproval -> {
                container.conversationManager.setPendingProposal(proposal.id, now)
                recordMessageIfEnabled(MessageSender.ASSISTANT, assistantText, currentSettings.historyEnabled)
                _assistantState.update {
                    it.copy(
                        pendingProposal = proposal, pendingProposalDigest = digest,
                        approvalBusy = false, approvalError = null,
                        visualState = AssistantVisualState.APPROVAL_REQUIRED,
                        statusMessage = "Approval needed (${proposal.risk.name})"
                    )
                }
                restartInactivityTimer()
                if (shouldSpeakReply(currentSettings)) speakText(assistantText, proposal.risk == RiskLevel.HIGH)
            }
            is PolicyDecision.Deny -> {
                recordMessageIfEnabled(MessageSender.SYSTEM, assistantText, currentSettings.historyEnabled)
                recordAudit(proposal.id, proposal.actionType, "BLOCKED", proposal.risk, decision.reason)
                _assistantState.update {
                    it.copy(
                        pendingProposal = if (proposal.risk == RiskLevel.CRITICAL) proposal else null,
                        pendingProposalDigest = digest, approvalError = null,
                        visualState = AssistantVisualState.ERROR, statusMessage = "Action blocked by policy"
                    )
                }
            }
        }
    }

    fun approveProposal(proposalId: String, secondStepConfirmed: Boolean) {
        val proposal = _assistantState.value.pendingProposal ?: return
        if (proposal.id != proposalId) return
        viewModelScope.launch {
            _assistantState.update { it.copy(approvalBusy = true, approvalError = null) }
            val now = container.clock.now()
            val grant = ApprovalPolicy.createGrant(proposal, now, secondStepConfirmed)
            val isLocked = settings.value.lockScreenProtectionEnabled && container.isDeviceLocked()
            when (val decision = ApprovalEngine.evaluateExecution(proposal, grant, now, ParameterHasher.digest(proposal), settings.value.optedInLowRiskActions, consumedProposalIds, deviceLocked = isLocked)) {
                is PolicyDecision.Allow -> {
                    recordAudit(proposal.id, proposal.actionType, "APPROVED", proposal.risk, "Approved digest ${grant.parameterDigest.take(12)}")
                    executeAuthorizedProposal(proposal, grant, settings.value)
                }
                is PolicyDecision.RequireHumanApproval -> _assistantState.update { it.copy(approvalBusy = false, approvalError = decision.reason) }
                is PolicyDecision.Deny -> {
                    recordAudit(proposal.id, proposal.actionType, "DENIED", proposal.risk, decision.reason)
                    _assistantState.update { it.copy(approvalBusy = false, approvalError = decision.reason, visualState = AssistantVisualState.ERROR) }
                }
            }
        }
    }

    fun cancelProposal(proposalId: String) {
        val proposal = _assistantState.value.pendingProposal ?: return
        if (proposal.id != proposalId) return
        viewModelScope.launch {
            consumedProposalIds.add(proposal.id)
            container.conversationManager.setPendingProposal(null, container.clock.now())
            recordAudit(proposal.id, proposal.actionType, "DENIED", proposal.risk, "Cancelled by user.")
            recordMessageIfEnabled(MessageSender.SYSTEM, "Action cancel kar diya hai: '${proposal.summary}'.", settings.value.historyEnabled)
            _assistantState.update { it.copy(pendingProposal = null, pendingProposalDigest = "", approvalBusy = false, approvalError = null, visualState = AssistantVisualState.IDLE, statusMessage = "Cancelled") }
        }
    }

    private suspend fun executeAuthorizedProposal(proposal: ActionProposal, grant: ApprovalGrant?, currentSettings: UserSettings) {
        val now = container.clock.now()
        val isLocked = currentSettings.lockScreenProtectionEnabled && container.isDeviceLocked()
        if (!ApprovalPolicy.mayExecute(proposal, grant, now, ParameterHasher.digest(proposal), effectiveLowRiskOptIns(currentSettings), consumedProposalIds, deviceLocked = isLocked)) {
            recordAudit(proposal.id, proposal.actionType, "FAILED", proposal.risk, "Re-validation failed.")
            return
        }
        if (proposal.risk == RiskLevel.MEDIUM || proposal.risk == RiskLevel.HIGH) {
            val rateErr = actionRateLimiter.checkAndRecord(proposal.risk == RiskLevel.HIGH, now)
            if (rateErr != null) {
                recordAudit(proposal.id, proposal.actionType, "RATE_LIMITED", proposal.risk, rateErr)
                recordMessageIfEnabled(MessageSender.SYSTEM, rateErr, currentSettings.historyEnabled)
                _assistantState.update {
                    it.copy(
                        pendingProposal = null, pendingProposalDigest = "", approvalBusy = false,
                        approvalError = rateErr, visualState = AssistantVisualState.ERROR,
                        statusMessage = "Rate limit reached"
                    )
                }
                return
            }
        }
        consumedProposalIds.add(proposal.id)
        container.conversationManager.setPendingProposal(null, now)

        var ok = true
        fun handle(exec: ActionExecution): String = when (exec) {
            is ActionExecution.Succeeded -> exec.detail
            is ActionExecution.Rejected -> { ok = false; exec.reason }
            is ActionExecution.Failed -> { ok = false; exec.reason }
        }

        val outcome: String = when (ActionType.fromWireName(proposal.actionType)) {
            ActionType.SHOW_TIME -> "Abhi ka samay: ${container.actionBoundary.getFormattedLocalDateTime()}"
            ActionType.SHOW_BATTERY -> {
                val b = container.actionBoundary.getBatteryStatus()
                val temp = if (b.temperatureC > 0) " • ${b.temperatureC}°C" else ""
                "Battery ${b.percentage}% (${if (b.isCharging) "charging ${b.chargingSource}" else "discharging"}$temp • ${b.health})"
            }
            ActionType.SHOW_DEVICE_STATUS -> {
                val r = container.actionBoundary.getDeviceResources()
                "RAM: ${r.availableRamMb} MB free / ${r.totalRamMb} MB • Storage: ${"%.1f".format(r.freeStorageGb)} GB free / ${"%.1f".format(r.totalStorageGb)} GB • ABI: ${r.abi}"
            }
            ActionType.TOGGLE_FLASHLIGHT -> handle(container.actionBoundary.toggleFlashlight(proposal.parameters["enabled"] == "true"))
            ActionType.ADJUST_VOLUME -> handle(container.actionBoundary.adjustVolume(proposal.parameters["direction"] ?: "up"))
            ActionType.MEDIA_CONTROL -> handle(container.actionBoundary.controlMedia(proposal.parameters["command"] ?: "play_pause"))
            ActionType.CALCULATE -> {
                val expr = proposal.parameters["expression"].orEmpty()
                val res = OfflineUtilities.evaluateMath(expr)
                if (res != null) "$expr = $res" else { ok = false; "Invalid math expression." }
            }
            ActionType.CONVERT_UNIT -> {
                val q = proposal.parameters["query"].orEmpty()
                OfflineUtilities.convertUnit(q) ?: run { ok = false; "Unsupported unit conversion." }
            }
            ActionType.START_TIMER -> {
                val secs = (proposal.parameters["duration_seconds"]?.toLongOrNull() ?: 60L).coerceIn(1L, 86_400L)
                val label = proposal.parameters["label"] ?: "${secs}s"
                container.taskRepository.addTimer(TimerItem(container.idGenerator.newId(), label, secs, now, now.plusSeconds(secs)))
                scheduleInAppTimerCountdown(label, secs)
                "$label ka timer start kar diya hai. Complete hone par notification aur voice alert milega."
            }
            ActionType.LIST_TIMERS -> {
                val list = timers.value
                if (list.isEmpty()) "Abhi koi saved timer nahi hai."
                else list.joinToString("\n") { "• ${it.label} (${it.durationSeconds}s)" }
            }
            ActionType.CANCEL_TIMERS -> {
                activeTimerJobs.forEach { it.cancel() }
                activeTimerJobs.clear()
                container.taskRepository.clearTimers()
                "Sabhi in-app timers clear kar diye gaye hain."
            }
            ActionType.SET_ALARM -> handle(
                container.actionBoundary.setAlarm(
                    proposal.parameters["hour"]?.toIntOrNull() ?: 7,
                    proposal.parameters["minute"]?.toIntOrNull() ?: 0,
                    proposal.parameters["label"].orEmpty()
                )
            )
            ActionType.CREATE_REMINDER -> {
                val title = proposal.parameters["title"].orEmpty()
                container.taskRepository.addReminder(ReminderItem(container.idGenerator.newId(), title, "In-app", now))
                "Reminder save kar diya hai: \"$title\"."
            }
            ActionType.LIST_REMINDERS -> {
                val list = reminders.value
                if (list.isEmpty()) "Abhi koi reminder saved nahi hai."
                else list.joinToString("\n") { "• [${if (it.isDone) "x" else " "}] ${it.title}" }
            }
            ActionType.COMPLETE_REMINDER -> {
                val q = proposal.parameters["query"].orEmpty()
                val match = reminders.value.firstOrNull { it.title.contains(q, true) }
                if (match != null) { container.taskRepository.toggleReminderDone(match.id, true); "Reminder completed: '${match.title}'." }
                else { ok = false; "Matching reminder '$q' nahi mila." }
            }
            ActionType.DELETE_REMINDER -> {
                val q = proposal.parameters["query"].orEmpty()
                val match = reminders.value.firstOrNull { it.title.contains(q, true) }
                if (match != null) { container.taskRepository.deleteReminder(match.id); "Reminder deleted: '${match.title}'." }
                else { ok = false; "Matching reminder '$q' nahi mila." }
            }
            ActionType.SAVE_NOTE -> {
                val content = proposal.parameters["content"].orEmpty()
                container.taskRepository.addNote(NoteItem(container.idGenerator.newId(), content, now))
                "Note save kar diya hai. History → Notes dekhein."
            }
            ActionType.LIST_NOTES -> {
                val list = notes.value
                if (list.isEmpty()) "Abhi koi note saved nahi hai."
                else list.joinToString("\n") { "• ${it.content}" }
            }
            ActionType.DELETE_NOTE -> {
                val q = proposal.parameters["query"].orEmpty()
                val match = notes.value.firstOrNull { it.content.contains(q, true) }
                if (match != null) { container.taskRepository.deleteNote(match.id); "Note deleted." }
                else { ok = false; "Matching note '$q' nahi mila." }
            }
            ActionType.LIST_APPS -> {
                val apps = container.actionBoundary.listLaunchableApps().take(30)
                if (apps.isEmpty()) "Koi launchable app nahi mila."
                else "Apps (${apps.size}): " + apps.joinToString(", ") { it.label }
            }
            ActionType.OPEN_APP -> handle(container.actionBoundary.openUserSelectedApp(proposal.parameters["package_name"].orEmpty()))
            ActionType.OPEN_WIFI_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("wifi"))
            ActionType.OPEN_BLUETOOTH_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("bluetooth"))
            ActionType.OPEN_DISPLAY_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("display"))
            ActionType.OPEN_SOUND_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("sound"))
            ActionType.OPEN_AIRPLANE_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("airplane"))
            ActionType.OPEN_LOCATION_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("location"))
            ActionType.OPEN_DND_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("dnd"))
            ActionType.OPEN_TTS_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("tts"))
            ActionType.OPEN_APPS_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("apps"))
            ActionType.OPEN_BATTERY_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("battery"))
            ActionType.OPEN_DATE_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("date"))
            ActionType.OPEN_HOTSPOT_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("hotspot"))
            ActionType.OPEN_STORAGE_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("storage"))
            ActionType.OPEN_BATTERY_SAVER_SETTINGS -> handle(container.actionBoundary.openSettingsPanel("battery_saver"))
            ActionType.COPY_OR_TYPE_TEXT -> handle(container.actionBoundary.copyTextToClipboard(proposal.parameters["text"].orEmpty()))
            ActionType.READ_CLIPBOARD -> handle(container.actionBoundary.readClipboardText())
            ActionType.OPEN_CAMERA -> handle(container.actionBoundary.openCamera())
            ActionType.CREATE_CALENDAR_EVENT -> handle(container.actionBoundary.createCalendarEvent(proposal.parameters["title"].orEmpty()))
            ActionType.WEB_SEARCH -> handle(container.actionBoundary.openWebSearch(proposal.parameters["query"].orEmpty()))
            ActionType.YOUTUBE_SEARCH -> handle(container.actionBoundary.openYouTubeSearch(proposal.parameters["query"].orEmpty()))
            ActionType.OPEN_MAPS_SEARCH -> handle(container.actionBoundary.openMapsSearch(proposal.parameters["query"].orEmpty()))
            ActionType.OPEN_URL -> handle(container.actionBoundary.openUrl(proposal.parameters["url"].orEmpty()))
            ActionType.DRAFT_EMAIL_HANDOFF -> handle(
                container.actionBoundary.openEmailDraft(
                    proposal.parameters["recipient"].orEmpty(),
                    proposal.parameters["subject"].orEmpty(),
                    proposal.parameters["body"].orEmpty()
                )
            )
            ActionType.SHARE_TEXT -> handle(container.actionBoundary.shareText(proposal.parameters["text"].orEmpty()))
            ActionType.DIAL_NUMBER -> handle(container.actionBoundary.openDialer(proposal.parameters["phone_number"].orEmpty()))
            ActionType.CALL_NUMBER -> handle(container.actionBoundary.placeCallOrDial(proposal.parameters["phone_number"].orEmpty()))
            ActionType.DRAFT_MESSAGE_HANDOFF -> handle(container.actionBoundary.openSmsComposer(proposal.parameters["recipient"].orEmpty(), proposal.parameters["message"].orEmpty()))
            ActionType.DRAFT_WHATSAPP_HANDOFF -> handle(container.actionBoundary.openWhatsAppDraft(proposal.parameters["recipient"].orEmpty(), proposal.parameters["message"].orEmpty()))
            ActionType.BLOCKED_CRITICAL, null -> { ok = false; "Execution blocked by allowlist." }
        }

        recordAudit(proposal.id, proposal.actionType, if (ok) "EXECUTED" else "FAILED", proposal.risk, outcome)
        recordMessageIfEnabled(if (ok) MessageSender.ASSISTANT else MessageSender.SYSTEM, outcome, currentSettings.historyEnabled)
        _assistantState.update {
            it.copy(
                pendingProposal = null, pendingProposalDigest = "", approvalBusy = false, approvalError = null,
                visualState = if (ok) AssistantVisualState.IDLE else AssistantVisualState.ERROR,
                statusMessage = if (ok) "Done • ${currentSettings.networkMode.displayLabel} ready" else "Action failed"
            )
        }
        if (ok && shouldSpeakReply(currentSettings)) {
            val isPrivate = proposal.actionType in setOf("create_reminder", "list_notes", "draft_message_handoff", "draft_whatsapp_handoff", "draft_email_handoff")
            speakText(outcome, isPrivate)
        }
    }

    // --- Hugging Face Direct GGUF Downloader ---

    fun downloadHfPreset(presetId: String) {
        val preset = HuggingFaceModelManager.PRESETS.firstOrNull { it.id == presetId } ?: return
        startHfDownload(url = preset.downloadUrl, title = preset.title, preferredFileName = preset.fileName)
    }

    fun downloadHfCustomUrl(url: String) {
        val clean = url.trim()
        if (clean.isEmpty()) return
        val label = clean.substringAfterLast("/").substringBefore("?").ifBlank { "Custom GGUF" }
        startHfDownload(url = clean, title = label, preferredFileName = null)
    }

    private fun startHfDownload(url: String, title: String, preferredFileName: String?) {
        if (hfDownloadJob?.isActive == true) return
        if (!container.actionBoundary.isInternetAvailable()) {
            _hfDownloadState.value = HfDownloadUiState(
                isDownloading = false,
                statusText = "Download error: No active internet connection. Connect Wi-Fi and retry."
            )
            return
        }
        hfDownloadJob = viewModelScope.launch {
            _hfDownloadState.value = HfDownloadUiState(
                isDownloading = true,
                progress = 0f,
                activeTitle = title,
                statusText = "Connecting to Hugging Face for $title…"
            )
            val targetDir = File(container.appContext.filesDir, "models/llm")
            val result = HuggingFaceModelManager.downloadGguf(
                rawUrl = url,
                targetDir = targetDir,
                preferredFileName = preferredFileName
            ) { downloaded, total ->
                val pct = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                val progressText = if (total > 0L) {
                    "Downloading $title: ${LocalLLMManager.formatBytes(downloaded)} / ${LocalLLMManager.formatBytes(total)}"
                } else {
                    "Downloading $title: ${LocalLLMManager.formatBytes(downloaded)}…"
                }
                _hfDownloadState.value = HfDownloadUiState(
                    isDownloading = true,
                    progress = pct,
                    activeTitle = title,
                    statusText = progressText
                )
            }
            result.fold(
                onSuccess = { file ->
                    knownGgufPath = file.absolutePath
                    container.settingsRepository.setSavedGgufModelPath(file.absolutePath)
                    _hfDownloadState.value = HfDownloadUiState(
                        isDownloading = false,
                        progress = 1f,
                        activeTitle = title,
                        statusText = "Downloaded ${file.name} (${LocalLLMManager.formatBytes(file.length())}). Loading into llama.cpp…"
                    )
                    loadGgufFile(file.absolutePath)
                    refreshDiagnostics()
                    val diag = buildOfflineLlmDiagnosticItem(runPromptTest = container.localLLMManager.isReady())
                    _selfTestResults.update { prev -> listOf(diag) + prev.filterNot { it.label == diag.label } }
                    _hfDownloadState.update {
                        it.copy(
                            statusText = if (container.localLLMManager.isReady()) {
                                "Ready: ${file.name} loaded into llama.cpp!"
                            } else {
                                "Downloaded ${file.name}, but load failed: ${diag.detail}"
                            }
                        )
                    }
                },
                onFailure = { err ->
                    _hfDownloadState.value = HfDownloadUiState(
                        isDownloading = false,
                        progress = null,
                        activeTitle = title,
                        statusText = "Download failed: ${err.message ?: err.javaClass.simpleName}"
                    )
                }
            )
        }
    }

    fun cancelHfDownload() {
        HuggingFaceModelManager.cancelDownload()
        hfDownloadJob?.cancel()
        hfDownloadJob = null
        _hfDownloadState.value = HfDownloadUiState(
            isDownloading = false,
            statusText = "Download cancelled."
        )
    }

    // --- Live Self-Tests & Offline LLM Root-Cause Assistant ---

    fun runAllSelfTests() {
        if (_selfTestBusy.value) return
        viewModelScope.launch {
            _selfTestBusy.value = true
            _assistantState.update { it.copy(statusMessage = "Running self-tests…") }
            val results = mutableListOf<SelfTestItemUi>()

            // 1. Local LLM (with deep root-cause Hinglish assist!)
            results += buildOfflineLlmDiagnosticItem(runPromptTest = container.localLLMManager.isReady())

            // 2. Online AI
            results += buildOnlineAiDiagnosticItem(settings.value)

            // 3. Offline TTS (Piper + Android offline voices)
            results += buildTtsDiagnosticItem()

            // 4. STT / Mic
            results += buildSttDiagnosticItem()

            // 5. Wake Word
            results += buildWakeWordDiagnosticItem()

            _selfTestResults.value = results
            _selfTestBusy.value = false
            refreshDiagnostics()
            val passCount = results.count { it.statusBadge.startsWith("PASS") }
            _assistantState.update {
                it.copy(statusMessage = "Self-test done: $passCount/${results.size} PASS")
            }
        }
    }

    private suspend fun buildOfflineLlmDiagnosticItem(runPromptTest: Boolean): SelfTestItemUi {
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val isArm64 = abi.contains("arm64", ignoreCase = true)
        val nativeOk = LlamaCppNative.isLibraryLoaded
        if (!nativeOk) {
            return SelfTestItemUi(
                label = "Local LLM (llama.cpp)",
                statusBadge = "FAIL: JNI",
                detail = "libjarvis_llama_jni.so load nahi hua (device ABI: $abi).",
                fixHint = if (!isArm64) {
                    "Yeh APK arm64-v8a devices ke liye build hai. Aapka phone $abi hai — Online/Hybrid mode ya Rule Engine use karein."
                } else {
                    "App ko reinstall karke dobara open karein ya Logcat check karein."
                }
            )
        }

        val ggufFile = withContext(Dispatchers.IO) {
            (knownGgufPath ?: settings.value.savedGgufModelPath)
                ?.let { File(it) }
                ?.takeIf { it.exists() && it.length() > 0L }
                ?: findStoredModel("models/llm", ".gguf")
        }
        val res = container.actionBoundary.getDeviceResources()

        if (ggufFile == null) {
            return SelfTestItemUi(
                label = "Local LLM (llama.cpp)",
                statusBadge = "WARN: NO FILE",
                detail = "JNI ready (ABI $abi, ${res.availableRamMb} MB RAM free / ${res.totalRamMb} MB), par koi .gguf model uploaded nahi hai.",
                fixHint = "Upar 'Hugging Face Direct GGUF Downloader' se Qwen2.5 0.5B (~398 MB) download karein ya 'Import / Select .gguf' dabayein."
            )
        }

        val magicOk = withContext(Dispatchers.IO) { LocalLLMManager.hasValidGgufMagic(ggufFile) }
        if (!magicOk) {
            return SelfTestItemUi(
                label = "Local LLM (llama.cpp)",
                statusBadge = "FAIL: BAD FILE",
                detail = "'${ggufFile.name}' (${LocalLLMManager.formatBytes(ggufFile.length())}) ka GGUF header invalid hai (file corrupt ya incomplete hai).",
                fixHint = "Is model ko Remove karein aur Hugging Face downloader ya browser se complete .gguf dobara download karein."
            )
        }

        val fileMb = ggufFile.length() / (1024L * 1024L)
        if (!container.localLLMManager.isReady()) {
            val nativeErr = runCatching { LlamaCppNative.nativeGetLastError() }.getOrDefault("")
            val stateErr = container.localLLMManager.state.statusDetail
            val rootCause = nativeErr.ifBlank { stateErr }
            val ramTip = if (res.availableRamMb < fileMb + 450L) {
                "Free RAM kam lag rahi hai (${res.availableRamMb} MB free, model ${fileMb} MB). Background apps band karein, context 1024 try karein, ya Qwen2.5 0.5B (~398 MB) use karein."
            } else {
                "'Load Model' button dabayein. Agar phir bhi fail ho to context 2048 se 1024 karke retry karein ya model format (Q4_K_M GGUF) verify karein."
            }
            return SelfTestItemUi(
                label = "Local LLM (llama.cpp)",
                statusBadge = if (rootCause.contains("fail", true) || rootCause.contains("error", true) || nativeErr.isNotBlank()) "FAIL: LOAD" else "WARN: UNLOADED",
                detail = "File OK: ${ggufFile.name} (${fileMb} MB) • ABI $abi • Free RAM ${res.availableRamMb} MB. ${rootCause.take(180)}",
                fixHint = ramTip
            )
        }

        if (!runPromptTest) {
            return SelfTestItemUi(
                label = "Local LLM (llama.cpp)",
                statusBadge = "PASS: LOADED",
                detail = "Loaded: ${ggufFile.name} (${fileMb} MB, ctx=${settings.value.llmContextTokens}, RAM free ${res.availableRamMb} MB).",
                fixHint = ""
            )
        }

        val startMs = System.currentTimeMillis()
        val testReply = withContext(Dispatchers.IO) {
            runCatching {
                container.localLLMManager.respond(AssistantRequest("Reply with only: OK", "en-IN"))
            }.getOrNull()
        }
        val latencyMs = System.currentTimeMillis() - startMs
        return when (testReply) {
            is AssistantResult.Message -> SelfTestItemUi(
                label = "Local LLM (llama.cpp)",
                statusBadge = "PASS (${latencyMs}ms)",
                detail = "Prompt OK on ${ggufFile.name}: \"${testReply.text.take(60)}\" • RAM free ${res.availableRamMb} MB."
            )
            else -> SelfTestItemUi(
                label = "Local LLM (llama.cpp)",
                statusBadge = "FAIL: OUTPUT",
                detail = "Model loaded hai par prompt response empty aaya (${latencyMs}ms). Error: ${runCatching { LlamaCppNative.nativeGetLastError() }.getOrDefault("none")}",
                fixHint = "Model ko Unload karke context 1024/2048 par dobara Load karein. Low RAM phones ke liye Qwen2.5 0.5B Q4_K_M best hai."
            )
        }
    }

    private suspend fun buildOnlineAiDiagnosticItem(currentSettings: UserSettings): SelfTestItemUi {
        val internetOk = container.actionBoundary.isInternetAvailable()
        _internetAvailable.value = internetOk
        if (currentSettings.networkMode == AssistantNetworkMode.OFFLINE) {
            return SelfTestItemUi(
                label = "Online AI (Hybrid)",
                statusBadge = "SKIP: OFFLINE",
                detail = "Network mode abhi OFFLINE hai — zero internet calls.",
                fixHint = "Online/Hybrid test karne ke liye upar HYBRID ya ONLINE select karein."
            )
        }
        if (!internetOk) {
            return SelfTestItemUi(
                label = "Online AI (Hybrid)",
                statusBadge = "WARN: NO NET",
                detail = "Internet connection nahi mila (Airplane mode ya Wi-Fi/Data off).",
                fixHint = "Wi-Fi/Mobile Data ON karein ya Offline local .gguf model use karein."
            )
        }
        if (!isOnlineAiConfigured(currentSettings)) {
            return SelfTestItemUi(
                label = "Online AI (Hybrid)",
                statusBadge = "WARN: NO KEY",
                detail = "${currentSettings.onlineProvider.displayLabel} ke liye API key set nahi hai.",
                fixHint = "Gemini/OpenAI/Groq API key enter karke 'Save Online AI Config' dabayein (ya local Ollama URL use karein)."
            )
        }
        val res = container.onlineAiEngine.chat(
            config = OnlineAiConfig(
                provider = currentSettings.onlineProvider,
                apiKey = currentSettings.onlineApiKey,
                baseUrl = currentSettings.onlineBaseUrl,
                modelName = currentSettings.onlineModelName
            ),
            systemPrompt = "Reply with only one word: OK",
            userMessage = "ping",
            timeoutMs = 12_000
        )
        return if (res.ok) {
            SelfTestItemUi(
                label = "Online AI (${currentSettings.onlineModelName})",
                statusBadge = "PASS (${res.latencyMs}ms)",
                detail = "Response: \"${res.text.take(40)}\""
            )
        } else {
            SelfTestItemUi(
                label = "Online AI (${currentSettings.onlineModelName})",
                statusBadge = "FAIL: HTTP",
                detail = "${res.errorDetail} (${res.latencyMs}ms)",
                fixHint = "API key, Base URL aur Model Name verify karein (e.g. gemini-2.5-flash ya gpt-4o-mini)."
            )
        }
    }

    private suspend fun buildTtsDiagnosticItem(): SelfTestItemUi {
        val voices = container.textToSpeechManager.listVerifiedOfflineVoices()
        _androidOfflineVoices.value = voices.map { TtsVoiceOption(it.name, it.localeTag) }
        val sherpaOk = container.textToSpeechManager.isLanguageAvailable(settings.value.language.tag)
        val badge = when {
            sherpaOk || voices.isNotEmpty() -> "PASS: READY"
            else -> "FAIL: NO VOICE"
        }
        return SelfTestItemUi(
            label = "Voice TTS (Offline)",
            statusBadge = badge,
            detail = "Piper/Sherpa: ${if (sherpaOk) "Ready (${container.textToSpeechManager.loadedSherpaVoiceLabel})" else "Unavailable"} • Android offline voices: ${voices.size}.",
            fixHint = if (badge.startsWith("FAIL")) "Bundled Piper Hindi TTS toggle ON karein ya 'Open Android TTS Voice Pack Settings' se Hindi/English voice download karein." else ""
        )
    }

    private fun buildSttDiagnosticItem(): SelfTestItemUi {
        val micOk = container.audioCaptureManager.hasRecordAudioPermission()
        val whisperLoaded = container.speechRecognitionManager.whisperState.isModelLoaded
        return when {
            !micOk -> SelfTestItemUi(
                label = "STT & Microphone",
                statusBadge = "WARN: MIC",
                detail = "RECORD_AUDIO permission granted nahi hai. Whisper loaded: $whisperLoaded.",
                fixHint = "HUD par Mic button dabayein aur permission allow karein."
            )
            whisperLoaded -> SelfTestItemUi(
                label = "STT & Microphone",
                statusBadge = "PASS: WHISPER",
                detail = "Mic granted + local whisper.cpp loaded (${container.speechRecognitionManager.whisperState.modelName})."
            )
            else -> SelfTestItemUi(
                label = "STT & Microphone",
                statusBadge = "PASS: FALLBACK",
                detail = "Mic granted. Android offline SpeechRecognizer fallback active (no Whisper .bin imported).",
                fixHint = "Full offline Hindi/Hinglish accuracy ke liye ggml-tiny.bin ya ggml-base.bin import karein."
            )
        }
    }

    private fun buildWakeWordDiagnosticItem(): SelfTestItemUi {
        val detail = container.wakeWordManager.availabilityDetail()
        val running = VoiceForegroundService.isServiceRunning.value
        val micOk = container.audioCaptureManager.hasRecordAudioPermission()
        return SelfTestItemUi(
            label = "Wake Word (\"Hey JARVIS\")",
            statusBadge = if (running) "PASS: ACTIVE" else if (micOk) "PASS: READY" else "WARN: MIC",
            detail = "Service: ${if (running) "RUNNING" else "OFF"} • $detail",
            fixHint = if (!micOk) "Hands-free wake word ke liye RECORD_AUDIO permission allow karein." else ""
        )
    }

    // --- Voice Modal Controls ---

    fun openVoiceModal() {
        _assistantState.update { it.copy(voiceModalOpen = true) }
    }

    fun closeVoiceModal() {
        _assistantState.update { it.copy(voiceModalOpen = false) }
    }

    // --- TTS (Local HF/Piper Neural + Verified Offline Android) ---

    fun checkLocalTts() {
        viewModelScope.launch {
            val voices = container.textToSpeechManager.listVerifiedOfflineVoices()
            _androidOfflineVoices.value = voices.map { TtsVoiceOption(it.name, it.localeTag) }
            val sherpaReady = container.textToSpeechManager.isLanguageAvailable(settings.value.language.tag)
            _sherpaTtsLabel.value = container.textToSpeechManager.loadedSherpaVoiceLabel
            _ttsStatusText.value = "Piper/HF: ${if (sherpaReady) "Ready" else "Unavailable"} • Android offline voices: ${voices.size}"
        }
    }

    fun importCustomTtsFromTreeUri(treeUri: Uri) {
        viewModelScope.launch {
            _ttsStatusText.value = "Importing custom HF / local TTS folder…"
            val destDir = File(container.appContext.filesDir, "models/tts/custom")
            val copyResult = withContext(Dispatchers.IO) {
                runCatching {
                    if (destDir.exists()) destDir.deleteRecursively()
                    destDir.mkdirs()
                    copyDocumentTreeRecursive(treeUri, destDir)
                    destDir
                }
            }
            copyResult.fold(
                onSuccess = { dir ->
                    val validation = container.textToSpeechManager.loadCustomPiperDirectory(dir.absolutePath)
                    if (validation.isValid) {
                        container.settingsRepository.setSavedPiperTtsDir(validation.modelDirPath)
                        container.settingsRepository.setPreferSherpaTts(true)
                        _ttsStatusText.value = validation.summary
                        _assistantState.update { it.copy(statusMessage = "Custom TTS model loaded") }
                    } else {
                        _ttsStatusText.value = validation.summary
                        _assistantState.update { it.copy(statusMessage = "TTS incomplete • Check Settings") }
                    }
                    _sherpaTtsLabel.value = container.textToSpeechManager.loadedSherpaVoiceLabel
                    refreshDiagnostics()
                },
                onFailure = { err ->
                    _ttsStatusText.value = "TTS folder import failed: ${err.message ?: err.javaClass.simpleName}"
                }
            )
        }
    }

    private fun copyDocumentTreeRecursive(treeUri: Uri, targetDir: File) {
        val resolver = container.appContext.contentResolver
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootChildrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        copyChildrenRecursive(treeUri, rootChildrenUri, targetDir)
    }

    private fun copyChildrenRecursive(treeUri: Uri, childrenUri: Uri, targetDir: File) {
        val resolver = container.appContext.contentResolver
        val proj = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        resolver.query(childrenUri, proj, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val childId = cursor.getString(0) ?: continue
                val rawName = cursor.getString(1) ?: continue
                val name = PromptInjectionGuard.sanitizeFileName(rawName, "")
                if (name.isBlank()) continue
                val mime = cursor.getString(2).orEmpty()
                val outFile = File(targetDir, name)
                if (!PromptInjectionGuard.isPathInsideDirectory(targetDir, outFile)) continue
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    outFile.mkdirs()
                    val subUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, childId)
                    copyChildrenRecursive(treeUri, subUri, outFile)
                } else {
                    val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                    resolver.openInputStream(fileUri)?.use { input ->
                        FileOutputStream(outFile).use { output -> input.copyTo(output) }
                    }
                }
            }
        }
    }

    fun resetToBundledTts() {
        viewModelScope.launch {
            container.textToSpeechManager.setCustomPiperDir(null)
            container.settingsRepository.setSavedPiperTtsDir(null)
            container.settingsRepository.setPreferSherpaTts(true)
            val ok = container.textToSpeechManager.ensureSherpaTtsInitialized(null)
            _sherpaTtsLabel.value = container.textToSpeechManager.loadedSherpaVoiceLabel
            _ttsStatusText.value = if (ok) "Switched back to bundled Piper Hindi TTS." else container.textToSpeechManager.lastError
            refreshDiagnostics()
        }
    }

    fun unloadTts() {
        container.textToSpeechManager.unloadSherpaTts()
        _sherpaTtsLabel.value = container.textToSpeechManager.loadedSherpaVoiceLabel
        _ttsStatusText.value = "Local TTS unloaded from RAM."
        _assistantState.update { it.copy(isSpeaking = false, isSpeechPaused = false, visualState = AssistantVisualState.IDLE) }
    }

    fun testTtsVoice() {
        speakText("Namaste. Main JARVIS hoon. Local TTS voice bilkul sahi kaam kar rahi hai.", containsPrivateData = false)
    }

    fun openInstallTtsData() {
        val primary = runCatching {
            container.appContext.startActivity(container.textToSpeechManager.openInstallTtsDataIntent())
        }
        if (primary.isSuccess) return
        val fallback = runCatching {
            container.appContext.startActivity(
                Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        if (fallback.isFailure) {
            val err = fallback.exceptionOrNull() ?: primary.exceptionOrNull()
            _ttsStatusText.value = "TTS settings open nahi ho sake: ${err?.message ?: err?.javaClass?.simpleName ?: "Activity not found"}"
        }
    }

    fun speakLastReply() {
        viewModelScope.launch {
            val lastSpoken = container.textToSpeechManager.lastSpokenText
            val lastAssistant = messages.value.lastOrNull { it.sender == MessageSender.ASSISTANT }?.text
            val target = lastAssistant ?: lastSpoken.ifBlank {
                "Namaste. Main JARVIS hoon, local mode mein ready."
            }
            speakText(target, false)
        }
    }

    fun pauseResumeSpeech() {
        if (!_assistantState.value.isSpeaking) return
        if (container.textToSpeechManager.isPaused()) {
            container.textToSpeechManager.resume()
            _assistantState.update { it.copy(isSpeechPaused = false, statusMessage = "Speaking…") }
        } else {
            container.textToSpeechManager.pause()
            _assistantState.update { it.copy(isSpeechPaused = true, statusMessage = "Speech paused") }
        }
    }

    private fun speakText(text: String, containsPrivateData: Boolean) {
        container.conversationManager.setDeviceLocked(container.isDeviceLocked())
        val safeText = container.conversationManager.filterSpeechForLockScreen(text, containsPrivateData)
        viewModelScope.launch {
            container.conversationManager.onSpeechOutputStarted(safeText, container.clock.now())
            _assistantState.update { it.copy(isSpeaking = true, isSpeechPaused = false, visualState = AssistantVisualState.SPEAKING) }
            val ttsStartMs = System.currentTimeMillis()
            val ok = container.textToSpeechManager.speak(safeText, settings.value.language.tag)
            val ttsMs = System.currentTimeMillis() - ttsStartMs
            _sherpaTtsLabel.value = container.textToSpeechManager.loadedSherpaVoiceLabel
            if (!ok) {
                val err = container.textToSpeechManager.lastError.ifBlank {
                    "Offline TTS unavailable. Import a Piper/VITS folder or install an offline Android TTS pack."
                }
                logPipelineStage("TTS", "Failed (${ttsMs}ms)", errorNote = err)
                refreshVoiceDiagnostics(ttsMs = ttsMs)
                _ttsStatusText.value = err
                _assistantState.update { it.copy(isSpeaking = false, isSpeechPaused = false, visualState = AssistantVisualState.IDLE, statusMessage = "TTS unavailable") }
            } else {
                logPipelineStage("TTS", "Spoke via ${container.textToSpeechManager.loadedSherpaVoiceLabel} (${ttsMs}ms)")
                refreshVoiceDiagnostics(ttsMs = ttsMs)
            }
        }
    }

    fun stopSpeaking() {
        container.textToSpeechManager.stop()
        container.conversationManager.onInterruptSpeech(container.clock.now())
        _assistantState.update {
            it.copy(
                isSpeaking = false,
                isSpeechPaused = false,
                visualState = if (it.pendingProposal != null) AssistantVisualState.APPROVAL_REQUIRED else AssistantVisualState.IDLE
            )
        }
    }

    // --- Multi-Conversation Management ---

    fun createNewConversation() {
        viewModelScope.launch {
            val id = container.idGenerator.newId()
            val num = conversations.value.size + 1
            container.historyRepository.createConversation(id, "Chat #$num")
            _activeConversationId.value = id
            _assistantState.update { it.copy(activeConversationId = id, activeConversationTitle = "Chat #$num", statusMessage = "New chat started") }
        }
    }

    fun selectConversation(conversationId: String) {
        _activeConversationId.value = conversationId
        val title = conversations.value.firstOrNull { it.id == conversationId }?.title ?: "Chat"
        _assistantState.update { it.copy(activeConversationId = conversationId, activeConversationTitle = title) }
    }

    fun renameConversation(conversationId: String, title: String) {
        viewModelScope.launch {
            container.historyRepository.renameConversation(conversationId, title)
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            container.historyRepository.deleteConversation(conversationId)
            if (_activeConversationId.value == conversationId) {
                val fallback = conversations.value.firstOrNull { it.id != conversationId }
                if (fallback != null) {
                    _activeConversationId.value = fallback.id
                } else {
                    container.historyRepository.createConversation(ChatMessage.DEFAULT_CONVERSATION_ID, "General Chat")
                    _activeConversationId.value = ChatMessage.DEFAULT_CONVERSATION_ID
                }
            }
        }
    }

    fun clearActiveConversation() {
        viewModelScope.launch {
            container.historyRepository.clearConversationMessages(_activeConversationId.value)
            _assistantState.update { it.copy(statusMessage = "Chat cleared") }
        }
    }

    // --- Settings / History Helpers ---

    fun setLanguage(language: AppLanguage) = viewModelScope.launch { container.settingsRepository.setLanguage(language) }

    fun setOutputMode(mode: OutputMode) = viewModelScope.launch {
        container.settingsRepository.setOutputMode(mode)
        _assistantState.update { it.copy(outputMode = mode, statusMessage = "Output: ${mode.displayLabel}") }
    }

    fun setNetworkMode(mode: AssistantNetworkMode) {
        viewModelScope.launch {
            container.settingsRepository.setNetworkMode(mode)
            _internetAvailable.value = container.actionBoundary.isInternetAvailable()
            _assistantState.update {
                it.copy(
                    networkMode = mode,
                    networkModeLabel = mode.displayLabel,
                    statusMessage = "Mode: ${mode.displayLabel}"
                )
            }
        }
    }

    fun setOnlineProvider(provider: OnlineAiProvider) = viewModelScope.launch {
        container.settingsRepository.setOnlineProvider(provider)
    }

    fun saveOnlineConfig(apiKey: String, baseUrl: String, modelName: String) {
        viewModelScope.launch {
            container.settingsRepository.setOnlineApiKey(apiKey)
            container.settingsRepository.setOnlineBaseUrl(baseUrl)
            container.settingsRepository.setOnlineModelName(modelName)
            _assistantState.update { it.copy(statusMessage = "Online AI config saved") }
            refreshDiagnostics()
        }
    }

    fun setOperationMode(mode: OperationMode) {
        viewModelScope.launch {
            container.settingsRepository.setOperationMode(mode)
            _assistantState.update {
                it.copy(
                    operationMode = mode,
                    statusMessage = if (mode == OperationMode.AUTO) {
                        "Auto Mode ON • Hands-free & safe actions auto-run"
                    } else {
                        "Manual Mode ON • Tap mic & confirm actions"
                    }
                )
            }
            if (mode == OperationMode.AUTO) {
                if (container.audioCaptureManager.hasRecordAudioPermission()) {
                    toggleWakeWordService(true)
                }
            } else {
                if (VoiceForegroundService.isServiceRunning.value) {
                    toggleWakeWordService(false)
                }
            }
        }
    }

    private fun effectiveLowRiskOptIns(currentSettings: UserSettings): Set<String> =
        if (currentSettings.operationMode == OperationMode.AUTO) {
            currentSettings.optedInLowRiskActions + ActionType.entries
                .filter { it.baseRisk == RiskLevel.LOW }
                .map { it.wireName }
                .toSet()
        } else {
            currentSettings.optedInLowRiskActions
        }

    fun setLlmTemperature(temp: Float) = viewModelScope.launch { container.settingsRepository.setLlmTemperature(temp) }
    fun setLlmMaxTokens(maxTokens: Int) = viewModelScope.launch { container.settingsRepository.setLlmMaxTokens(maxTokens) }
    fun setMaxContextTurns(turns: Int) = viewModelScope.launch { container.settingsRepository.setMaxContextTurns(turns) }
    fun setHistoryEnabled(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setHistoryEnabled(enabled) }
    fun setScreenSecurityEnabled(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setScreenSecurityEnabled(enabled) }
    fun setLockScreenProtectionEnabled(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setLockScreenProtectionEnabled(enabled) }
    fun setTtsEnabled(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setTtsEnabled(enabled) }
    fun setPreferSherpaTts(prefer: Boolean) = viewModelScope.launch { container.settingsRepository.setPreferSherpaTts(prefer) }
    fun setSelectedAndroidVoice(name: String) = viewModelScope.launch { container.settingsRepository.setSelectedAndroidTtsVoice(name) }
    fun setSpeechRate(rate: Float) = viewModelScope.launch { container.settingsRepository.setTtsSpeechRate(rate) }
    fun setTtsVolume(volume: Float) = viewModelScope.launch { container.settingsRepository.setTtsVolume(volume) }
    fun setReduceMotion(enabled: Boolean) = viewModelScope.launch { container.settingsRepository.setReduceMotion(enabled) }
    fun toggleReminder(id: String, done: Boolean) = viewModelScope.launch { container.taskRepository.toggleReminderDone(id, done) }
    fun deleteNote(id: String) = viewModelScope.launch { container.taskRepository.deleteNote(id) }

    fun clearAllHistory() = viewModelScope.launch {
        container.historyRepository.clearAllMessages()
        container.auditRepository.clearAllEvents()
        container.taskRepository.clearAllTasks()
        _assistantState.update { it.copy(statusMessage = "All local history cleared") }
    }

    private fun scheduleInAppTimerCountdown(label: String, durationSeconds: Long) {
        val job = viewModelScope.launch {
            delay(durationSeconds * 1000L)
            val alertText = "Timer complete: $label!"
            postTimerCompleteNotification(label)
            recordMessageIfEnabled(MessageSender.ASSISTANT, alertText, settings.value.historyEnabled)
            _assistantState.update { it.copy(statusMessage = alertText) }
            if (shouldSpeakReply(settings.value)) {
                speakText(alertText, containsPrivateData = false)
            }
        }
        activeTimerJobs.add(job)
        job.invokeOnCompletion { activeTimerJobs.remove(job) }
    }

    private fun postTimerCompleteNotification(label: String) {
        runCatching {
            val nm = container.appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channelId = "jarvis_timer_channel"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    channelId,
                    "JARVIS Timers",
                    NotificationManager.IMPORTANCE_HIGH
                )
                nm.createNotificationChannel(channel)
            }
            val notif = NotificationCompat.Builder(container.appContext, channelId)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("JARVIS Timer Complete")
                .setContentText("Timer '$label' finished.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()
            nm.notify((System.currentTimeMillis() and 0x7FFFFFFF).toInt(), notif)
        }
    }

    private suspend fun recordMessageIfEnabled(sender: MessageSender, text: String, enabled: Boolean) {
        val msg = ChatMessage(
            id = container.idGenerator.newId(),
            sender = sender,
            text = text,
            timestamp = container.clock.now(),
            conversationId = _activeConversationId.value
        )
        if (!enabled) {
            _assistantState.update { it.copy(messages = it.messages + msg) }
            return
        }
        container.historyRepository.addMessage(msg)
    }

    private suspend fun recordAudit(proposalId: String?, actionType: String, outcome: String, risk: RiskLevel?, detail: String) {
        container.auditRepository.recordEvent(AuditEvent(container.idGenerator.newId(), proposalId, actionType, outcome, risk, detail, container.clock.now()))
    }

    override fun onCleared() {
        VoiceForegroundService.onWakeWordCallback = null
        llmJob?.cancel()
        agentJob?.cancel()
        JarvisAccessibilityService.instance?.hideStopButton()
        hfDownloadJob?.cancel()
        whisperDownloadJob?.cancel()
        HuggingFaceModelManager.cancelDownload()
        WhisperModelDownloader.cancelDownload()
        container.localLLMManager.stopGeneration()
        activeTimerJobs.forEach { it.cancel() }
        activeTimerJobs.clear()
        container.speechRecognitionManager.cancelActiveRecognition()
        container.textToSpeechManager.stop()
        super.onCleared()
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = BotViewModel(container) as T
    }
}

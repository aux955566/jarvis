package com.bot.assistant.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.bot.assistant.core.domain.AppLanguage
import com.bot.assistant.core.domain.AssistantNetworkMode
import com.bot.assistant.core.domain.OnlineAiProvider
import com.bot.assistant.core.domain.OperationMode
import com.bot.assistant.core.domain.OutputMode
import com.bot.assistant.core.domain.UserSettings
import com.bot.assistant.feature.hud.BotHudPalette
import com.bot.assistant.feature.hud.HudStatusChip

data class PermissionItemUi(
    val permissionKey: String,
    val title: String,
    val status: String,
    val whyRequired: String,
    val isGranted: Boolean,
    val isRequestable: Boolean
)

data class TtsVoiceOption(
    val name: String,
    val localeTag: String
)

data class ModelUiSummary(
    val name: String?,
    val sizeText: String,
    val hasFile: Boolean = false,
    val isLoaded: Boolean = false,
    val isBusy: Boolean = false,
    val badgeText: String = "NOT UPLOADED",
    val copyProgress: Float? = null,
    val statusDetail: String = ""
)

data class SelfTestItemUi(
    val label: String,
    val statusBadge: String,
    val detail: String,
    val fixHint: String = ""
)

data class HfPresetUi(
    val id: String,
    val title: String,
    val sizeLabel: String,
    val minRamLabel: String,
    val description: String
)

data class VoiceDiagnosticsUi(
    val micStatus: String = "Checking…",
    val micPermission: String = "Unknown",
    val whisperStatus: String = "Not loaded",
    val whisperInferenceStatus: String = "IDLE",
    val whisperLatencyMs: Long = 0L,
    val detectedLanguage: String = "—",
    val lastRawTranscript: String = "",
    val lastCleanedTranscript: String = "",
    val qwenStatus: String = "Not loaded",
    val qwenLatencyMs: Long = 0L,
    val ttsStatus: String = "Checking…",
    val ttsLatencyMs: Long = 0L,
    val inputDevice: String = "Default Mic",
    val outputDevice: String = "Default Speaker",
    val lastErrorOrRecovery: String = "OK",
    val pipelineLog: List<String> = emptyList()
)

data class HfDownloadUiState(
    val isDownloading: Boolean = false,
    val progress: Float? = null,
    val activeTitle: String = "",
    val statusText: String = "Pick a preset below or paste any public Hugging Face .gguf URL."
)

@Composable
fun SettingsScreen(
    settings: UserSettings,
    llmSummary: ModelUiSummary,
    whisperSummary: ModelUiSummary,
    sherpaTtsLabel: String,
    androidOfflineVoices: List<TtsVoiceOption>,
    ttsStatusText: String,
    sttStatusText: String,
    wakeWordStatusText: String,
    ramWarningText: String,
    ramStatusText: String,
    foregroundServiceRunning: Boolean,
    micPermissionGranted: Boolean,
    internetAvailable: Boolean,
    selfTestResults: List<SelfTestItemUi>,
    selfTestBusy: Boolean,
    hfPresets: List<HfPresetUi>,
    hfDownloadState: HfDownloadUiState,
    permissions: List<PermissionItemUi>,
    voiceDiagnostics: VoiceDiagnosticsUi = VoiceDiagnosticsUi(),
    onLanguageSelected: (AppLanguage) -> Unit,
    onOperationModeSelected: (OperationMode) -> Unit,
    onNetworkModeSelected: (AssistantNetworkMode) -> Unit,
    onOutputModeSelected: (OutputMode) -> Unit,
    onOnlineProviderSelected: (OnlineAiProvider) -> Unit,
    onSaveOnlineConfig: (apiKey: String, baseUrl: String, modelName: String) -> Unit,
    onRunAllSelfTests: () -> Unit,
    onDownloadHfPreset: (presetId: String) -> Unit,
    onDownloadHfCustomUrl: (url: String) -> Unit,
    onCancelHfDownload: () -> Unit,
    onImportGgufClick: () -> Unit,
    onToggleLoadGguf: () -> Unit,
    onRemoveGguf: () -> Unit,
    onRescanModels: () -> Unit,
    onContextTokensSelected: (Int) -> Unit,
    onTemperatureChange: (Float) -> Unit,
    onMaxTokensSelected: (Int) -> Unit,
    onContextTurnsSelected: (Int) -> Unit,
    onImportWhisperClick: () -> Unit,
    onDownloadWhisperPreset: (presetId: String) -> Unit,
    onCancelWhisperDownload: () -> Unit,
    onUnloadWhisper: () -> Unit,
    onRemoveWhisper: () -> Unit,
    onPreferSherpaTtsToggle: (Boolean) -> Unit,
    onImportCustomTtsFolder: () -> Unit,
    onResetBundledTts: () -> Unit,
    onUnloadTts: () -> Unit,
    onAndroidVoiceSelected: (String) -> Unit,
    onSpeechRateChange: (Float) -> Unit,
    onTtsVolumeChange: (Float) -> Unit,
    onTestTtsClick: () -> Unit,
    onOpenInstallTtsData: () -> Unit,
    onCheckTts: () -> Unit,
    onTtsToggle: (Boolean) -> Unit,
    onWakeWordToggle: (Boolean) -> Unit,
    onRequestPermission: (String) -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onHistoryToggle: (Boolean) -> Unit,
    onScreenSecurityToggle: (Boolean) -> Unit = {},
    onLockScreenProtectionToggle: (Boolean) -> Unit = {},
    onReduceMotionToggle: (Boolean) -> Unit,
    onRefreshDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    var voiceMenuExpanded by remember { mutableStateOf(false) }
    var apiKeyDraft by remember(settings.onlineApiKey) { mutableStateOf(settings.onlineApiKey) }
    var baseUrlDraft by remember(settings.onlineBaseUrl) { mutableStateOf(settings.onlineBaseUrl) }
    var modelNameDraft by remember(settings.onlineModelName) { mutableStateOf(settings.onlineModelName) }
    var showApiKey by remember { mutableStateOf(false) }
    var customHfUrl by remember { mutableStateOf("") }

    LaunchedEffect(settings.onlineProvider) {
        if (baseUrlDraft.isBlank()) baseUrlDraft = settings.onlineProvider.defaultBaseUrl
        if (modelNameDraft.isBlank()) modelNameDraft = settings.onlineProvider.defaultModel
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = BotHudPalette.CyanAccent,
        unfocusedBorderColor = BotHudPalette.Outline,
        focusedTextColor = BotHudPalette.TextPrimary,
        unfocusedTextColor = BotHudPalette.TextPrimary,
        focusedLabelColor = BotHudPalette.CyanAccent,
        unfocusedLabelColor = BotHudPalette.TextMuted,
        cursorColor = BotHudPalette.CyanAccent
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(BotHudPalette.Background)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Models, Hybrid AI & Voice",
            style = MaterialTheme.typography.headlineSmall,
            color = BotHudPalette.TextPrimary,
            fontWeight = FontWeight.Bold
        )

        // 0. OPERATION MODE (AUTO / MANUAL)
        SectionCard(title = "Assistant Mode (Auto / Manual)") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OperationMode.entries.forEach { mode ->
                    val selected = settings.operationMode == mode
                    if (selected) {
                        Button(
                            onClick = { onOperationModeSelected(mode) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (mode == OperationMode.AUTO) Color(0xFF2DD4BF) else BotHudPalette.CyanAccent,
                                contentColor = BotHudPalette.Background
                            )
                        ) {
                            Text(mode.displayLabel.uppercase(), fontWeight = FontWeight.Bold)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { onOperationModeSelected(mode) },
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, BotHudPalette.Outline)
                        ) {
                            Text(mode.displayLabel.uppercase(), color = BotHudPalette.TextMuted)
                        }
                    }
                }
            }
            Text(
                text = if (settings.operationMode == OperationMode.AUTO) {
                    "AUTO: Hands-free wake-word/voice flow ON + safe LOW-risk offline actions auto-run. MEDIUM/HIGH confirmation & CRITICAL blocks stay active."
                } else {
                    "MANUAL: Push-to-talk mic button & typed commands. Actions require approval unless opted in."
                },
                style = MaterialTheme.typography.bodySmall,
                color = BotHudPalette.TextMuted
            )
        }

        // 0B. HYBRID NETWORK MODE & ONLINE AI
        SectionCard(title = "Hybrid Mode & Online AI (Optional)") {
            StatusRow(
                "Network",
                if (internetAvailable) "INTERNET OK" else "OFFLINE",
                if (internetAvailable) Color(0xFF2DD4BF) else BotHudPalette.Amber
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AssistantNetworkMode.entries.forEach { mode ->
                    val selected = settings.networkMode == mode
                    if (selected) {
                        Button(
                            onClick = { onNetworkModeSelected(mode) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = when (mode) {
                                    AssistantNetworkMode.OFFLINE -> BotHudPalette.CyanAccent
                                    AssistantNetworkMode.HYBRID -> Color(0xFF2DD4BF)
                                    AssistantNetworkMode.ONLINE -> BotHudPalette.Amber
                                },
                                contentColor = BotHudPalette.Background
                            )
                        ) {
                            Text(mode.displayLabel.uppercase(), fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { onNetworkModeSelected(mode) },
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, BotHudPalette.Outline)
                        ) {
                            Text(mode.displayLabel.uppercase(), color = BotHudPalette.TextMuted, maxLines = 1)
                        }
                    }
                }
            }
            Text(
                text = when (settings.networkMode) {
                    AssistantNetworkMode.OFFLINE -> "OFFLINE: Zero internet calls. Uses local llama.cpp GGUF + offline rules + Piper/Whisper."
                    AssistantNetworkMode.HYBRID -> "HYBRID: Prefers local GGUF offline, uses Online AI only when needed and configured."
                    AssistantNetworkMode.ONLINE -> "ONLINE: Prefers configured Online AI (Gemini / OpenAI / Groq / Ollama), falls back to local."
                },
                style = MaterialTheme.typography.bodySmall,
                color = BotHudPalette.TextMuted
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OnlineAiProvider.entries.forEach { provider ->
                    FilterChip(
                        selected = settings.onlineProvider == provider,
                        onClick = {
                            onOnlineProviderSelected(provider)
                            baseUrlDraft = provider.defaultBaseUrl
                            modelNameDraft = provider.defaultModel
                        },
                        label = { Text(if (provider == OnlineAiProvider.GEMINI) "Gemini" else "OpenAI / Groq / Ollama") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BotHudPalette.CyanSoft,
                            selectedLabelColor = BotHudPalette.TextPrimary
                        )
                    )
                }
            }

            OutlinedTextField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                label = { Text("API Key (leave blank for local Ollama)") },
                singleLine = true,
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    OutlinedButton(onClick = { showApiKey = !showApiKey }) {
                        Text(if (showApiKey) "Hide" else "Show", color = BotHudPalette.CyanAccent)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = fieldColors
            )
            OutlinedTextField(
                value = baseUrlDraft,
                onValueChange = { baseUrlDraft = it },
                label = { Text("Base URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = fieldColors
            )
            OutlinedTextField(
                value = modelNameDraft,
                onValueChange = { modelNameDraft = it },
                label = { Text("Model Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = fieldColors
            )
            Button(
                onClick = { onSaveOnlineConfig(apiKeyDraft.trim(), baseUrlDraft.trim(), modelNameDraft.trim()) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BotHudPalette.CyanAccent,
                    contentColor = BotHudPalette.Background
                )
            ) {
                Text("Save Online AI Config", fontWeight = FontWeight.Bold)
            }
        }

        // 0C. LIVE SELF-TEST & DIAGNOSTIC ASSIST
        SectionCard(title = "Self-Test & Live LLM Assist") {
            Text(
                text = "Checks Local LLM (.so, ABI, GGUF header, RAM, prompt latency), Online AI, TTS, STT/Mic, and Wake Word — and explains exact fixes in Hinglish if offline LLM fails.",
                style = MaterialTheme.typography.bodySmall,
                color = BotHudPalette.TextMuted
            )
            Button(
                onClick = onRunAllSelfTests,
                enabled = !selfTestBusy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2DD4BF),
                    contentColor = BotHudPalette.Background
                )
            ) {
                Text(if (selfTestBusy) "Running Self-Tests…" else "Run All Self-Tests", fontWeight = FontWeight.Bold)
            }
            if (selfTestBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Color(0xFF2DD4BF))
            }
            selfTestResults.forEach { item ->
                val accent = when {
                    item.statusBadge.startsWith("PASS", true) -> Color(0xFF2DD4BF)
                    item.statusBadge.startsWith("WARN", true) -> BotHudPalette.Amber
                    item.statusBadge.startsWith("FAIL", true) -> BotHudPalette.Crimson
                    else -> BotHudPalette.CyanAccent
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = BotHudPalette.SurfaceRaised,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        StatusRow(item.label, item.statusBadge, accent)
                        Text(
                            text = item.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = BotHudPalette.TextPrimary
                        )
                        if (item.fixHint.isNotBlank()) {
                            Text(
                                text = "Assist: ${item.fixHint}",
                                style = MaterialTheme.typography.bodySmall,
                                color = BotHudPalette.Amber
                            )
                        }
                    }
                }
            }
        }

        // 0D. HUGGING FACE DIRECT GGUF DOWNLOADER
        SectionCard(title = "Hugging Face Direct GGUF Downloader") {
            Text(
                text = hfDownloadState.statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (hfDownloadState.statusText.contains("fail", true) || hfDownloadState.statusText.contains("error", true)) {
                    BotHudPalette.Crimson
                } else {
                    BotHudPalette.TextMuted
                }
            )
            if (hfDownloadState.isDownloading) {
                if (hfDownloadState.progress != null) {
                    LinearProgressIndicator(
                        progress = { hfDownloadState.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = BotHudPalette.CyanAccent
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = BotHudPalette.CyanAccent
                    )
                }
                OutlinedButton(
                    onClick = onCancelHfDownload,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, BotHudPalette.Crimson)
                ) {
                    Text("Cancel Download (${hfDownloadState.activeTitle})", color = BotHudPalette.Crimson)
                }
            }
            hfPresets.forEach { preset ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = BotHudPalette.SurfaceRaised,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, BotHudPalette.Outline)
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = preset.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = BotHudPalette.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            HudStatusChip(label = preset.sizeLabel, accent = BotHudPalette.CyanAccent)
                        }
                        Text(
                            text = "${preset.minRamLabel} • ${preset.description}",
                            style = MaterialTheme.typography.bodySmall,
                            color = BotHudPalette.TextMuted
                        )
                        Button(
                            onClick = { onDownloadHfPreset(preset.id) },
                            enabled = !hfDownloadState.isDownloading && !llmSummary.isBusy,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BotHudPalette.CyanSoft,
                                contentColor = BotHudPalette.TextPrimary
                            )
                        ) {
                            Text("Download & Load", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            HorizontalDivider(color = BotHudPalette.Outline)
            OutlinedTextField(
                value = customHfUrl,
                onValueChange = { customHfUrl = it },
                label = { Text("Custom Hugging Face .gguf URL") },
                placeholder = { Text("https://huggingface.co/.../resolve/main/model.gguf") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = fieldColors
            )
            OutlinedButton(
                onClick = { onDownloadHfCustomUrl(customHfUrl.trim()) },
                enabled = customHfUrl.isNotBlank() && !hfDownloadState.isDownloading && !llmSummary.isBusy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Download Custom URL & Load", color = BotHudPalette.CyanAccent)
            }
        }

        // 1. LOCAL AI MODEL (.gguf)
        SectionCard(title = "Local AI Model (.gguf — llama.cpp)") {
            val llmBadgeColor = when {
                llmSummary.isLoaded -> Color(0xFF2DD4BF)
                llmSummary.badgeText.contains("ERROR", true) || llmSummary.badgeText.contains("FAIL", true) -> BotHudPalette.Crimson
                llmSummary.hasFile -> BotHudPalette.CyanAccent
                else -> BotHudPalette.Amber
            }
            StatusRow("Status", llmSummary.badgeText, llmBadgeColor)
            if (llmSummary.name != null) {
                Text(
                    text = "${llmSummary.name} (${llmSummary.sizeText})",
                    style = MaterialTheme.typography.bodyMedium,
                    color = BotHudPalette.TextPrimary,
                    fontWeight = FontWeight.Medium
                )
            }
            if (llmSummary.copyProgress != null) {
                LinearProgressIndicator(
                    progress = { llmSummary.copyProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = BotHudPalette.CyanAccent
                )
            } else if (llmSummary.isBusy) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = BotHudPalette.CyanAccent
                )
            }
            Text(
                text = llmSummary.statusDetail,
                style = MaterialTheme.typography.bodySmall,
                color = BotHudPalette.TextMuted
            )
            Text(
                text = ramWarningText,
                style = MaterialTheme.typography.bodySmall,
                color = BotHudPalette.Amber
            )
            Text(
                text = "Context Window (default 2048) • Acceleration: CPU (arm64-v8a; GPU not enabled)",
                style = MaterialTheme.typography.labelMedium,
                color = BotHudPalette.TextMuted
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1024, 2048, 4096).forEach { ctx ->
                    FilterChip(
                        selected = settings.llmContextTokens == ctx,
                        onClick = { onContextTokensSelected(ctx) },
                        label = { Text("$ctx") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BotHudPalette.CyanSoft,
                            selectedLabelColor = BotHudPalette.TextPrimary
                        )
                    )
                }
            }
            Text(
                text = "Temperature: ${"%.2f".format(settings.llmTemperature)} (lower = focused, higher = creative)",
                style = MaterialTheme.typography.labelMedium,
                color = BotHudPalette.TextMuted
            )
            Slider(
                value = settings.llmTemperature,
                onValueChange = onTemperatureChange,
                valueRange = 0.0f..1.5f
            )
            Text(
                text = "Max Response Tokens:",
                style = MaterialTheme.typography.labelMedium,
                color = BotHudPalette.TextMuted
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(128, 256, 512, 768).forEach { maxT ->
                    FilterChip(
                        selected = settings.llmMaxTokens == maxT,
                        onClick = { onMaxTokensSelected(maxT) },
                        label = { Text("$maxT") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BotHudPalette.CyanSoft,
                            selectedLabelColor = BotHudPalette.TextPrimary
                        )
                    )
                }
            }
            Text(
                text = "Conversation Memory Turns (passed to Local LLM):",
                style = MaterialTheme.typography.labelMedium,
                color = BotHudPalette.TextMuted
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 4, 6, 10).forEach { turns ->
                    FilterChip(
                        selected = settings.maxContextTurns == turns,
                        onClick = { onContextTurnsSelected(turns) },
                        label = { Text(if (turns == 0) "Off" else "$turns") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BotHudPalette.CyanSoft,
                            selectedLabelColor = BotHudPalette.TextPrimary
                        )
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onImportGgufClick,
                    enabled = !llmSummary.isBusy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BotHudPalette.CyanAccent,
                        contentColor = BotHudPalette.Background
                    )
                ) {
                    Text(if (llmSummary.isBusy) "Importing…" else "Import / Select .gguf", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onRescanModels,
                    enabled = !llmSummary.isBusy
                ) {
                    Text("Rescan", color = BotHudPalette.CyanAccent)
                }
            }
            if (llmSummary.hasFile || settings.savedGgufModelPath != null || llmSummary.name != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onToggleLoadGguf,
                        enabled = !llmSummary.isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (llmSummary.isLoaded) "Unload" else "Load Model", color = BotHudPalette.CyanAccent)
                    }
                    OutlinedButton(
                        onClick = onRemoveGguf,
                        enabled = !llmSummary.isBusy,
                        modifier = Modifier.weight(1f),
                        border = BorderStroke(1.dp, BotHudPalette.Crimson)
                    ) {
                        Text("Remove Model", color = BotHudPalette.Crimson)
                    }
                }
            }
        }

        // 2. OFFLINE STT (whisper.cpp)
        SectionCard(title = "Offline STT (whisper.cpp GGML)") {
            StatusRow(
                "Engine",
                whisperSummary.badgeText,
                when {
                    whisperSummary.isLoaded -> Color(0xFF2DD4BF)
                    whisperSummary.hasFile -> BotHudPalette.CyanAccent
                    else -> BotHudPalette.TextMuted
                }
            )
            if (whisperSummary.name != null) {
                Text(
                    text = "${whisperSummary.name} (${whisperSummary.sizeText})",
                    style = MaterialTheme.typography.bodyMedium,
                    color = BotHudPalette.TextPrimary,
                    fontWeight = FontWeight.Medium
                )
            }
            if (whisperSummary.copyProgress != null) {
                LinearProgressIndicator(
                    progress = { whisperSummary.copyProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = BotHudPalette.CyanAccent
                )
            } else if (whisperSummary.isBusy) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = BotHudPalette.CyanAccent
                )
            }
            Text(
                text = whisperSummary.statusDetail.ifBlank { sttStatusText },
                style = MaterialTheme.typography.bodySmall,
                color = BotHudPalette.TextMuted
            )
            if (whisperSummary.badgeText.startsWith("DOWNLOADING", ignoreCase = true)) {
                OutlinedButton(
                    onClick = onCancelWhisperDownload,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, BotHudPalette.Crimson)
                ) {
                    Text("Cancel Whisper Download", color = BotHudPalette.Crimson)
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onDownloadWhisperPreset("whisper-tiny") },
                        enabled = !whisperSummary.isBusy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BotHudPalette.CyanAccent,
                            contentColor = BotHudPalette.Background
                        )
                    ) {
                        Text("Download Tiny (~75MB)", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { onDownloadWhisperPreset("whisper-base") },
                        enabled = !whisperSummary.isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Base (~142MB)", color = BotHudPalette.CyanAccent, maxLines = 1)
                    }
                }
            }
            Button(
                onClick = onImportWhisperClick,
                enabled = !whisperSummary.isBusy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BotHudPalette.SurfaceRaised,
                    contentColor = BotHudPalette.CyanAccent
                )
            ) {
                Text(if (whisperSummary.isBusy) "Working…" else "Or Import Whisper GGML (.bin)")
            }
            if (whisperSummary.hasFile || settings.savedWhisperModelPath != null || whisperSummary.isLoaded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = onUnloadWhisper, modifier = Modifier.weight(1f)) {
                        Text("Unload", color = BotHudPalette.TextPrimary)
                    }
                    OutlinedButton(
                        onClick = onRemoveWhisper,
                        modifier = Modifier.weight(1f),
                        border = BorderStroke(1.dp, BotHudPalette.Crimson)
                    ) {
                        Text("Remove", color = BotHudPalette.Crimson)
                    }
                }
            }
        }

        // 3. LOCAL TTS MODEL MANAGER (Hugging Face / Piper Neural + Android Offline)
        SectionCard(title = "Local TTS Model Manager (Voice / Mouth)") {
            Text(
                text = "Output Mode:",
                style = MaterialTheme.typography.labelMedium,
                color = BotHudPalette.TextMuted
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutputMode.entries.forEach { om ->
                    FilterChip(
                        selected = settings.outputMode == om,
                        onClick = { onOutputModeSelected(om) },
                        label = { Text(om.displayLabel, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BotHudPalette.CyanSoft,
                            selectedLabelColor = BotHudPalette.TextPrimary
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            ToggleRow(
                title = "Auto Speak (Local TTS)",
                subtitle = ttsStatusText,
                checked = settings.ttsEnabled,
                onCheckedChange = onTtsToggle
            )
            ToggleRow(
                title = "Use Local Piper / HF Neural TTS",
                subtitle = sherpaTtsLabel,
                checked = settings.preferSherpaTts,
                onCheckedChange = onPreferSherpaTtsToggle
            )
            Button(
                onClick = onImportCustomTtsFolder,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BotHudPalette.CyanAccent,
                    contentColor = BotHudPalette.Background
                )
            ) {
                Text("Import HF / Local TTS Folder (*.onnx + tokens.txt)", fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = onResetBundledTts, modifier = Modifier.weight(1f)) {
                    Text("Use Bundled Hindi", color = BotHudPalette.CyanAccent, maxLines = 1)
                }
                OutlinedButton(onClick = onUnloadTts, modifier = Modifier.weight(1f)) {
                    Text("Unload TTS", color = BotHudPalette.TextPrimary, maxLines = 1)
                }
            }
            Text(
                text = "Speech Speed: ${"%.2f".format(settings.ttsSpeechRate)}x",
                style = MaterialTheme.typography.labelMedium,
                color = BotHudPalette.TextMuted
            )
            Slider(
                value = settings.ttsSpeechRate,
                onValueChange = onSpeechRateChange,
                valueRange = 0.6f..1.5f
            )
            Text(
                text = "Voice Volume: ${(settings.ttsVolume * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = BotHudPalette.TextMuted
            )
            Slider(
                value = settings.ttsVolume,
                onValueChange = onTtsVolumeChange,
                valueRange = 0.0f..1.0f
            )
            // Android offline voice selector dropdown
            Box(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { voiceMenuExpanded = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val label = settings.selectedAndroidTtsVoiceName
                        ?: if (androidOfflineVoices.isEmpty()) "No offline Android voices yet (tap Check)"
                        else "Android voice: Auto (${androidOfflineVoices.size} offline)"
                    Text(label, color = BotHudPalette.CyanAccent, maxLines = 1)
                }
                DropdownMenu(
                    expanded = voiceMenuExpanded,
                    onDismissRequest = { voiceMenuExpanded = false }
                ) {
                    if (androidOfflineVoices.isEmpty()) {
                        DropdownMenuItem(
                            text = { Text("No offline Android TTS voices installed") },
                            onClick = { voiceMenuExpanded = false }
                        )
                    } else {
                        androidOfflineVoices.forEach { v ->
                            DropdownMenuItem(
                                text = { Text("${v.localeTag} — ${v.name}") },
                                onClick = {
                                    voiceMenuExpanded = false
                                    onAndroidVoiceSelected(v.name)
                                }
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = onCheckTts, modifier = Modifier.weight(1f)) {
                    Text("Check Voices", color = BotHudPalette.TextPrimary)
                }
                OutlinedButton(onClick = onTestTtsClick, modifier = Modifier.weight(1f)) {
                    Text("Test Voice", color = BotHudPalette.CyanAccent)
                }
            }
            OutlinedButton(
                onClick = onOpenInstallTtsData,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Open Android TTS Voice Pack Settings", color = BotHudPalette.Amber)
            }
        }

        // 4. WAKE WORD (sherpa-onnx KWS)
        SectionCard(title = "Wake Word (\"Hey JARVIS\" — sherpa-onnx)") {
            ToggleRow(
                title = "Background Wake-Word Service",
                subtitle = wakeWordStatusText,
                checked = settings.wakeWordEnabled || foregroundServiceRunning,
                onCheckedChange = onWakeWordToggle
            )
            OutlinedButton(onClick = onRefreshDiagnostics) {
                Text("Refresh Runtime Diagnostics", color = BotHudPalette.CyanAccent)
            }
        }

        // 4A. DEDICATED VOICE PIPELINE DIAGNOSTICS MODULE
        SectionCard(title = "Voice Diagnostics (MIC → VAD → Whisper → Qwen → TTS)") {
            StatusRow("Mic Connection", voiceDiagnostics.micStatus, if (voiceDiagnostics.micPermission == "GRANTED") Color(0xFF2DD4BF) else BotHudPalette.Amber)
            StatusRow("Mic Permission", voiceDiagnostics.micPermission, if (voiceDiagnostics.micPermission == "GRANTED") Color(0xFF2DD4BF) else BotHudPalette.Crimson)
            StatusRow("Whisper Model", voiceDiagnostics.whisperStatus, if (voiceDiagnostics.whisperStatus.startsWith("LOADED")) Color(0xFF2DD4BF) else BotHudPalette.Amber)
            StatusRow("Whisper Inference", "${voiceDiagnostics.whisperInferenceStatus} (${voiceDiagnostics.whisperLatencyMs} ms)", BotHudPalette.CyanAccent)
            StatusRow("Detected Language", voiceDiagnostics.detectedLanguage, BotHudPalette.CyanAccent)
            StatusRow("Qwen / Local LLM", "${voiceDiagnostics.qwenStatus} (${voiceDiagnostics.qwenLatencyMs} ms)", if (voiceDiagnostics.qwenStatus.startsWith("LOADED")) Color(0xFF2DD4BF) else BotHudPalette.Amber)
            StatusRow("TTS Engine", voiceDiagnostics.ttsStatus.take(28), Color(0xFF2DD4BF))
            StatusRow("Audio Input", voiceDiagnostics.inputDevice.take(26), BotHudPalette.TextMuted)
            StatusRow("Audio Output", voiceDiagnostics.outputDevice.take(26), BotHudPalette.TextMuted)
            StatusRow("Recovery / Error", voiceDiagnostics.lastErrorOrRecovery.take(28), if (voiceDiagnostics.lastErrorOrRecovery == "OK") Color(0xFF2DD4BF) else BotHudPalette.Crimson)
            if (voiceDiagnostics.lastCleanedTranscript.isNotBlank() || voiceDiagnostics.lastRawTranscript.isNotBlank()) {
                Text(
                    text = "Transcript: \"${voiceDiagnostics.lastCleanedTranscript.ifBlank { voiceDiagnostics.lastRawTranscript }}\"",
                    style = MaterialTheme.typography.bodySmall,
                    color = BotHudPalette.TextPrimary
                )
            }
            if (voiceDiagnostics.pipelineLog.isNotEmpty()) {
                HorizontalDivider(color = BotHudPalette.Outline)
                Text(
                    text = "Pipeline Log (Latest First):",
                    style = MaterialTheme.typography.labelSmall,
                    color = BotHudPalette.CyanAccent
                )
                voiceDiagnostics.pipelineLog.take(8).forEach { entry ->
                    Text(
                        text = entry,
                        style = MaterialTheme.typography.labelSmall,
                        color = BotHudPalette.TextMuted
                    )
                }
            }
            OutlinedButton(onClick = onRefreshDiagnostics, modifier = Modifier.fillMaxWidth()) {
                Text("Refresh Voice Diagnostics", color = BotHudPalette.CyanAccent)
            }
        }

        // 4B. DEDICATED PERMISSIONS DASHBOARD
        SectionCard(title = "Permissions Dashboard (Live Status)") {
            permissions.forEach { perm ->
                val accent = when {
                    perm.isGranted -> Color(0xFF2DD4BF)
                    perm.status.contains("SETTINGS", true) -> BotHudPalette.Crimson
                    perm.status.contains("DENIED", true) -> BotHudPalette.Amber
                    else -> BotHudPalette.TextMuted
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = BotHudPalette.SurfaceRaised,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        StatusRow(perm.title, perm.status, accent)
                        Text(
                            text = perm.whyRequired,
                            style = MaterialTheme.typography.bodySmall,
                            color = BotHudPalette.TextMuted
                        )
                        if (perm.isRequestable) {
                            OutlinedButton(
                                onClick = { onRequestPermission(perm.permissionKey) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Request Permission", color = BotHudPalette.CyanAccent)
                            }
                        } else if (perm.permissionKey == "battery_optimization" && !perm.isGranted) {
                            OutlinedButton(
                                onClick = onOpenBatterySettings,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Open Battery Settings", color = BotHudPalette.Amber)
                            }
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = onOpenAppSettings,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Open Android App System Settings", color = BotHudPalette.CyanAccent)
            }
        }

        // 5. LANGUAGE & ACCESSIBILITY
        SectionCard(title = "Language & Privacy") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = settings.language == lang,
                        onClick = { onLanguageSelected(lang) },
                        label = { Text(lang.displayLabel) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BotHudPalette.CyanSoft,
                            selectedLabelColor = BotHudPalette.TextPrimary,
                            containerColor = BotHudPalette.SurfaceRaised,
                            labelColor = BotHudPalette.TextMuted
                        )
                    )
                }
            }
            HorizontalDivider(color = BotHudPalette.Outline)
            ToggleRow(
                title = "Save Local History",
                subtitle = "Disable to stop persisting new messages locally.",
                checked = settings.historyEnabled,
                onCheckedChange = onHistoryToggle
            )
            ToggleRow(
                title = "Reduce HUD Motion",
                subtitle = "Disables continuous orb & waveform animation.",
                checked = settings.reduceMotion,
                onCheckedChange = onReduceMotionToggle
            )
            HorizontalDivider(color = BotHudPalette.Outline)
            StatusRow(
                "INTERNET Permission",
                if (settings.networkMode == AssistantNetworkMode.OFFLINE) "OFF (0 CALLS)" else "HYBRID / HF ONLY",
                if (settings.networkMode == AssistantNetworkMode.OFFLINE) Color(0xFF2DD4BF) else BotHudPalette.Amber
            )
            StatusRow("Device RAM", ramStatusText, BotHudPalette.CyanAccent)
            StatusRow(
                "RECORD_AUDIO",
                if (micPermissionGranted) "GRANTED" else "NOT GRANTED",
                if (micPermissionGranted) BotHudPalette.Amber else BotHudPalette.TextMuted
            )
            StatusRow(
                "VoiceForegroundService",
                if (foregroundServiceRunning) "RUNNING" else "OFF",
                if (foregroundServiceRunning) BotHudPalette.CyanAccent else BotHudPalette.TextMuted
            )
        }

        SectionCard("12. Security & Privacy Shield") {
            Text(
                text = "Hardware-backed Keystore encryption, prompt-injection defense, rate limiting, and lock-screen action protection.",
                style = MaterialTheme.typography.bodySmall,
                color = BotHudPalette.TextMuted
            )
            ToggleRow(
                title = "Screen Security (FLAG_SECURE)",
                subtitle = "Blocks screenshots, screen recording, and recent-apps previews.",
                checked = settings.screenSecurityEnabled,
                onCheckedChange = onScreenSecurityToggle
            )
            ToggleRow(
                title = "Lock-Screen Action Protection",
                subtitle = "Blocks MEDIUM & HIGH risk actions while the device is locked.",
                checked = settings.lockScreenProtectionEnabled,
                onCheckedChange = onLockScreenProtectionToggle
            )
            HorizontalDivider(color = BotHudPalette.Outline)
            StatusRow("API Key Storage", "KEYSTORE AES-256-GCM", Color(0xFF2DD4BF))
            StatusRow("Prompt-Injection & URL Guard", "ACTIVE", Color(0xFF2DD4BF))
            StatusRow("Action Rate Limiter", "ACTIVE", Color(0xFF2DD4BF))
            StatusRow("Model Magic / SHA-256 Check", "ACTIVE", Color(0xFF2DD4BF))
        }
        Spacer(modifier = Modifier.height(10.dp))
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = BotHudPalette.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, BotHudPalette.Outline)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = BotHudPalette.CyanAccent,
                fontWeight = FontWeight.SemiBold
            )
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = BotHudPalette.TextPrimary,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = BotHudPalette.TextMuted
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StatusRow(label: String, value: String, accent: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = BotHudPalette.TextPrimary)
        HudStatusChip(label = value, accent = accent)
    }
}

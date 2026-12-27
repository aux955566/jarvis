package com.bot.assistant.feature.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.bot.assistant.core.domain.ActionProposal
import com.bot.assistant.core.domain.AssistantNetworkMode
import com.bot.assistant.core.domain.ChatMessage
import com.bot.assistant.core.domain.ConversationSummary
import com.bot.assistant.core.domain.MessageSender
import com.bot.assistant.core.domain.OperationMode
import com.bot.assistant.core.domain.OutputMode
import com.bot.assistant.feature.approvals.ApprovalCard
import com.bot.assistant.feature.hud.AssistantOrb
import com.bot.assistant.feature.hud.AssistantVisualState
import com.bot.assistant.feature.hud.BotHudPalette
import com.bot.assistant.feature.hud.HudStatusChip
import com.bot.assistant.feature.hud.HudWaveform

data class AssistantUiState(
    val appName: String = "JARVIS",
    val visualState: AssistantVisualState = AssistantVisualState.IDLE,
    val statusMessage: String = "Local ready • Hinglish",
    val operationMode: OperationMode = OperationMode.MANUAL,
    val networkMode: AssistantNetworkMode = AssistantNetworkMode.OFFLINE,
    val networkModeLabel: String = "Offline",
    val outputMode: OutputMode = OutputMode.TEXT_AND_VOICE,
    val activeEngineLabel: String = "No LLM",
    val llmHealthBadge: String = "LLM: OFF",
    val sttHealthBadge: String = "STT: CHECK",
    val ttsHealthBadge: String = "TTS: PIPER",
    val messages: List<ChatMessage> = emptyList(),
    val conversations: List<ConversationSummary> = emptyList(),
    val activeConversationId: String = ChatMessage.DEFAULT_CONVERSATION_ID,
    val activeConversationTitle: String = "General Chat",
    val inputText: String = "",
    val pendingProposal: ActionProposal? = null,
    val pendingProposalDigest: String = "",
    val approvalBusy: Boolean = false,
    val approvalError: String? = null,
    val reduceMotion: Boolean = false,
    val ttsEnabled: Boolean = true,
    val ttsAvailable: Boolean = false,
    val isSpeaking: Boolean = false,
    val isSpeechPaused: Boolean = false,
    val isListening: Boolean = false,
    val manualRecordingActive: Boolean = false,
    val foregroundServiceRunning: Boolean = false,
    val wakeWordEnabled: Boolean = false,
    val cloudEnabled: Boolean = false,
    val languageLabel: String = "Hinglish",
    val lastTranscript: String = "",
    val deviceLocked: Boolean = false,
    val voiceModalOpen: Boolean = false,
    val voiceErrorMessage: String = ""
)

@Composable
fun AssistantScreen(
    state: AssistantUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onQuickCommand: (String) -> Unit,
    onApprove: (proposalId: String, secondStepConfirmed: Boolean) -> Unit,
    onCancelProposal: (proposalId: String) -> Unit,
    onMicTapped: () -> Unit,
    onStopListening: () -> Unit,
    onSpeakLastReply: () -> Unit,
    onStopSpeaking: () -> Unit,
    onPauseResumeSpeech: () -> Unit = {},
    onOperationModeSelected: (OperationMode) -> Unit,
    onNetworkModeSelected: (AssistantNetworkMode) -> Unit,
    onOutputModeSelected: (OutputMode) -> Unit = {},
    onNewConversation: () -> Unit = {},
    onSelectConversation: (String) -> Unit = {},
    onRenameConversation: (String, String) -> Unit = { _, _ -> },
    onDeleteConversation: (String) -> Unit = {},
    onClearConversation: () -> Unit = {},
    onOpenVoiceModal: () -> Unit,
    onCloseVoiceModal: () -> Unit,
    onRunSelfCheckClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    if (state.voiceModalOpen) {
        val lastReply = state.messages.lastOrNull { it.sender == MessageSender.ASSISTANT }?.text.orEmpty()
        VoiceConversationModal(
            state = state,
            lastReplyText = lastReply,
            activeEngineBadge = state.activeEngineLabel,
            onMicTap = onMicTapped,
            onStopListening = onStopListening,
            onStopSpeaking = onStopSpeaking,
            onPauseResume = onPauseResumeSpeech,
            onReplayLast = onSpeakLastReply,
            onFixVoiceClick = {
                onCloseVoiceModal()
                onRunSelfCheckClick()
            },
            onDismiss = onCloseVoiceModal
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(BotHudPalette.Background)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header + Active Engine
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(state.appName, style = MaterialTheme.typography.headlineSmall, color = BotHudPalette.TextPrimary, fontWeight = FontWeight.Bold)
                Text(state.statusMessage, style = MaterialTheme.typography.labelSmall, color = BotHudPalette.TextMuted, maxLines = 1)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HudStatusChip(label = state.activeEngineLabel, accent = BotHudPalette.CyanAccent)
            }
        }

        // Live health status chips (tap to run self-test!)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AssistChip(
                onClick = onRunSelfCheckClick,
                label = { Text(state.llmHealthBadge, style = MaterialTheme.typography.labelSmall) },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = BotHudPalette.Surface,
                    labelColor = if (state.llmHealthBadge.contains("OK") || state.llmHealthBadge.contains("ON")) Color(0xFF2DD4BF) else BotHudPalette.Amber
                ),
                border = BorderStroke(1.dp, BotHudPalette.Outline)
            )
            AssistChip(
                onClick = onRunSelfCheckClick,
                label = { Text(state.sttHealthBadge, style = MaterialTheme.typography.labelSmall) },
                colors = AssistChipDefaults.assistChipColors(containerColor = BotHudPalette.Surface, labelColor = BotHudPalette.CyanAccent),
                border = BorderStroke(1.dp, BotHudPalette.Outline)
            )
            AssistChip(
                onClick = onRunSelfCheckClick,
                label = { Text(state.ttsHealthBadge, style = MaterialTheme.typography.labelSmall) },
                colors = AssistChipDefaults.assistChipColors(containerColor = BotHudPalette.Surface, labelColor = Color(0xFF2DD4BF)),
                border = BorderStroke(1.dp, BotHudPalette.Outline)
            )
            AssistChip(
                onClick = {
                    val modes = OutputMode.entries
                    val next = modes[(modes.indexOf(state.outputMode) + 1) % modes.size]
                    onOutputModeSelected(next)
                },
                label = { Text(state.outputMode.displayLabel, style = MaterialTheme.typography.labelSmall) },
                colors = AssistChipDefaults.assistChipColors(containerColor = BotHudPalette.Surface, labelColor = BotHudPalette.Amber),
                border = BorderStroke(1.dp, BotHudPalette.Outline)
            )
        }

        // Compact Multi-Conversation bar (New / Switch / Clear)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AssistChip(
                onClick = onNewConversation,
                label = { Text("+ New Chat", style = MaterialTheme.typography.labelSmall) },
                colors = AssistChipDefaults.assistChipColors(containerColor = BotHudPalette.CyanSoft.copy(alpha = 0.35f), labelColor = BotHudPalette.TextPrimary),
                border = BorderStroke(1.dp, BotHudPalette.CyanAccent.copy(alpha = 0.5f))
            )
            state.conversations.take(5).forEach { conv ->
                val active = conv.id == state.activeConversationId
                AssistChip(
                    onClick = { onSelectConversation(conv.id) },
                    label = { Text(conv.title.take(18), style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = if (active) BotHudPalette.CyanAccent else BotHudPalette.Surface,
                        labelColor = if (active) BotHudPalette.Background else BotHudPalette.TextMuted
                    ),
                    border = BorderStroke(1.dp, if (active) BotHudPalette.CyanAccent else BotHudPalette.Outline)
                )
            }
            if (state.messages.isNotEmpty()) {
                AssistChip(
                    onClick = onClearConversation,
                    label = { Text("Clear", style = MaterialTheme.typography.labelSmall) },
                    colors = AssistChipDefaults.assistChipColors(containerColor = BotHudPalette.Surface, labelColor = BotHudPalette.Crimson),
                    border = BorderStroke(1.dp, BotHudPalette.Outline)
                )
            }
        }

        // Mode Bars: MANUAL/AUTO + OFFLINE/HYBRID/ONLINE
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                modifier = Modifier.weight(1f),
                color = BotHudPalette.Surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, BotHudPalette.Outline)
            ) {
                Row(modifier = Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    OperationMode.entries.forEach { mode ->
                        val sel = state.operationMode == mode
                        Surface(
                            onClick = { onOperationModeSelected(mode) },
                            modifier = Modifier.weight(1f),
                            color = if (sel) Color(0xFF2DD4BF) else Color.Transparent,
                            shape = RoundedCornerShape(9.dp)
                        ) {
                            Box(modifier = Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    mode.displayLabel.uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (sel) BotHudPalette.Background else BotHudPalette.TextMuted
                                )
                            }
                        }
                    }
                }
            }
            Surface(
                modifier = Modifier.weight(1.35f),
                color = BotHudPalette.Surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, BotHudPalette.Outline)
            ) {
                Row(modifier = Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    AssistantNetworkMode.entries.forEach { nm ->
                        val sel = state.networkMode == nm
                        Surface(
                            onClick = { onNetworkModeSelected(nm) },
                            modifier = Modifier.weight(1f),
                            color = if (sel) BotHudPalette.CyanAccent else Color.Transparent,
                            shape = RoundedCornerShape(9.dp)
                        ) {
                            Box(modifier = Modifier.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    nm.displayLabel.uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (sel) BotHudPalette.Background else BotHudPalette.TextMuted
                                )
                            }
                        }
                    }
                }
            }
        }

        // HUD Orb & Voice Mode Button
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = BotHudPalette.Surface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, if (state.isListening || state.foregroundServiceRunning) BotHudPalette.CyanAccent else BotHudPalette.Outline)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AssistantOrb(state = state.visualState, reduceMotion = state.reduceMotion, size = 76.dp)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        HudWaveform(state = state.visualState, reduceMotion = state.reduceMotion, barCount = 14)
                        Button(
                            onClick = onOpenVoiceModal,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BotHudPalette.CyanSoft,
                                contentColor = BotHudPalette.TextPrimary
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Outlined.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Voice Chat Modal", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(
                        onClick = { if (state.isSpeaking) onStopSpeaking() else onSpeakLastReply() },
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = BotHudPalette.SurfaceRaised,
                            contentColor = if (state.isSpeaking) Color(0xFF2DD4BF) else BotHudPalette.CyanAccent
                        )
                    ) {
                        Icon(
                            if (state.isSpeaking) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                            contentDescription = "Speak or stop"
                        )
                    }
                }
                if (state.isListening || state.foregroundServiceRunning) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = onStopListening,
                        modifier = Modifier.fillMaxWidth().testTag("stop_listening_button"),
                        border = BorderStroke(1.dp, BotHudPalette.Crimson)
                    ) {
                        Icon(Icons.Outlined.Stop, contentDescription = null, tint = BotHudPalette.Crimson, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Stop Listening", color = BotHudPalette.Crimson)
                    }
                }
            }
        }

        if (state.pendingProposal != null) {
            ApprovalCard(
                proposal = state.pendingProposal,
                parameterDigest = state.pendingProposalDigest,
                isBusy = state.approvalBusy,
                error = state.approvalError,
                onApprove = onApprove,
                onCancel = onCancelProposal
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.messages.isEmpty()) {
                item {
                    Surface(
                        color = BotHudPalette.Surface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, BotHudPalette.Outline)
                    ) {
                        Text(
                            text = "Namaste. Main ${state.appName} hoon (${state.networkModeLabel} mode).\nKuch bhi bolein ya type karein — casual chat, jokes, 'type: hello', 'youtube lofi', 'torch on', ya 'Models & TTS' se Hugging Face LLM download karein.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = BotHudPalette.TextMuted,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }
            items(state.messages, key = { it.id }) { msg ->
                MessageBubble(message = msg, appName = state.appName)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                "kaise ho",
                "joke sunao",
                "type: hello world",
                "battery",
                "torch on",
                "25 * 4",
                "youtube lofi music",
                "google search AI news",
                "open camera",
                "note: buy milk",
                "alarm 7:30 am",
                "device status",
                "help"
            ).forEach { chip ->
                AssistChip(
                    onClick = { onQuickCommand(chip) },
                    label = { Text(chip, style = MaterialTheme.typography.labelSmall) },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = BotHudPalette.SurfaceRaised,
                        labelColor = BotHudPalette.TextPrimary
                    ),
                    border = BorderStroke(1.dp, BotHudPalette.Outline)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = { if (state.isListening) onStopListening() else onMicTapped() },
                modifier = Modifier
                    .size(46.dp)
                    .background(if (state.isListening) BotHudPalette.Crimson else BotHudPalette.SurfaceRaised, CircleShape)
                    .testTag("mic_button"),
                colors = IconButtonDefaults.iconButtonColors(contentColor = if (state.isListening) BotHudPalette.Background else BotHudPalette.CyanAccent)
            ) {
                Icon(if (state.isListening) Icons.Outlined.Stop else Icons.Outlined.Mic, contentDescription = "Mic")
            }

            OutlinedTextField(
                value = state.inputText,
                onValueChange = onInputChange,
                modifier = Modifier.weight(1f).testTag("command_input"),
                placeholder = { Text("Bolein ya type karein (anything)…", color = BotHudPalette.TextMuted) },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = BotHudPalette.Surface,
                    unfocusedContainerColor = BotHudPalette.Surface,
                    focusedTextColor = BotHudPalette.TextPrimary,
                    unfocusedTextColor = BotHudPalette.TextPrimary,
                    focusedBorderColor = BotHudPalette.CyanAccent,
                    unfocusedBorderColor = BotHudPalette.Outline
                )
            )

            IconButton(
                onClick = onSend,
                modifier = Modifier.size(46.dp).background(BotHudPalette.CyanAccent, CircleShape).testTag("send_command_button"),
                colors = IconButtonDefaults.iconButtonColors(contentColor = BotHudPalette.Background)
            ) {
                Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send")
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage, appName: String) {
    val isUser = message.sender == MessageSender.USER
    val isSystem = message.sender == MessageSender.SYSTEM
    val bg = when {
        isUser -> BotHudPalette.CyanSoft.copy(alpha = 0.38f)
        isSystem -> BotHudPalette.SurfaceRaised.copy(alpha = 0.7f)
        else -> BotHudPalette.Surface
    }
    val border = when {
        isUser -> BotHudPalette.CyanAccent.copy(alpha = 0.45f)
        isSystem -> BotHudPalette.Amber.copy(alpha = 0.35f)
        else -> BotHudPalette.Outline
    }
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 310.dp),
            color = bg,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, border)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(
                    when (message.sender) {
                        MessageSender.USER -> "You"
                        MessageSender.SYSTEM -> "Status / Policy"
                        MessageSender.ASSISTANT -> appName
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSystem) BotHudPalette.Amber else BotHudPalette.CyanAccent,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(message.text, style = MaterialTheme.typography.bodyMedium, color = BotHudPalette.TextPrimary)
            }
        }
    }
}

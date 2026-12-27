package com.bot.assistant.feature.assistant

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.bot.assistant.feature.hud.AssistantOrb
import com.bot.assistant.feature.hud.AssistantVisualState
import com.bot.assistant.feature.hud.BotHudPalette
import com.bot.assistant.feature.hud.HudStatusChip
import com.bot.assistant.feature.hud.HudWaveform

/**
 * Full-screen interactive Voice Conversation Modal for natural back-and-forth
 * speaking with JARVIS across Offline, Hybrid, and Online modes.
 */
@Composable
fun VoiceConversationModal(
    state: AssistantUiState,
    lastReplyText: String,
    activeEngineBadge: String,
    onMicTap: () -> Unit,
    onStopListening: () -> Unit,
    onStopSpeaking: () -> Unit,
    onPauseResume: (() -> Unit)? = null,
    onReplayLast: (() -> Unit)? = null,
    onFixVoiceClick: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF040811), Color(0xFF081224), Color(0xFF040811))
                    )
                )
                .padding(20.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Top bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HudStatusChip(label = state.networkModeLabel.uppercase(), accent = Color(0xFF2DD4BF))
                        HudStatusChip(label = activeEngineBadge, accent = BotHudPalette.CyanAccent)
                        HudStatusChip(label = state.visualState.label.uppercase(), accent = state.visualState.accent)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close voice mode", tint = BotHudPalette.TextPrimary)
                    }
                }

                // Center orb & conversation text
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.weight(1f).padding(vertical = 12.dp)
                ) {
                    Spacer(modifier = Modifier.weight(0.5f))
                    AssistantOrb(
                        state = state.visualState,
                        reduceMotion = state.reduceMotion,
                        size = 200.dp
                    )
                    HudWaveform(
                        state = state.visualState,
                        reduceMotion = state.reduceMotion,
                        barCount = 24
                    )
                    Text(
                        text = when {
                            state.isListening -> if (state.manualRecordingActive) "Recording… Stop dabakar bhejein" else "Sun raha hoon… Boliye"
                            state.visualState == AssistantVisualState.TRANSCRIBING -> "Audio transcribe ho raha hai…"
                            state.visualState == AssistantVisualState.GENERATING -> "Local LLM jawab likh raha hai…"
                            state.visualState == AssistantVisualState.THINKING -> "Soch raha hoon…"
                            state.isSpeaking -> if (state.isSpeechPaused) "Voice paused" else "JARVIS bol raha hai…"
                            state.voiceErrorMessage.isNotBlank() -> "Voice Input Error — Neeche Fix Dekhein"
                            else -> "Voice Mode Ready — Mic dabayein"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = if (state.voiceErrorMessage.isNotBlank() && !state.isListening) BotHudPalette.Amber else state.visualState.accent,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )

                    if (state.voiceErrorMessage.isNotBlank() && !state.isListening) {
                        Surface(
                            color = Color(0xFF2A1416),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, BotHudPalette.Crimson.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = state.voiceErrorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = BotHudPalette.TextPrimary,
                                    textAlign = TextAlign.Center
                                )
                                if (onFixVoiceClick != null) {
                                    Button(
                                        onClick = onFixVoiceClick,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = BotHudPalette.Amber,
                                            contentColor = BotHudPalette.Background
                                        )
                                    ) {
                                        Text("Fix / Download Whisper Tiny", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    if (state.lastTranscript.isNotBlank()) {
                        Surface(
                            color = BotHudPalette.SurfaceRaised,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, BotHudPalette.Outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "You: \"${state.lastTranscript}\"",
                                style = MaterialTheme.typography.bodyMedium,
                                color = BotHudPalette.TextPrimary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    if (lastReplyText.isNotBlank()) {
                        Surface(
                            color = BotHudPalette.Surface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, BotHudPalette.CyanAccent.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                        ) {
                            Text(
                                text = lastReplyText,
                                style = MaterialTheme.typography.bodyLarge,
                                color = BotHudPalette.TextPrimary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(14.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.weight(0.5f))
                }

                // Bottom controls
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (state.isSpeaking) {
                            if (onPauseResume != null) {
                                OutlinedButton(
                                    onClick = onPauseResume,
                                    border = BorderStroke(1.dp, BotHudPalette.CyanAccent)
                                ) {
                                    Text(if (state.isSpeechPaused) "Resume" else "Pause", color = BotHudPalette.CyanAccent)
                                }
                            }
                            OutlinedButton(
                                onClick = onStopSpeaking,
                                border = BorderStroke(1.dp, BotHudPalette.Amber)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.VolumeOff, contentDescription = null, tint = BotHudPalette.Amber)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Stop", color = BotHudPalette.Amber)
                            }
                        } else if (lastReplyText.isNotBlank() && onReplayLast != null) {
                            OutlinedButton(
                                onClick = onReplayLast,
                                border = BorderStroke(1.dp, BotHudPalette.CyanAccent)
                            ) {
                                Text("Replay", color = BotHudPalette.CyanAccent)
                            }
                        }

                        Button(
                            onClick = { if (state.isListening) onStopListening() else onMicTap() },
                            modifier = Modifier.size(76.dp),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (state.isListening) BotHudPalette.Crimson else BotHudPalette.CyanAccent,
                                contentColor = BotHudPalette.Background
                            )
                        ) {
                            Icon(
                                imageVector = if (state.isListening) Icons.Outlined.Stop else Icons.Outlined.Mic,
                                contentDescription = if (state.isListening) "Stop listening" else "Speak",
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }
                    Text(
                        text = "Cancel karne ke liye 'stop', 'cancel', ya 'rehne do' bolein",
                        style = MaterialTheme.typography.labelSmall,
                        color = BotHudPalette.TextMuted
                    )
                }
            }
        }
    }
}

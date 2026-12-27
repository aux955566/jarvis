package com.bot.assistant.feature.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bot.assistant.core.domain.AuditEvent
import com.bot.assistant.core.domain.ChatMessage
import com.bot.assistant.core.domain.NoteItem
import com.bot.assistant.core.domain.ReminderItem
import com.bot.assistant.core.domain.RiskLevel
import com.bot.assistant.core.domain.TimerItem
import com.bot.assistant.feature.hud.BotHudPalette
import com.bot.assistant.feature.hud.HudStatusChip
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun HistoryScreen(
    messages: List<ChatMessage>,
    auditEvents: List<AuditEvent>,
    reminders: List<ReminderItem>,
    timers: List<TimerItem>,
    notes: List<NoteItem>,
    onToggleReminder: (id: String, done: Boolean) -> Unit,
    onDeleteNote: (id: String) -> Unit,
    onClearAllHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showClearConfirm by remember { mutableStateOf(false) }
    val fmt = remember {
        DateTimeFormatter.ofPattern("dd MMM • HH:mm:ss").withZone(ZoneId.systemDefault())
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = BotHudPalette.Surface,
            title = { Text("Clear local history?", color = BotHudPalette.TextPrimary) },
            text = {
                Text(
                    "Deletes all stored conversations, audit logs, reminders, timers, and notes from this device.",
                    color = BotHudPalette.TextMuted
                )
            },
            confirmButton = {
                TextButton(onClick = { showClearConfirm = false; onClearAllHistory() }) {
                    Text("Delete All", color = BotHudPalette.Crimson)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("Cancel", color = BotHudPalette.TextPrimary)
                }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(BotHudPalette.Background)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Local History",
                style = MaterialTheme.typography.headlineSmall,
                color = BotHudPalette.TextPrimary,
                fontWeight = FontWeight.Bold
            )
            IconButton(onClick = { showClearConfirm = true }) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Clear all local history", tint = BotHudPalette.Crimson)
            }
        }

        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = BotHudPalette.Surface,
            contentColor = BotHudPalette.CyanAccent
        ) {
            listOf(
                "Chats (${messages.size})",
                "Notes (${notes.size})",
                "Tasks (${reminders.size + timers.size})",
                "Audit (${auditEvents.size})"
            ).forEachIndexed { i, title ->
                Tab(
                    selected = selectedTab == i,
                    onClick = { selectedTab = i },
                    text = { Text(title, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }

        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (selectedTab) {
                0 -> {
                    if (messages.isEmpty()) item { EmptyState("No saved messages yet.") }
                    else items(messages.reversed(), key = { it.id }) { msg ->
                        HistoryItemCard("${msg.sender.name} • ${fmt.format(msg.timestamp)}", msg.text, null, BotHudPalette.CyanAccent)
                    }
                }
                1 -> {
                    if (notes.isEmpty()) item { EmptyState("No notes saved yet. Try: note: buy milk") }
                    else items(notes, key = { it.id }) { note ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = BotHudPalette.Surface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, BotHudPalette.Outline)
                        ) {
                            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(fmt.format(note.createdAt), style = MaterialTheme.typography.labelSmall, color = BotHudPalette.TextMuted)
                                    Text(note.content, style = MaterialTheme.typography.bodyMedium, color = BotHudPalette.TextPrimary)
                                }
                                IconButton(onClick = { onDeleteNote(note.id) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete note", tint = BotHudPalette.Crimson)
                                }
                            }
                        }
                    }
                }
                2 -> {
                    if (reminders.isEmpty() && timers.isEmpty()) item { EmptyState("No reminders or timers yet.") }
                    else {
                        items(timers, key = { it.id }) { t ->
                            HistoryItemCard("Timer • ${t.label}", "Ends at ${fmt.format(t.endsAt)} (${t.durationSeconds}s)", "IN-APP", BotHudPalette.CyanAccent)
                        }
                        items(reminders, key = { it.id }) { rem ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = BotHudPalette.Surface,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, BotHudPalette.Outline)
                            ) {
                                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = rem.isDone, onCheckedChange = { onToggleReminder(rem.id, it) })
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(rem.title, style = MaterialTheme.typography.bodyMedium, color = BotHudPalette.TextPrimary, fontWeight = FontWeight.Medium)
                                        Text("Saved ${fmt.format(rem.createdAt)}", style = MaterialTheme.typography.labelSmall, color = BotHudPalette.TextMuted)
                                    }
                                }
                            }
                        }
                    }
                }
                3 -> {
                    if (auditEvents.isEmpty()) item { EmptyState("No audit events yet.") }
                    else items(auditEvents, key = { it.id }) { ev ->
                        val color = when (ev.risk) {
                            RiskLevel.CRITICAL -> BotHudPalette.Crimson
                            RiskLevel.HIGH -> Color(0xFFFB923C)
                            RiskLevel.MEDIUM -> BotHudPalette.Amber
                            else -> Color(0xFF2DD4BF)
                        }
                        HistoryItemCard("${ev.actionType} • ${fmt.format(ev.timestamp)}", ev.detail, ev.outcome, color)
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryItemCard(title: String, body: String, badge: String?, accent: Color) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = BotHudPalette.Surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, BotHudPalette.Outline)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.labelSmall, color = BotHudPalette.TextMuted)
                if (badge != null) HudStatusChip(label = badge, accent = accent)
            }
            Text(body, style = MaterialTheme.typography.bodyMedium, color = BotHudPalette.TextPrimary)
        }
    }
}

@Composable
private fun EmptyState(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = BotHudPalette.TextMuted, modifier = Modifier.padding(20.dp))
}

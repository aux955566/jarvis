package com.bot.assistant.feature.approvals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bot.assistant.core.domain.ActionProposal
import com.bot.assistant.core.domain.RiskLevel
import com.bot.assistant.feature.hud.BotHudPalette
import com.bot.assistant.feature.hud.HudStatusChip
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

data class ApprovalUiState(
    val proposal: ActionProposal? = null,
    val isBusy: Boolean = false,
    val error: String? = null
)

/**
 * Displays exact actionType, target, sorted parameters, disclosure, live expiry,
 * two-step confirmation for HIGH risk, permanent block for CRITICAL, and equally clear Cancel.
 */
@Composable
fun ApprovalCard(
    proposal: ActionProposal,
    parameterDigest: String,
    isBusy: Boolean,
    error: String?,
    onApprove: (proposalId: String, secondStepConfirmed: Boolean) -> Unit,
    onCancel: (proposalId: String) -> Unit,
    modifier: Modifier = Modifier,
    nowProvider: () -> Instant = { Instant.now() }
) {
    var remainingSeconds by remember(proposal.id) {
        mutableLongStateOf(
            Duration.between(nowProvider(), proposal.expiresAt).seconds.coerceAtLeast(0L)
        )
    }
    var secondStepChecked by remember(proposal.id) { mutableStateOf(false) }

    LaunchedEffect(proposal.id, proposal.expiresAt) {
        while (true) {
            val secs = Duration.between(nowProvider(), proposal.expiresAt).seconds.coerceAtLeast(0L)
            remainingSeconds = secs
            if (secs <= 0L) break
            delay(500L)
        }
    }

    val isCritical = proposal.risk == RiskLevel.CRITICAL
    val isHigh = proposal.risk == RiskLevel.HIGH
    val isExpired = remainingSeconds <= 0L

    val riskColor = when (proposal.risk) {
        RiskLevel.LOW -> Color(0xFF2DD4BF)
        RiskLevel.MEDIUM -> BotHudPalette.Amber
        RiskLevel.HIGH -> Color(0xFFFB923C)
        RiskLevel.CRITICAL -> BotHudPalette.Crimson
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("approval_card"),
        color = BotHudPalette.Surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, riskColor.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = when {
                            isCritical -> Icons.Outlined.Block
                            isHigh -> Icons.Outlined.WarningAmber
                            else -> Icons.Outlined.Shield
                        },
                        contentDescription = null,
                        tint = riskColor
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isCritical) "Action Blocked" else "Approval Required",
                        style = MaterialTheme.typography.titleMedium,
                        color = BotHudPalette.TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
                HudStatusChip(label = proposal.risk.name, accent = riskColor)
            }

            Text(
                text = proposal.summary,
                style = MaterialTheme.typography.bodyLarge,
                color = BotHudPalette.TextPrimary,
                fontWeight = FontWeight.Medium
            )

            DetailRow(label = "Action", value = proposal.actionType)
            DetailRow(label = "Target", value = proposal.target)

            if (proposal.parameters.isNotEmpty()) {
                HorizontalDivider(color = BotHudPalette.Outline)
                Text(
                    text = "Exact Parameters",
                    style = MaterialTheme.typography.labelMedium,
                    color = BotHudPalette.TextMuted
                )
                proposal.parameters.entries.sortedBy { it.key }.forEach { (k, v) ->
                    Text(
                        text = "$k = $v",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = BotHudPalette.CyanAccent,
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
            }

            HorizontalDivider(color = BotHudPalette.Outline)

            Text(
                text = proposal.disclosure,
                style = MaterialTheme.typography.bodySmall,
                color = BotHudPalette.TextMuted
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Digest: ${parameterDigest.take(12)}…",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = BotHudPalette.TextMuted
                )
                Text(
                    text = if (isExpired) "EXPIRED" else "Expires in ${remainingSeconds}s",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isExpired) BotHudPalette.Crimson else riskColor,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("approval_expiry")
                )
            }

            if (isCritical) {
                Surface(
                    color = BotHudPalette.Crimson.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, BotHudPalette.Crimson.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "Critical actions cannot be approved or automated inside Bot. Please perform this manually in the official app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = BotHudPalette.Crimson,
                        modifier = Modifier
                            .padding(10.dp)
                            .testTag("critical_blocked_banner")
                    )
                }
            } else if (isHigh) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "Two-step confirmation checkbox for high risk action" },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = secondStepChecked,
                        onCheckedChange = { secondStepChecked = it },
                        enabled = !isExpired && !isBusy,
                        modifier = Modifier.testTag("high_risk_checkbox")
                    )
                    Text(
                        text = "I verified the exact recipient, target, and content above (Step 1 of 2).",
                        style = MaterialTheme.typography.bodySmall,
                        color = BotHudPalette.TextPrimary
                    )
                }
            }

            if (error != null) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = BotHudPalette.Crimson
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { onCancel(proposal.id) },
                    enabled = !isBusy,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("approval_cancel_button"),
                    border = BorderStroke(1.dp, BotHudPalette.TextMuted)
                ) {
                    Text(text = if (isCritical) "Dismiss" else "Cancel", color = BotHudPalette.TextPrimary)
                }

                if (!isCritical) {
                    val canApprove = !isBusy && !isExpired && (!isHigh || secondStepChecked)
                    Button(
                        onClick = { onApprove(proposal.id, isHigh && secondStepChecked) },
                        enabled = canApprove,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("approval_approve_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = riskColor,
                            contentColor = BotHudPalette.Background
                        )
                    ) {
                        Text(
                            text = if (isHigh) "Confirm & Open" else "Approve",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = BotHudPalette.TextMuted
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = BotHudPalette.TextPrimary,
            fontWeight = FontWeight.Medium
        )
    }
}

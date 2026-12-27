package com.bot.assistant.feature.hud

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sin

enum class AssistantVisualState(val label: String, val accent: Color) {
    IDLE("Local Ready", Color(0xFF22D3EE)),
    LISTENING("Listening", Color(0xFF38BDF8)),
    TRANSCRIBING("Transcribing", Color(0xFF818CF8)),
    THINKING("Thinking", Color(0xFF67E8F9)),
    GENERATING("Generating", Color(0xFF22D3EE)),
    SPEAKING("Speaking", Color(0xFF2DD4BF)),
    APPROVAL_REQUIRED("Approval Needed", Color(0xFFFBBF24)),
    OFFLINE_MODEL_MISSING("No Local LLM", Color(0xFFA78BFA)),
    ERROR("Error", Color(0xFFF87171))
}

object BotHudPalette {
    val Background = Color(0xFF060B14)
    val Surface = Color(0xFF0D1626)
    val SurfaceRaised = Color(0xFF132036)
    val CyanAccent = Color(0xFF22D3EE)
    val CyanSoft = Color(0xFF0E7490)
    val Amber = Color(0xFFFBBF24)
    val Crimson = Color(0xFFF87171)
    val TextPrimary = Color(0xFFE6F4FA)
    val TextMuted = Color(0xFF8CA3B8)
    val Outline = Color(0xFF1E324D)
}

@Composable
fun AssistantOrb(
    state: AssistantVisualState,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 156.dp
) {
    val accent = state.accent
    val transition = rememberInfiniteTransition(label = "hud_orb")

    val rotation by if (!reduceMotion) {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (state == AssistantVisualState.THINKING) 2600 else 9500, easing = LinearEasing)
            ),
            label = "orb_rotation"
        )
    } else {
        androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    }

    val pulse by if (!reduceMotion) {
        transition.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = when (state) {
                        AssistantVisualState.SPEAKING, AssistantVisualState.LISTENING -> 650
                        AssistantVisualState.APPROVAL_REQUIRED -> 900
                        else -> 2200
                    },
                    easing = FastOutSlowInEasing
                ),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orb_pulse"
        )
    } else {
        androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    }

    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "Bot assistant orb status: ${state.label}" },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val minDim = this.size.minDimension
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val baseRadius = minDim * 0.42f

            // Ambient radial glow (UI visual effect only).
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.28f * pulse), Color.Transparent),
                    center = center,
                    radius = minDim * 0.50f
                ),
                radius = minDim * 0.50f,
                center = center
            )

            // Outer segmented telemetry arc.
            rotate(degrees = rotation, pivot = center) {
                val strokeWidth = minDim * 0.022f
                val arcSize = Size(baseRadius * 2.15f, baseRadius * 2.15f)
                val topLeft = Offset(center.x - arcSize.width / 2f, center.y - arcSize.height / 2f)
                for (i in 0 until 3) {
                    drawArc(
                        color = accent.copy(alpha = 0.72f),
                        startAngle = i * 120f + 12f,
                        sweepAngle = 72f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                }
            }

            // Counter-rotating inner ring.
            rotate(degrees = -rotation * 1.4f, pivot = center) {
                val innerArc = Size(baseRadius * 1.62f, baseRadius * 1.62f)
                val topLeft = Offset(center.x - innerArc.width / 2f, center.y - innerArc.height / 2f)
                drawArc(
                    color = accent.copy(alpha = 0.45f),
                    startAngle = 30f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = innerArc,
                    style = Stroke(width = minDim * 0.015f, cap = StrokeCap.Round)
                )
                drawArc(
                    color = accent.copy(alpha = 0.45f),
                    startAngle = 210f,
                    sweepAngle = 120f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = innerArc,
                    style = Stroke(width = minDim * 0.015f, cap = StrokeCap.Round)
                )
            }

            // Core glowing sphere.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.85f), accent, accent.copy(alpha = 0.25f)),
                    center = Offset(center.x - baseRadius * 0.14f, center.y - baseRadius * 0.14f),
                    radius = baseRadius * 0.92f * pulse
                ),
                radius = baseRadius * 0.56f * pulse,
                center = center
            )

            // Fine outline ring.
            drawCircle(
                color = accent.copy(alpha = 0.9f),
                radius = baseRadius * 0.68f,
                center = center,
                style = Stroke(width = minDim * 0.008f)
            )
        }
    }
}

@Composable
fun HudWaveform(
    state: AssistantVisualState,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    barCount: Int = 18
) {
    val active = state == AssistantVisualState.SPEAKING ||
        state == AssistantVisualState.LISTENING ||
        state == AssistantVisualState.THINKING

    val phase by if (!reduceMotion && active) {
        rememberInfiniteTransition(label = "hud_wave").animateFloat(
            initialValue = 0f,
            targetValue = (Math.PI * 2).toFloat(),
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
            label = "wave_phase"
        )
    } else {
        androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0.5f) }
    }

    Row(
        modifier = modifier
            .height(24.dp)
            .semantics { contentDescription = if (active) "Audio waveform active" else "Audio waveform idle" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        repeat(barCount) { idx ->
            val amp = if (active && !reduceMotion) {
                0.28f + 0.72f * abs(sin(phase + idx * 0.55f))
            } else if (active) {
                0.65f
            } else {
                0.18f + 0.14f * abs(sin(idx * 0.7f))
            }
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height((22 * amp).dp)
                    .background(state.accent.copy(alpha = if (active) 0.92f else 0.45f), RoundedCornerShape(2.dp))
            )
        }
    }
}

@Composable
fun HudStatusChip(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = accent.copy(alpha = 0.12f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(accent, CircleShape)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

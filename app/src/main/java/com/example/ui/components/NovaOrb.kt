package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.domain.model.OrbState
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.ElectricVioletLight
import com.example.ui.theme.NovaCyan
import com.example.ui.theme.NovaCyanLight
import com.example.ui.theme.NovaError
import com.example.ui.theme.NovaErrorSoft
import com.example.ui.theme.NovaSurfaceElevated
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Multi-state futuristic animated AI Orb rendered cleanly via Compose Canvas:
 * - IDLE: Slow luminous breathing aura + drifting star core
 * - LISTENING: Dynamic audio-reactive radial waveform reacting to live mic RMS
 * - THINKING: Rotating dual energy rings + orbiting particle constellation
 * - SPEAKING: Synchronized harmonic wave rings pulsing with TTS output
 * - ERROR: High-contrast amber/red warning ring pulse
 */
@Composable
fun NovaOrb(
    state: OrbState,
    audioLevel: Float,
    modifier: Modifier = Modifier,
    size: Dp = 240.dp,
    onClick: (() -> Unit)? = null
) {
    val infinite = rememberInfiniteTransition(label = "nova_orb_transition")

    val breathe by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    val fastRotation by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "fast_rot"
    )

    val slowRotation by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "slow_rot"
    )

    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    val smoothLevel by animateFloatAsState(
        targetValue = audioLevel.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 420f),
        label = "smooth_audio_level"
    )

    val orbDescription = when (state) {
        OrbState.IDLE -> "NOVA AI orb idle. Tap to start speaking."
        OrbState.LISTENING -> "NOVA AI is listening to your voice. Tap to stop."
        OrbState.THINKING -> "NOVA AI is thinking."
        OrbState.SPEAKING -> "NOVA AI is speaking. Tap to interrupt."
        OrbState.ERROR -> "NOVA AI encountered an error. Tap to retry."
    }

    val clickableModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(size)
            .testTag("nova_orb")
            .semantics { contentDescription = orbDescription }
            .then(clickableModifier),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val baseRadius = (this.size.minDimension / 2f) * 0.50f

            val (primaryColor, secondaryColor, accentColor) = when (state) {
                OrbState.IDLE -> Triple(ElectricViolet, NovaCyan, ElectricVioletLight)
                OrbState.LISTENING -> Triple(NovaCyan, ElectricViolet, NovaCyanLight)
                OrbState.THINKING -> Triple(ElectricVioletLight, NovaCyan, ElectricViolet)
                OrbState.SPEAKING -> Triple(NovaCyanLight, ElectricVioletLight, NovaCyan)
                OrbState.ERROR -> Triple(NovaError, NovaErrorSoft, Color(0xFFF59E0B))
            }

            // 1. Ambient atmospheric outer halo
            val haloScale = when (state) {
                OrbState.IDLE -> 1.55f + (breathe * 0.16f)
                OrbState.LISTENING -> 1.60f + (smoothLevel * 0.34f)
                OrbState.THINKING -> 1.65f + (breathe * 0.12f)
                OrbState.SPEAKING -> 1.62f + (smoothLevel * 0.32f)
                OrbState.ERROR -> 1.55f + (breathe * 0.18f)
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = if (state == OrbState.ERROR) 0.34f else 0.28f),
                        secondaryColor.copy(alpha = 0.10f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = baseRadius * haloScale
                ),
                radius = baseRadius * haloScale,
                center = center
            )

            // 2. State-specific outer geometry
            when (state) {
                OrbState.IDLE -> drawIdleRings(center, baseRadius, breathe, slowRotation, primaryColor, secondaryColor)
                OrbState.LISTENING -> drawListeningWaveform(center, baseRadius, phase, smoothLevel, primaryColor, secondaryColor)
                OrbState.THINKING -> drawThinkingParticles(center, baseRadius, fastRotation, slowRotation, primaryColor, secondaryColor, accentColor)
                OrbState.SPEAKING -> drawSpeakingHarmonics(center, baseRadius, phase, smoothLevel, primaryColor, secondaryColor, accentColor)
                OrbState.ERROR -> drawErrorPulse(center, baseRadius, breathe, primaryColor, accentColor)
            }

            // 3. Core glass sphere
            val coreScale = when (state) {
                OrbState.IDLE -> 0.88f + breathe * 0.045f
                OrbState.LISTENING -> 0.90f + smoothLevel * 0.11f
                OrbState.THINKING -> 0.86f + breathe * 0.03f
                OrbState.SPEAKING -> 0.91f + smoothLevel * 0.12f
                OrbState.ERROR -> 0.88f + breathe * 0.04f
            }
            val coreRadius = baseRadius * coreScale
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.38f),
                        primaryColor.copy(alpha = 0.28f),
                        NovaSurfaceElevated.copy(alpha = 0.96f),
                        Color(0xFF0A0C14)
                    ),
                    center = center - Offset(coreRadius * 0.22f, coreRadius * 0.22f),
                    radius = coreRadius * 1.2f
                ),
                radius = coreRadius,
                center = center
            )

            // Crisp luminous border ring around core
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(primaryColor, secondaryColor, accentColor, primaryColor),
                    center = center
                ),
                radius = coreRadius,
                center = center,
                style = Stroke(width = 2.6.dp.toPx())
            )

            // 4. Inner four-point spark symbol
            drawNovaSpark(
                center = center,
                radius = coreRadius * (0.28f + if (state == OrbState.SPEAKING || state == OrbState.LISTENING) smoothLevel * 0.10f else breathe * 0.05f),
                color = if (state == OrbState.ERROR) NovaErrorSoft else Color.White,
                rotationDeg = if (state == OrbState.THINKING) fastRotation * 0.5f else 0f
            )
        }
    }
}

private fun DrawScope.drawIdleRings(
    center: Offset,
    radius: Float,
    breathe: Float,
    rotation: Float,
    primary: Color,
    secondary: Color
) {
    rotate(degrees = rotation, pivot = center) {
        drawArc(
            color = primary.copy(alpha = 0.45f),
            startAngle = 0f,
            sweepAngle = 210f,
            useCenter = false,
            topLeft = Offset(center.x - radius * 1.18f, center.y - radius * 1.18f),
            size = androidx.compose.ui.geometry.Size(radius * 2.36f, radius * 2.36f),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
        drawArc(
            color = secondary.copy(alpha = 0.40f),
            startAngle = 180f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(center.x - radius * (1.28f + breathe * 0.04f), center.y - radius * (1.28f + breathe * 0.04f)),
            size = androidx.compose.ui.geometry.Size(radius * (2.56f + breathe * 0.08f), radius * (2.56f + breathe * 0.08f)),
            style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

private fun DrawScope.drawListeningWaveform(
    center: Offset,
    radius: Float,
    phase: Float,
    audioLevel: Float,
    primary: Color,
    secondary: Color
) {
    val barCount = 48
    val innerR = radius * 1.07f
    val maxBarLen = radius * (0.34f + audioLevel * 0.46f)
    for (i in 0 until barCount) {
        val angle = (i.toFloat() / barCount) * 2f * PI.toFloat()
        val wave = (sin(angle * 4f + phase * 2.2f) * 0.5f + 0.5f) *
            (cos(angle * 2f - phase) * 0.35f + 0.65f)
        val barLen = (8.dp.toPx() + maxBarLen * wave * (0.32f + audioLevel * 0.9f))
        val start = Offset(
            center.x + cos(angle) * innerR,
            center.y + sin(angle) * innerR
        )
        val end = Offset(
            center.x + cos(angle) * (innerR + barLen),
            center.y + sin(angle) * (innerR + barLen)
        )
        val color = if (i % 2 == 0) primary else secondary
        drawLine(
            color = color.copy(alpha = 0.65f + 0.35f * wave),
            start = start,
            end = end,
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

private fun DrawScope.drawThinkingParticles(
    center: Offset,
    radius: Float,
    fastRotation: Float,
    slowRotation: Float,
    primary: Color,
    secondary: Color,
    accent: Color
) {
    // Rotating dashed/arc orbital tracks
    rotate(degrees = fastRotation, pivot = center) {
        drawArc(
            color = secondary.copy(alpha = 0.85f),
            startAngle = 0f,
            sweepAngle = 95f,
            useCenter = false,
            topLeft = Offset(center.x - radius * 1.24f, center.y - radius * 1.24f),
            size = androidx.compose.ui.geometry.Size(radius * 2.48f, radius * 2.48f),
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
        )
        drawArc(
            color = primary.copy(alpha = 0.78f),
            startAngle = 180f,
            sweepAngle = 110f,
            useCenter = false,
            topLeft = Offset(center.x - radius * 1.24f, center.y - radius * 1.24f),
            size = androidx.compose.ui.geometry.Size(radius * 2.48f, radius * 2.48f),
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
        )
    }

    // Orbiting particle constellation
    val particleCount = 14
    for (i in 0 until particleCount) {
        val baseAngle = (i.toFloat() / particleCount) * 360f
        val orbitDir = if (i % 2 == 0) fastRotation else slowRotation
        val rad = ((baseAngle + orbitDir) * PI / 180.0).toFloat()
        val dist = radius * (if (i % 3 == 0) 1.44f else 1.16f + (i % 2) * 0.14f)
        val dotCenter = Offset(center.x + cos(rad) * dist, center.y + sin(rad) * dist)
        val dotRadius = (if (i % 3 == 0) 4.dp else 2.5.dp).toPx()
        val dotColor = when (i % 3) {
            0 -> secondary
            1 -> accent
            else -> primary
        }
        drawCircle(
            color = dotColor.copy(alpha = 0.9f),
            radius = dotRadius,
            center = dotCenter
        )
    }
}

private fun DrawScope.drawSpeakingHarmonics(
    center: Offset,
    radius: Float,
    phase: Float,
    audioLevel: Float,
    primary: Color,
    secondary: Color,
    accent: Color
) {
    val activeAmp = (0.35f + audioLevel * 0.65f)
    listOf(Triple(1.12f, primary, 2.8f), Triple(1.26f, secondary, 2.0f), Triple(1.40f, accent, 1.4f)).forEachIndexed { idx, (scale, color, strokeDp) ->
        val path = Path()
        val steps = 72
        for (i in 0..steps) {
            val theta = (i.toFloat() / steps) * 2f * PI.toFloat()
            val harmonic = sin(theta * (3 + idx) + phase * (1.8f + idx * 0.4f)) * 0.08f * activeAmp
            val r = radius * (scale + harmonic)
            val x = center.x + cos(theta) * r
            val y = center.y + sin(theta) * r
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(
            path = path,
            color = color.copy(alpha = 0.85f - idx * 0.22f),
            style = Stroke(width = strokeDp.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

private fun DrawScope.drawErrorPulse(
    center: Offset,
    radius: Float,
    breathe: Float,
    primary: Color,
    accent: Color
) {
    val pulseR = radius * (1.15f + breathe * 0.22f)
    drawCircle(
        color = primary.copy(alpha = 0.72f - breathe * 0.3f),
        radius = pulseR,
        center = center,
        style = Stroke(width = 3.dp.toPx())
    )
    drawCircle(
        color = accent.copy(alpha = 0.45f),
        radius = radius * 1.32f,
        center = center,
        style = Stroke(width = 1.6.dp.toPx())
    )
}

private fun DrawScope.drawNovaSpark(
    center: Offset,
    radius: Float,
    color: Color,
    rotationDeg: Float
) {
    rotate(degrees = rotationDeg, pivot = center) {
        val inner = radius * 0.28f
        val path = Path().apply {
            moveTo(center.x, center.y - radius)
            quadraticTo(center.x + inner * 0.5f, center.y - inner * 0.5f, center.x + radius, center.y)
            quadraticTo(center.x + inner * 0.5f, center.y + inner * 0.5f, center.x, center.y + radius)
            quadraticTo(center.x - inner * 0.5f, center.y + inner * 0.5f, center.x - radius, center.y)
            quadraticTo(center.x - inner * 0.5f, center.y - inner * 0.5f, center.x, center.y - radius)
            close()
        }
        drawPath(path = path, color = color)
    }
}

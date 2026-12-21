package com.alpha.assistant.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.res.vectorResource
import com.alpha.assistant.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal enum class ResonanceState { Ready, Listening, Preparing, Speaking, Working, Waiting, Unavailable }

/** The neighboring text names the state. Read audio in the draw phase and never interpolate across a stop. */
@Composable internal fun Resonance(
    modifier: Modifier,
    state: ResonanceState = ResonanceState.Ready,
    context: ResonanceContext = ResonanceContext.Chat,
    tint: Color? = null,
    signal: () -> Float = { 0f },
) {
    val vector = ImageVector.vectorResource(R.drawable.ic_alpha)
    val shapes = remember(vector) {
        vector.root.map { PathParser().addPathNodes((it as VectorPath).pathData).toPath() }
    }
    val dark = isSystemInDarkTheme()
    val color = tint ?: context.ink(dark)
    val glow = if (dark) AlphaStyle.voiceGlowDark else AlphaStyle.voiceGlow
    val hasParticle = state == ResonanceState.Preparing || state == ResonanceState.Working
    val audio = state == ResonanceState.Listening || state == ResonanceState.Speaking
    val moving = (hasParticle || audio) && motionEnabled()
    val phase = if (moving && hasParticle) rememberInfiniteTransition(label = "Resonance").animateFloat(
        0f, (2 * PI).toFloat(), infiniteRepeatable(tween(4480, easing = LinearEasing)), label = "Task",
    ) else null
    Canvas(modifier) {
        val fit = minOf(size.width / vector.viewportWidth, size.height / vector.viewportHeight)
        val level = if (moving && audio) signal().coerceIn(0f, 1f) else 0f
        val angle = phase?.value ?: 0f
        if (level > 0f) drawCircle(glow.copy(alpha = 0.13f * level), size.minDimension / 2)
        translate((size.width - vector.viewportWidth * fit) / 2, (size.height - vector.viewportHeight * fit) / 2) {
            scale(fit, fit, Offset.Zero) {
                // The motion reference changes stroke height around a fixed slant. Never synthesize an audio envelope.
                for (i in 0..3) {
                    val middle = when (i) { 0 -> 75f; 1, 3 -> 65f; else -> 53f }
                    val amount = when {
                        phase != null && state == ResonanceState.Preparing -> 0.035f * cos(2 * angle - i * 0.55f)
                        phase != null -> 0.03f * cos(angle - i * 0.55f)
                        state == ResonanceState.Speaking -> 0.14f * level
                        else -> 0.07f * level
                    }
                    val pivot = if (audio) middle - 17f else middle - 32f
                    scale(1f, 1f + amount, Offset(60f, pivot)) { drawPath(shapes[i], color) }
                }
                if (hasParticle) {
                    val working = state == ResonanceState.Working && phase != null
                    val arc = if (working) sin(angle / 2f) else 0f
                    translate(left = 4f - 16.5f * arc * arc, top = if (working) -3f - 27.5f * arc else -2f * sin(angle)) {
                        drawPath(shapes.last(), color)
                    }
                }
            }
        }
    }
}

@Composable internal fun motionEnabled(): Boolean {
    var enabled by remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    DisposableEffect(Unit) {
        val listener = ValueAnimator.DurationScaleChangeListener { enabled = it > 0f }
        ValueAnimator.registerDurationScaleChangeListener(listener)
        onDispose { ValueAnimator.unregisterDurationScaleChangeListener(listener) }
    }
    return enabled
}

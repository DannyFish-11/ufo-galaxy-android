package com.wangzan101.mika.capsule

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme

private val EdgeRingStroke = 2.dp
private const val EDGE_SPIN_MS = 1_200
private const val EDGE_BREATHE_MS = 1_600

/**
 * A genuinely half-width window: the invisible half cannot block the app underneath.
 * When [running] is true, renders a restrained accent rim glow and flowing arc that stays clear
 * even when the glass body fades to idle [alpha], matching the expanded ball's running ring.
 */
@Composable
fun CapsuleEdgeContent(
    side: DockSide,
    alpha: Float,
    running: Boolean = false,
    onReveal: () -> Unit,
) {
    val colors = MikaTheme.colors
    val reveal = stringResource(R.string.capsule_edge_reveal)
    Box(
        Modifier.width(20.dp).padding(vertical = 8.dp).height(40.dp)
            .testTag("capsule-edge").clipToBounds()
            .clickable(role = Role.Button, onClickLabel = reveal, onClick = onReveal)
            .semantics { contentDescription = reveal },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize().alpha(alpha), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(if (side == DockSide.Left) 0f else size.width, size.height / 2)
                drawCircle(colors.glass, radius = size.height / 2, center = center)
                if (!running) {
                    drawCircle(colors.ink2, radius = size.height / 2 - 1.dp.toPx(), center = center, style = Stroke(1.dp.toPx()))
                }
            }
            Icon(
                MikaIcons.Chevron,
                null,
                Modifier.size(12.dp).graphicsLayer { rotationZ = if (side == DockSide.Right) 180f else 0f },
                tint = colors.ink,
            )
        }
        if (running) {
            RunningEdgeGlow(side, Modifier.fillMaxSize())
        }
    }
}

/**
 * 贴边半圆的执行中光效:严格画在半圆半径以内,不溢出裁切;
 * 正常动效下沿弧边流转一段柔和强调色流光并伴随轻微内缘呼吸光,减弱动效时停为静态强调色弧边与柔光。
 */
@Composable
private fun RunningEdgeGlow(side: DockSide, modifier: Modifier = Modifier) {
    val colors = MikaTheme.colors
    val animate = !MikaTheme.reduceMotion
    val angleState: State<Float>?
    val pulseState: State<Float>?
    if (animate) {
        val transition = rememberInfiniteTransition(label = "capsule-edge-running")
        angleState = transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(EDGE_SPIN_MS, easing = LinearEasing)),
            label = "capsule-edge-spin",
        )
        pulseState = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(EDGE_BREATHE_MS, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "capsule-edge-breathe",
        )
    } else {
        angleState = null
        pulseState = null
    }
    val accent = colors.accent
    val isDark = colors.isDark
    Spacer(
        modifier
            .testTag("capsule-edge-running")
            .drawWithCache {
                val radius = size.height / 2f
                if (radius <= 0f) return@drawWithCache onDrawBehind {}
                val center = Offset(if (side == DockSide.Left) 0f else size.width, radius)
                val stroke = EdgeRingStroke.toPx()
                val rimRadius = (radius - stroke / 2f).coerceAtLeast(0f)
                val rimStyle = Stroke(stroke)
                val innerGlow = Brush.radialGradient(
                    0.00f to Color.Transparent,
                    0.52f to Color.Transparent,
                    0.78f to accent.copy(alpha = 0.40f),
                    1.00f to accent,
                    center = center,
                    radius = radius,
                )
                val trackColor = accent.copy(alpha = if (isDark) 0.34f else 0.26f)
                val sweep = if (animate) {
                    Brush.sweepGradient(
                        0.00f to Color.Transparent,
                        0.42f to Color.Transparent,
                        0.68f to accent.copy(alpha = 0.45f),
                        0.86f to accent,
                        0.95f to accent.copy(alpha = 0.55f),
                        1.00f to Color.Transparent,
                        center = center,
                    )
                } else null
                val minGlow = if (isDark) 0.20f else 0.14f
                val maxGlow = if (isDark) 0.38f else 0.28f
                val stillGlow = if (isDark) 0.28f else 0.22f
                onDrawBehind {
                    val glowAlpha = if (pulseState != null) {
                        minGlow + (maxGlow - minGlow) * pulseState.value
                    } else {
                        stillGlow
                    }
                    drawCircle(innerGlow, radius = radius, center = center, alpha = glowAlpha)
                    if (sweep != null && angleState != null) {
                        drawCircle(trackColor, radius = rimRadius, center = center, style = rimStyle)
                        rotate(degrees = angleState.value, pivot = center) {
                            drawCircle(sweep, radius = rimRadius, center = center, style = rimStyle)
                        }
                    } else {
                        drawCircle(accent, radius = rimRadius, center = center, style = rimStyle)
                    }
                }
            },
    )
}

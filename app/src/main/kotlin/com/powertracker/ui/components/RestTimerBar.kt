package com.powertracker.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.powertracker.ui.theme.LocalMotion
import com.powertracker.ui.theme.PowertrackerTheme
import com.powertracker.ui.theme.Space

/** 108 → "1:48". */
fun formatClock(seconds: Int): String = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

/**
 * The rest countdown docked above the bottom bar: time left in big figures, an accent line along the
 * top edge that empties as the rest runs out, and −30 s / +30 s / Skip.
 */
@Composable
fun RestTimerBar(
    remainingSec: Int,
    totalSec: Int,
    onSubtractThirty: () -> Unit,
    onAddThirty: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val pt = PowertrackerTheme.colors
    val motion = LocalMotion.current
    val accent = pt.accentText
    val track = scheme.surfaceContainerHighest
    val fraction = if (totalSec > 0) (remainingSec.toFloat() / totalSec).coerceIn(0f, 1f) else 0f
    val finalTen = remainingSec in 1..10
    val ready = remainingSec <= 0 && totalSec > 0
    val barColor = if (ready) pt.success else accent
    val clockColor = when {
        ready -> pt.success
        finalTen -> accent
        else -> scheme.onSurface
    }

    // Final 10 seconds: subtle breathing glow along the bar so you can catch it from the gym floor.
    val breath = if (finalTen && motion) {
        val transition = rememberInfiniteTransition(label = "rest-breathe")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "rest-breathe-value",
        )
        value
    } else {
        0.5f
    }

    // 0:00 ready pulse: clean green double pulse.
    val readyScale = remember { Animatable(1f) }
    LaunchedEffect(ready, motion) {
        if (ready && motion) {
            repeat(2) {
                readyScale.animateTo(1.015f, tween(durationMillis = 360, easing = FastOutSlowInEasing))
                readyScale.animateTo(1f, tween(durationMillis = 540, easing = FastOutSlowInEasing))
            }
        } else {
            readyScale.snapTo(1f)
        }
    }

    val shape = MaterialTheme.shapes.large
    val border = when {
        ready -> BorderStroke(2.dp, pt.success)
        finalTen -> BorderStroke((1.5f + 0.5f * breath).dp, accent.copy(alpha = 0.45f + 0.40f * breath))
        else -> null
    }
    val glowModifier = if (ready || finalTen) {
        val glowColor = if (ready) pt.success else accent
        val glowAlpha = if (ready) 0.34f else 0.14f + 0.18f * breath
        Modifier.drawBehind {
            val radius = CornerRadius(16.dp.toPx())
            // Two soft outer rings simulate the web's radial glow without relying on API-specific shadow colors.
            drawRoundRect(
                color = glowColor.copy(alpha = glowAlpha * 0.45f),
                topLeft = Offset(-4.dp.toPx(), -4.dp.toPx()),
                size = Size(size.width + 8.dp.toPx(), size.height + 8.dp.toPx()),
                cornerRadius = radius,
                style = Stroke(width = 6.dp.toPx()),
            )
            drawRoundRect(
                color = glowColor.copy(alpha = glowAlpha),
                topLeft = Offset(-1.5.dp.toPx(), -1.5.dp.toPx()),
                size = Size(size.width + 3.dp.toPx(), size.height + 3.dp.toPx()),
                cornerRadius = radius,
                style = Stroke(width = 3.dp.toPx()),
            )
        }
    } else {
        Modifier
    }

    // Its own layer over the card it docks on: the card shadow and highlight, with a breathing/ready glow when active.
    Surface(
        modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = readyScale.value
                scaleY = readyScale.value
            }
            .then(glowModifier)
            .cardShadow(shape),
        color = scheme.surfaceContainerHigh,
        shape = shape,
        border = border,
    ) {
        Row(
            Modifier
                .cardHighlight(shape)
                .drawBehind {
                    val h = 4.dp.toPx()
                    drawRect(track, Offset.Zero, Size(size.width, h))
                    drawRect(barColor, Offset.Zero, Size(size.width * (if (ready) 1f else fraction), h))
                }
                .padding(start = Space.l, end = Space.s, top = Space.m, bottom = Space.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = "Rest, ${formatClock(remainingSec)} left" }) {
                Eyebrow(if (ready) "Ready" else if (finalTen) "Almost up" else "Rest")
                Text(formatClock(remainingSec), style = MaterialTheme.typography.displaySmall, color = clockColor, maxLines = 1)
            }
            SecondaryButton("−30 s", onSubtractThirty, compact = true)
            SecondaryButton("+30 s", onAddThirty, compact = true)
            QuietButton("Skip", onSkip)
        }
    }
}

@Preview
@Composable
private fun RestTimerBarPreview() = PowertrackerTheme(darkTheme = true) {
    RestTimerBar(108, 180, {}, {}, {})
}

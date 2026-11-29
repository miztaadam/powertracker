package com.powertracker.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.powertracker.ui.theme.LocalMotion
import com.powertracker.ui.theme.PlateColors
import com.powertracker.ui.theme.PowertrackerTheme
import com.powertracker.ui.theme.Space
import com.powertracker.ui.theme.Tone
import com.powertracker.ui.theme.color

private val PLATE_SLIDE_EASING = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private const val PLATE_SLIDE_MS = 220
private const val PLATE_STAGGER_MS = 28

/** "25 + 20 + 2.5" for the plates on one side, heaviest first; "Empty bar" for none. */
fun platesLabel(perSide: List<Double>): String =
    if (perSide.isEmpty()) "Empty bar" else perSide.joinToString(" + ") { formatKg(it) }

// Width (thickness) in dp and height as a share of a full-size plate.
private fun plateShape(kg: Double): Pair<Float, Float> = when {
    kg >= 25.0 -> 13f to 1f
    kg >= 20.0 -> 11f to 1f
    kg >= 15.0 -> 9f to 1f
    kg >= 10.0 -> 7f to 1f
    kg >= 5.0 -> 6f to 0.62f
    kg >= 2.5 -> 5f to 0.5f
    kg >= 1.25 -> 5f to 0.4f
    kg >= 0.5 -> 4f to 0.32f
    else -> 3f to 0.26f
}

/**
 * One side of the bar, drawn as it is loaded (collar on the left, heaviest plate first) in IPF
 * colours, with the same list in figures beside it. Pass `PlateLoader.perSide(...)`.
 */
@Composable
fun PlateStrip(perSide: List<Double>, modifier: Modifier = Modifier, caption: String = "per side · 20 kg bar") {
    val scheme = MaterialTheme.colorScheme
    val motion = LocalMotion.current
    val edge = scheme.onSurface.copy(alpha = 0.4f)
    val measurer = rememberTextMeasurer()
    // Locked to physical dp so micro plate numbers stay inside the 112 × 48 dp bar at 2× font scale.
    val labelFontSize = with(LocalDensity.current) { 6.5.dp.toSp() }
    val lightLabelStyle = remember(labelFontSize) {
        TextStyle(fontSize = labelFontSize, fontWeight = FontWeight.Bold, color = Color(0xE6FFFFFF))
    }
    val darkLabelStyle = remember(labelFontSize) {
        TextStyle(fontSize = labelFontSize, fontWeight = FontWeight.Bold, color = Color(0xD10F0F12))
    }

    val totalMs = PLATE_SLIDE_MS + (perSide.size - 1).coerceAtLeast(0) * PLATE_STAGGER_MS
    val slideElapsedMs = remember { Animatable(if (motion) 0f else totalMs.toFloat()) }
    LaunchedEffect(perSide, motion) {
        if (motion && perSide.isNotEmpty()) {
            slideElapsedMs.snapTo(0f)
            slideElapsedMs.animateTo(totalMs.toFloat(), tween(durationMillis = totalMs, easing = LinearEasing))
        } else {
            slideElapsedMs.snapTo(totalMs.toFloat())
        }
    }

    Row(
        modifier.fillMaxWidth().background(scheme.surfaceContainer, MaterialTheme.shapes.medium).padding(horizontal = Space.m, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Canvas(Modifier.width(112.dp).height(48.dp)) {
            val mid = size.height / 2
            val bar = 6.dp.toPx()
            // Sleeve, metallic sheen, then the thicker shoulder the plates sit against.
            drawRoundRect(PlateColors.Steel, Offset(0f, mid - bar / 2), Size(size.width, bar), CornerRadius(bar / 2))
            drawRoundRect(Color.White.copy(alpha = 0.25f), Offset(0f, mid - bar / 2 + 1.dp.toPx()), Size(size.width, 1.5.dp.toPx()), CornerRadius(0.75.dp.toPx()))
            val shoulder = Size(5.dp.toPx(), 16.dp.toPx())
            drawRoundRect(PlateColors.Chrome, Offset(6.dp.toPx(), mid - shoulder.height / 2), shoulder, CornerRadius(1.5.dp.toPx()))
            var x = 6.dp.toPx() + shoulder.width + 2.dp.toPx()
            val slideDist = 8.dp.toPx()
            for ((i, kg) in perSide.withIndex()) {
                val (w, share) = plateShape(kg)
                val plate = Size(w.dp.toPx(), size.height * share)
                if (x + plate.width > size.width) break
                val rawT = if (motion) ((slideElapsedMs.value - i * PLATE_STAGGER_MS) / PLATE_SLIDE_MS.toFloat()).coerceIn(0f, 1f) else 1f
                val eased = PLATE_SLIDE_EASING.transform(rawT)
                val offsetX = (1f - eased) * slideDist
                val alpha = eased
                val topLeft = Offset(x + offsetX, mid - plate.height / 2)
                val radius = CornerRadius(2.dp.toPx())
                drawRoundRect(PlateColors.forKg(kg).copy(alpha = alpha), topLeft, plate, radius)
                // Machined top-edge sheen for depth.
                drawRoundRect(
                    Color.White.copy(alpha = 0.22f * alpha),
                    Offset(topLeft.x + 1.dp.toPx(), topLeft.y + 1.dp.toPx()),
                    Size((plate.width - 2.dp.toPx()).coerceAtLeast(1f), 2.5.dp.toPx()),
                    CornerRadius(1.dp.toPx()),
                )
                // A faint edge keeps black plates visible on dark and white plates on light.
                drawRoundRect(edge.copy(alpha = edge.alpha * alpha), topLeft, plate, radius, style = Stroke(1.dp.toPx()))
                // Micro weight label on wide full-size plates (25, 20, 15 kg), matching the web bar.
                if (kg >= 10.0 && w >= 9f && alpha > 0.05f) {
                    val darkText = kg == 15.0 || kg == 5.0
                    val measured = measurer.measure(formatKg(kg), style = if (darkText) darkLabelStyle else lightLabelStyle)
                    drawText(
                        measured,
                        topLeft = Offset(
                            topLeft.x + (plate.width - measured.size.width) / 2f,
                            mid - measured.size.height / 2f,
                        ),
                        alpha = alpha,
                    )
                }
                x += plate.width + 2.dp.toPx()
            }
        }
        // The label is the list the lifter loads from: where it does not fit beside the bar (five plates on a phone 360 dp
        // wide; fewer at a large text size) it goes on to a second line rather than lose a plate, as the web's does. The
        // caption wraps for the same reason. Both were one line, cut without a mark, until 1.24.
        Column {
            Text(platesLabel(perSide), style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
            Text(caption, style = MaterialTheme.typography.bodySmall, color = PowertrackerTheme.colors.muted)
        }
    }
}

/** Stands in for [PlateStrip] when there is nothing to draw: no weight yet, or one the plates cannot make. */
@Composable
fun PlateStripNote(title: String, caption: String, modifier: Modifier = Modifier, tone: Tone = Tone.NEUTRAL) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().background(scheme.surfaceContainer, MaterialTheme.shapes.medium).heightIn(min = 64.dp).padding(horizontal = Space.m, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Icon(
            if (tone == Tone.NEUTRAL) Icons.Filled.FitnessCenter else Icons.Filled.WarningAmber,
            contentDescription = null,
            tint = tone.color(),
            modifier = Modifier.size(24.dp),
        )
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
            Text(caption, style = MaterialTheme.typography.bodySmall, color = PowertrackerTheme.colors.muted)
        }
    }
}

@Preview
@Composable
private fun PlateStripPreview() = PowertrackerTheme(darkTheme = true) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PlateStrip(listOf(25.0, 25.0, 15.0, 2.5))
        PlateStrip(listOf(20.0, 10.0, 5.0, 2.5, 1.25, 0.5, 0.25))
        PlateStripNote("Can't load 181 kg exactly", "Nearest is 180 kg.", tone = Tone.WARNING)
    }
}

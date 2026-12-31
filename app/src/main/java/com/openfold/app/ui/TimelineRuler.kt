package com.openfold.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

internal val RULER_HEIGHT = 28.dp

internal data class RulerScale(
    val majorStepMs: Long,
    val minorStepMs: Long,
    val labelDecimals: Int,
)

internal data class RulerTick(val timeMs: Long, val major: Boolean)

private val RULER_STEPS_MS: List<Long> = buildList {
    var magnitude = 1L
    while (magnitude <= 10_000_000L) {
        add(magnitude)
        add(magnitude * 2L)
        add(magnitude * 5L)
        magnitude *= 10L
    }
}

internal fun rulerScale(
    pxPerMs: Float,
    minMajorSpacingPx: Float,
    minMinorSpacingPx: Float,
): RulerScale {
    if (pxPerMs <= 0f) return RulerScale(majorStepMs = 1_000L, minorStepMs = 1_000L, labelDecimals = 0)
    // Small epsilon so steps sitting exactly on a spacing threshold still qualify.
    fun fits(stepMs: Long, minPx: Float): Boolean =
        stepMs.toDouble() * pxPerMs >= minPx.toDouble() - 0.01

    val majorStep = RULER_STEPS_MS.firstOrNull { fits(it, minMajorSpacingPx) } ?: RULER_STEPS_MS.last()
    val minorStep = RULER_STEPS_MS.firstOrNull { step ->
        step < majorStep &&
            majorStep % step == 0L &&
            majorStep / step <= 10L &&
            fits(step, minMinorSpacingPx)
    } ?: majorStep
    var decimals = 0
    var scale = 1L
    while (decimals < 3 && (majorStep * scale) % 1_000L != 0L) {
        decimals++
        scale *= 10L
    }
    return RulerScale(majorStepMs = majorStep, minorStepMs = minorStep, labelDecimals = decimals)
}

internal fun rulerTicks(totalDurationMs: Long, scale: RulerScale): List<RulerTick> {
    if (totalDurationMs < 0L || scale.minorStepMs <= 0L) return emptyList()
    val ticks = ArrayList<RulerTick>()
    var timeMs = 0L
    while (timeMs <= totalDurationMs) {
        ticks.add(RulerTick(timeMs, timeMs % scale.majorStepMs == 0L))
        timeMs += scale.minorStepMs
    }
    if (ticks.lastOrNull()?.timeMs != totalDurationMs) {
        ticks.add(RulerTick(totalDurationMs, major = false))
    }
    return ticks
}

internal fun formatRulerTime(timeMs: Long, decimals: Int): String {
    val safe = timeMs.coerceAtLeast(0L)
    val totalSeconds = safe / 1_000L
    val seconds = totalSeconds % 60L
    val minutes = (totalSeconds / 60L) % 60L
    val hours = totalSeconds / 3600L
    val base = if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
    if (decimals <= 0) return base
    val fraction = String.format(Locale.US, "%03d", safe % 1_000L).take(decimals.coerceAtMost(3))
    return "$base.$fraction"
}

/** Time ruler above the video track; tick density and label precision follow the timeline scale. */
@Composable
fun TimelineRuler(
    totalDurationMs: Long,
    pxPerMs: Float,
    timeToPx: (Long) -> Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val minMajorSpacingPx = with(density) { 64.dp.toPx() }
    val minMinorSpacingPx = with(density) { 8.dp.toPx() }
    val scale = remember(pxPerMs, minMajorSpacingPx, minMinorSpacingPx) {
        rulerScale(pxPerMs, minMajorSpacingPx, minMinorSpacingPx)
    }
    val ticks = remember(totalDurationMs, scale) { rulerTicks(totalDurationMs, scale) }
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 10.sp,
    )
    val labels = remember(ticks, scale, textMeasurer, labelStyle) {
        ticks.filter { it.major }.map { tick ->
            tick.timeMs to textMeasurer.measure(
                text = formatRulerTime(tick.timeMs, scale.labelDecimals),
                style = labelStyle,
            )
        }
    }
    val majorColor = MaterialTheme.colorScheme.onSurfaceVariant
    val minorColor = MaterialTheme.colorScheme.outlineVariant

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(RULER_HEIGHT)
            .semantics { contentDescription = "Timeline ruler" },
    ) {
        val baselineY = size.height - 1.dp.toPx()
        val majorTop = baselineY - 10.dp.toPx()
        val minorTop = baselineY - 5.dp.toPx()
        val stroke = 1.dp.toPx()
        for (tick in ticks) {
            val x = timeToPx(tick.timeMs)
            if (tick.major) {
                drawLine(majorColor, Offset(x, majorTop), Offset(x, baselineY), stroke)
            } else {
                drawLine(minorColor, Offset(x, minorTop), Offset(x, baselineY), stroke)
            }
        }
        val labelTop = 3.dp.toPx()
        val labelGap = 6.dp.toPx()
        for ((timeMs, layout) in labels) {
            val tickX = timeToPx(timeMs)
            val rightAligned = tickX + labelGap + layout.size.width > size.width
            val left = if (rightAligned) {
                (tickX - labelGap - layout.size.width).coerceAtLeast(0f)
            } else {
                tickX + labelGap
            }
            drawText(layout, topLeft = Offset(left, labelTop))
        }
    }
}

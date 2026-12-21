package com.bodytempgage.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bodytempgage.app.R
import com.bodytempgage.common.data.AppSettings
import com.bodytempgage.common.data.TempSample
import com.bodytempgage.common.TempFormat
import com.bodytempgage.core.ChartWindow
import com.bodytempgage.core.DisplayMode
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil

/** Break the line instead of bridging gaps where the gauge was out of reach. */
private const val LINE_BREAK_GAP_MILLIS = 10 * 60_000L

/** Range shown until the user picks another one. */
private val DEFAULT_PRESET = ChartWindow.Preset.HOUR_1

/** Survives rotation: span and end (−1 = following now). */
private val ChartWindowSaver = Saver<ChartWindow, LongArray>(
    save = { longArrayOf(it.spanMillis, it.endMillis ?: -1L) },
    restore = { ChartWindow(it[0], it[1].takeIf { end -> end >= 0 }) },
)

/** Plot area in px, written while drawing and read by the gesture handler. */
private class PlotBounds {
    var left = 0f
    var right = 1f
    val width get() = (right - left).coerceAtLeast(1f)
}

/** Amber used for the warning state — readable on both light and dark surfaces. */
@Composable
fun warningColor(): Color =
    if (isSystemInDarkTheme()) Color(0xFFFFB74D) else Color(0xFF9A6700)

/**
 * Temperature history line chart: body temperature (and the raw gauge reading when
 * available) over time, with dashed warning/alert threshold lines.
 *
 * Buttons above it pick a standard range (15 min … 24 h, ending now); dragging
 * sideways scrolls back in time and pinching zooms. Scrolling back to the right edge
 * resumes following new readings.
 */
@Composable
fun TempChart(
    samples: List<TempSample>,
    settings: AppSettings,
    nowMillis: Long,
    modifier: Modifier = Modifier,
) {
    // Chart only the series picked in the display-mode selector.
    val showBody = settings.displayMode != DisplayMode.GAUGE
    val showGauge = settings.displayMode != DisplayMode.BODY
    val bodyCount = if (showBody) samples.count { it.bodyTempC != null } else 0
    val gaugeCount = if (showGauge) samples.count { it.gaugeTempC != null } else 0

    if (bodyCount < 2 && gaugeCount < 2) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.chart_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    val drawBody = bodyCount > 0
    val drawGauge = gaugeCount > 0

    var window by rememberSaveable(stateSaver = ChartWindowSaver) {
        mutableStateOf(ChartWindow(DEFAULT_PRESET.spanMillis))
    }
    val earliestMillis = samples.first().timestampMillis
    // History drops old samples: keep a scrolled-back window inside what is left.
    val shown = window.clamped(nowMillis, earliestMillis)
    val xEnd = shown.end(nowMillis)
    val xStart = shown.start(nowMillis)

    val context = LocalContext.current
    val timeFormat = remember { android.text.format.DateFormat.getTimeFormat(context) }
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall
        .copy(color = MaterialTheme.colorScheme.onSurfaceVariant)

    val bodyColor = MaterialTheme.colorScheme.primary
    val gaugeColor = MaterialTheme.colorScheme.tertiary
    val alertColor = MaterialTheme.colorScheme.error
    val warnColor = warningColor()
    val gridColor = MaterialTheme.colorScheme.outlineVariant

    val fahrenheit = settings.useFahrenheit
    fun display(tempC: Double): Double =
        if (fahrenheit) TempFormat.celsiusToFahrenheit(tempC) else tempC

    // Threshold lines apply to the body estimate, so hide them with it.
    val thresholds = if (settings.alertEnabled && drawBody) {
        listOf(
            settings.alertHighC to alertColor,
            settings.warnHighC to warnColor,
            settings.warnLowC to warnColor,
            settings.alertLowC to alertColor,
        )
    } else {
        emptyList()
    }

    // Samples in the window, plus one on each side so the line runs to the edges.
    val visible = run {
        val from = (samples.lowerBound(xStart) - 1).coerceAtLeast(0)
        val to = (samples.lowerBound(xEnd + 1) + 1).coerceAtMost(samples.size)
        samples.subList(from, to)
    }

    // Y bounds cover the visible part of the series plus the enabled thresholds.
    fun valuesOf(list: List<TempSample>): List<Double> =
        (if (drawBody) list.mapNotNull { s -> s.bodyTempC?.let { display(it) } } else emptyList()) +
            (if (drawGauge) list.mapNotNull { s -> s.gaugeTempC?.let { display(it) } } else emptyList())
    val allValues = valuesOf(visible).ifEmpty { valuesOf(samples) } +
        thresholds.map { display(it.first) }
    val pad = if (fahrenheit) 0.4 else 0.2
    val yMin = allValues.min() - pad
    val yMax = allValues.max() + pad
    val gridStep = listOf(0.2, 0.5, 1.0, 2.0, 5.0).firstOrNull { (yMax - yMin) / it <= 6.0 } ?: 10.0

    // Gestures see the latest state without restarting the pointer input.
    val plot = remember { PlotBounds() }
    val currentNow by rememberUpdatedState(nowMillis)
    val currentEarliest by rememberUpdatedState(earliestMillis)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RangeSelector(
            selected = shown.preset,
            onSelect = { window = ChartWindow(it.spanMillis) },
        )

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(Unit) {
                    detectPanZoom(
                        touchSlop = viewConfiguration.touchSlop,
                        onPan = { dx ->
                            val w = window.clamped(currentNow, currentEarliest)
                            val delta = (-dx / plot.width * w.spanMillis).toLong()
                            window = w.pan(delta, currentNow, currentEarliest)
                        },
                        onZoom = { factor, centroidX ->
                            val w = window.clamped(currentNow, currentEarliest)
                            val focus = (centroidX - plot.left) / plot.width
                            window = w.zoom(factor, focus, currentNow, currentEarliest)
                        },
                    )
                },
        ) {
            val yLabels = buildList {
                var v = ceil(yMin / gridStep) * gridStep
                while (v <= yMax) {
                    add(v)
                    v += gridStep
                }
            }
            val yLabelLayouts = yLabels.map {
                textMeasurer.measure(
                    AnnotatedString(String.format(Locale.getDefault(), "%.1f°", it)),
                    labelStyle,
                )
            }
            val sampleLabel = textMeasurer.measure(AnnotatedString(timeFormat.format(Date(xEnd))), labelStyle)
            val xLabelHeight = sampleLabel.size.height

            val chartLeft = (yLabelLayouts.maxOfOrNull { it.size.width } ?: 0) + 6.dp.toPx()
            val chartRight = size.width - 2.dp.toPx()
            val chartTop = 2.dp.toPx()
            val chartBottom = size.height - xLabelHeight - 4.dp.toPx()
            plot.left = chartLeft
            plot.right = chartRight

            fun xPos(t: Long): Float =
                chartLeft + (t - xStart).toFloat() / (xEnd - xStart).toFloat() *
                    (chartRight - chartLeft)

            fun yPos(v: Double): Float =
                chartBottom - ((v - yMin) / (yMax - yMin)).toFloat() * (chartBottom - chartTop)

            // Horizontal grid lines and y labels.
            yLabels.forEachIndexed { i, v ->
                val y = yPos(v)
                drawLine(
                    color = gridColor.copy(alpha = 0.5f),
                    start = Offset(chartLeft, y),
                    end = Offset(chartRight, y),
                    strokeWidth = 1.dp.toPx(),
                )
                drawText(
                    yLabelLayouts[i],
                    topLeft = Offset(0f, y - yLabelLayouts[i].size.height / 2f),
                )
            }

            // Vertical grid lines and time labels on round local times.
            val maxTicks = ((chartRight - chartLeft) / (sampleLabel.size.width * 1.8f)).toInt()
                .coerceAtLeast(2)
            val step = ChartWindow.tickStepMillis(xEnd - xStart, maxTicks)
            val zone = TimeZone.getDefault()
            ChartWindow.ticks(xStart, xEnd, step, zone.getOffset(xStart).toLong()).forEach { t ->
                val x = xPos(t)
                drawLine(
                    color = gridColor.copy(alpha = 0.3f),
                    start = Offset(x, chartTop),
                    end = Offset(x, chartBottom),
                    strokeWidth = 1.dp.toPx(),
                )
                val layout = textMeasurer.measure(AnnotatedString(timeFormat.format(Date(t))), labelStyle)
                val left = (x - layout.size.width / 2f)
                    .coerceIn(0f, size.width - layout.size.width)
                drawText(layout, topLeft = Offset(left, size.height - xLabelHeight))
            }

            // Threshold lines (dashed, status colors).
            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
            thresholds.forEach { (tempC, color) ->
                val y = yPos(display(tempC))
                drawLine(
                    color = color.copy(alpha = 0.85f),
                    start = Offset(chartLeft, y),
                    end = Offset(chartRight, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dash,
                )
            }

            // Series lines; gaps in the data break the line.
            fun seriesPath(value: (TempSample) -> Double?): Path {
                val path = Path()
                var prevMillis: Long? = null
                visible.forEach { sample ->
                    val v = value(sample) ?: return@forEach
                    val x = xPos(sample.timestampMillis)
                    val y = yPos(display(v))
                    val prev = prevMillis
                    if (prev == null || sample.timestampMillis - prev > LINE_BREAK_GAP_MILLIS) {
                        path.moveTo(x, y)
                    } else {
                        path.lineTo(x, y)
                    }
                    prevMillis = sample.timestampMillis
                }
                return path
            }

            clipRect(left = chartLeft, top = 0f, right = chartRight, bottom = size.height) {
                if (drawGauge) {
                    drawPath(
                        path = seriesPath { it.gaugeTempC },
                        color = gaugeColor,
                        style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                if (drawBody) {
                    drawPath(
                        path = seriesPath { it.bodyTempC },
                        color = bodyColor,
                        style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }

        // With a single series the selector above already names it — no legend needed.
        if (drawBody && drawGauge) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LegendItem(bodyColor, stringResource(R.string.mode_body))
                LegendItem(gaugeColor, stringResource(R.string.mode_gauge))
            }
        }
    }
}

/** Index of the first sample at or after [millis] (samples are sorted oldest first). */
private fun List<TempSample>.lowerBound(millis: Long): Int {
    var lo = 0
    var hi = size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (this[mid].timestampMillis < millis) lo = mid + 1 else hi = mid
    }
    return lo
}

/**
 * One finger dragging sideways pans; two fingers pinch-zoom (and pan). A drag that
 * starts vertically is left alone so the screen around the chart still scrolls.
 */
private suspend fun PointerInputScope.detectPanZoom(
    touchSlop: Float,
    onPan: (dx: Float) -> Unit,
    onZoom: (factor: Float, centroidX: Float) -> Unit,
) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var dragging = false
        var ignoring = false
        var totalX = 0f
        var totalY = 0f
        do {
            val event = awaitPointerEvent()
            if (ignoring) continue
            val pressed = event.changes.filter { it.pressed }
            if (pressed.any { it.isConsumed }) {
                // The parent scroll took the gesture.
                if (!dragging) ignoring = true
                continue
            }
            if (pressed.size >= 2) {
                dragging = true
                val zoom = event.calculateZoom()
                if (zoom != 1f) onZoom(zoom, event.calculateCentroid().x)
                val pan = event.calculatePan().x
                if (pan != 0f) onPan(pan)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            } else if (pressed.size == 1) {
                val change = pressed[0]
                val delta = change.positionChange()
                if (!dragging) {
                    totalX += delta.x
                    totalY += delta.y
                    if (abs(totalX) > touchSlop && abs(totalX) > abs(totalY)) {
                        dragging = true
                    } else if (abs(totalY) > touchSlop) {
                        ignoring = true
                    }
                }
                if (dragging) {
                    if (delta.x != 0f) onPan(delta.x)
                    change.consume()
                }
            }
        } while (event.changes.any { it.pressed })
    }
}

/** Standard ranges: 15 min, 1 h, 3 h, 12 h, 24 h — each ending now. */
@Composable
private fun RangeSelector(
    selected: ChartWindow.Preset?,
    onSelect: (ChartWindow.Preset) -> Unit,
) {
    val shape = RoundedCornerShape(50)
    val outline = MaterialTheme.colorScheme.outline
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(shape)
            .border(1.dp, outline, shape)
            .selectableGroup(),
    ) {
        ChartWindow.Preset.entries.forEachIndexed { index, preset ->
            if (index > 0) {
                Box(
                    Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(outline),
                )
            }
            val isSelected = preset == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                    )
                    .selectable(
                        selected = isSelected,
                        onClick = { onSelect(preset) },
                        role = Role.RadioButton,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(preset.labelRes()),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                )
            }
        }
    }
}

private fun ChartWindow.Preset.labelRes(): Int = when (this) {
    ChartWindow.Preset.MIN_15 -> R.string.chart_range_15m
    ChartWindow.Preset.HOUR_1 -> R.string.chart_range_1h
    ChartWindow.Preset.HOUR_3 -> R.string.chart_range_3h
    ChartWindow.Preset.HOUR_12 -> R.string.chart_range_12h
    ChartWindow.Preset.HOUR_24 -> R.string.chart_range_24h
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, CircleShape),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

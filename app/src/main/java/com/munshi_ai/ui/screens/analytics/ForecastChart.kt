package com.munshi_ai.ui.screens.analytics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.munshi_ai.analytics.ChartPoint
import com.munshi_ai.ui.common.formatDay
import com.munshi_ai.ui.components.LegendDot

/**
 * One chart with the history (solid line) and the forecast (dashed line, joined to the last real day),
 * plus the backend's lower/upper estimate as a shaded band. Tap the chart to read a day's value.
 * It draws exactly the [ChartPoint]s the backend produced.
 */
@Composable
fun ForecastChart(
    points: List<ChartPoint>,
    valueFormat: (Double) -> String,
    modifier: Modifier = Modifier,
    chartHeight: Dp = 200.dp,
) {
    val actualColor = MaterialTheme.colorScheme.primary
    val forecastColor = MaterialTheme.colorScheme.tertiary
    val bandColor = forecastColor.copy(alpha = 0.2f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val markerColor = MaterialTheme.colorScheme.outline
    var selected by remember(points) { mutableStateOf<Int?>(null) }

    val count = points.size
    val values = points.flatMap { listOfNotNull(it.actual, it.forecast, it.upper, it.lower) }
    val minValue = minOf(0.0, values.minOrNull() ?: 0.0)
    val topValue = maxOf(0.0, values.maxOrNull() ?: 0.0)
    val maxValue = if (topValue <= minValue) minValue + 1.0 else topValue
    val firstForecast = points.indexOfFirst { it.forecast != null }
    val lastActual = points.indexOfLast { it.actual != null }

    Column(modifier.fillMaxWidth()) {
        val point = selected?.let { points.getOrNull(it) }
        Text(
            text = when {
                point == null -> "Tap the chart to see the value for a day"
                point.actual != null -> formatDay(point.date) + " · actual " + valueFormat(point.actual!!)
                point.forecast != null ->
                    formatDay(point.date) + " · forecast " + valueFormat(point.forecast!!) +
                        (if (point.lower != null && point.upper != null) " (likely " + valueFormat(point.lower!!) + " to " + valueFormat(point.upper!!) + ")" else "")
                else -> formatDay(point.date)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .pointerInput(points) {
                    detectTapGestures { tap ->
                        if (count > 1) {
                            val index = Math.round(tap.x / size.width * (count - 1)).coerceIn(0, count - 1)
                            selected = index
                        }
                    }
                },
        ) {
            if (count == 0) return@Canvas
            val padTop = 8.dp.toPx()
            val plotHeight = size.height - padTop - 8.dp.toPx()
            fun xOf(index: Int): Float = if (count <= 1) size.width / 2f else size.width * index / (count - 1).toFloat()
            fun yOf(value: Double): Float = padTop + ((1.0 - (value - minValue) / (maxValue - minValue)) * plotHeight).toFloat()

            for (i in 0..3) {
                val y = padTop + plotHeight * i / 3f
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }

            // likely range
            val band = points.withIndex().filter { it.value.upper != null && it.value.lower != null }
            if (band.size >= 2) {
                val path = Path()
                band.forEachIndexed { i, item ->
                    val x = xOf(item.index)
                    val y = yOf(item.value.upper ?: 0.0)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                for (item in band.asReversed()) {
                    path.lineTo(xOf(item.index), yOf(item.value.lower ?: 0.0))
                }
                path.close()
                drawPath(path, bandColor)
            }
            drawLine(markerColor, Offset(0f, yOf(0.0)), Offset(size.width, yOf(0.0)), strokeWidth = 1.5.dp.toPx())

            // where the forecast starts
            if (firstForecast > 0) {
                val x = xOf(firstForecast)
                drawLine(
                    markerColor,
                    Offset(x, padTop),
                    Offset(x, padTop + plotHeight),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
                )
            }

            // history
            val history = Path()
            var started = false
            points.forEachIndexed { index, p ->
                val actual = p.actual
                if (actual != null) {
                    if (!started) {
                        history.moveTo(xOf(index), yOf(actual))
                        started = true
                    } else {
                        history.lineTo(xOf(index), yOf(actual))
                    }
                }
            }
            if (started) drawPath(history, actualColor, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))

            // forecast, starting from the last real day so the two lines are connected
            val future = Path()
            var futureStarted = false
            if (lastActual >= 0 && firstForecast > lastActual) {
                val lastValue = points[lastActual].actual
                if (lastValue != null) {
                    future.moveTo(xOf(lastActual), yOf(lastValue))
                    futureStarted = true
                }
            }
            points.forEachIndexed { index, p ->
                val forecast = p.forecast
                if (forecast != null) {
                    if (!futureStarted) {
                        future.moveTo(xOf(index), yOf(forecast))
                        futureStarted = true
                    } else {
                        future.lineTo(xOf(index), yOf(forecast))
                    }
                }
            }
            if (futureStarted) {
                drawPath(
                    future,
                    forecastColor,
                    style = Stroke(
                        width = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 10f), 0f),
                    ),
                )
            }

            val chosen = selected
            if (chosen != null && chosen in 0 until count) {
                val x = xOf(chosen)
                drawLine(markerColor, Offset(x, padTop), Offset(x, padTop + plotHeight), strokeWidth = 1.5.dp.toPx())
                val p = points[chosen]
                val value = p.actual ?: p.forecast
                if (value != null) {
                    drawCircle(if (p.actual != null) actualColor else forecastColor, radius = 5.dp.toPx(), center = Offset(x, yOf(value)))
                }
            }
        }
        if (count > 0) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(formatDay(points.first().date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (firstForecast > 0) {
                    Text(
                        "Forecast from " + formatDay(points[firstForecast].date),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(formatDay(points.last().date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                LegendDot(actualColor, "Actual")
                LegendDot(forecastColor, "Forecast")
                LegendDot(bandColor, "Likely range")
            }
        }
    }
}

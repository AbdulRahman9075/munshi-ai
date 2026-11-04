package com.munshi_ai.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Charts are drawn with Canvas so the app needs no chart library.
 * Every chart is given real values by its screen; none of them contains sample data.
 */

/** Vertical bars, one per value, with a label row underneath (only some labels are shown when there are many bars). */
@Composable
fun BarChart(
    values: List<Double>,
    labels: List<String>,
    modifier: Modifier = Modifier,
    barColor: Color = MaterialTheme.colorScheme.primary,
    chartHeight: Dp = 140.dp,
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    Column(modifier.fillMaxWidth()) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(chartHeight),
        ) {
            if (values.isEmpty()) return@Canvas
            val maxValue = (values.maxOrNull() ?: 0.0).coerceAtLeast(1.0).toFloat()
            val slot = size.width / values.size
            val barWidth = (slot * 0.6f).coerceAtMost(28.dp.toPx())
            for (i in 0..3) {
                val y = (size.height - 2.dp.toPx()) * i / 3f
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }
            val usable = size.height - 4.dp.toPx()
            values.forEachIndexed { index, value ->
                val scaled = (value.toFloat() / maxValue) * usable
                val barHeight = if (value > 0.0) scaled.coerceAtLeast(2.dp.toPx()) else 0f
                val x = slot * index + (slot - barWidth) / 2f
                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(x, size.height - barHeight),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                )
            }
        }
        if (labels.isNotEmpty()) {
            val step = ((labels.size + 6) / 7).coerceAtLeast(1)
            Row(Modifier.fillMaxWidth()) {
                labels.forEachIndexed { index, label ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (index % step == 0) label else "",
                            modifier = Modifier.wrapContentWidth(unbounded = true),
                            fontSize = 10.sp,
                            maxLines = 1,
                            softWrap = false,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** A smooth-looking line with a light area under it. */
@Composable
fun TrendChart(
    values: List<Double>,
    labels: List<String>,
    modifier: Modifier = Modifier,
    lineColor: Color = MaterialTheme.colorScheme.primary,
    chartHeight: Dp = 140.dp,
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val areaColor = lineColor.copy(alpha = 0.14f)
    val dotFill = MaterialTheme.colorScheme.surface
    Column(modifier.fillMaxWidth()) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(chartHeight),
        ) {
            if (values.isEmpty()) return@Canvas
            val maxValue = (values.maxOrNull() ?: 0.0).coerceAtLeast(1.0).toFloat()
            val left = 6.dp.toPx()
            val right = size.width - 6.dp.toPx()
            val top = 8.dp.toPx()
            val bottom = size.height - 8.dp.toPx()
            val plotHeight = bottom - top
            val plotWidth = right - left
            for (i in 0..3) {
                val y = top + plotHeight * i / 3f
                drawLine(gridColor, Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx())
            }
            val points = values.mapIndexed { index, value ->
                val x = if (values.size == 1) left + plotWidth / 2f else left + plotWidth * index / (values.size - 1).toFloat()
                val y = bottom - (value.toFloat() / maxValue) * plotHeight
                Offset(x, y)
            }
            val area = Path().apply {
                moveTo(points.first().x, bottom)
                points.forEach { lineTo(it.x, it.y) }
                lineTo(points.last().x, bottom)
                close()
            }
            drawPath(area, areaColor)
            val line = Path().apply {
                moveTo(points.first().x, points.first().y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(line, lineColor, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
            if (values.size <= 14) {
                points.forEach { point ->
                    drawCircle(dotFill, radius = 5.dp.toPx(), center = point)
                    drawCircle(lineColor, radius = 3.dp.toPx(), center = point)
                }
            }
        }
        if (labels.isNotEmpty()) {
            val step = ((labels.size + 6) / 7).coerceAtLeast(1)
            Row(Modifier.fillMaxWidth()) {
                labels.forEachIndexed { index, label ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (index % step == 0) label else "",
                            modifier = Modifier.wrapContentWidth(unbounded = true),
                            fontSize = 10.sp,
                            maxLines = 1,
                            softWrap = false,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

data class DonutPart(val value: Double, val color: Color)

/** A ring split into coloured parts, with optional text in the middle. */
@Composable
fun DonutChart(
    parts: List<DonutPart>,
    modifier: Modifier = Modifier,
    diameter: Dp = 120.dp,
    centerText: String = "",
) {
    val trackColor = MaterialTheme.colorScheme.outlineVariant
    Box(modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val total = parts.sumOf { it.value.coerceAtLeast(0.0) }
            val strokeWidth = 16.dp.toPx()
            val ringSize = Size(this.size.minDimension - strokeWidth, this.size.minDimension - strokeWidth)
            val topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f)
            if (total <= 0.0) {
                drawArc(trackColor, 0f, 360f, false, topLeft, ringSize, style = Stroke(width = strokeWidth))
            } else {
                var startAngle = -90f
                parts.forEach { part ->
                    val sweep = (part.value.coerceAtLeast(0.0) / total * 360.0).toFloat()
                    if (sweep > 0f) {
                        drawArc(part.color, startAngle, sweep, false, topLeft, ringSize, style = Stroke(width = strokeWidth))
                    }
                    startAngle += sweep
                }
            }
        }
        if (centerText.isNotEmpty()) {
            Text(
                text = centerText,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

data class RankedItem(val label: String, val valueText: String, val fraction: Float)

/** Horizontal bars ranked by size, e.g. top products. [RankedItem.fraction] is 0..1 of the biggest value. */
@Composable
fun RankedBars(
    items: List<RankedItem>,
    modifier: Modifier = Modifier,
    barColor: Color = MaterialTheme.colorScheme.primary,
) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEach { item ->
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        item.label,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(item.valueText, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    Modifier
                        .padding(top = 4.dp)
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(track),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(item.fraction.coerceIn(0.02f, 1f))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(4.dp))
                            .background(barColor),
                    )
                }
            }
        }
    }
}

/** A coloured dot followed by a label, for chart legends. */
@Composable
fun LegendDot(color: Color, label: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(color),
        )
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

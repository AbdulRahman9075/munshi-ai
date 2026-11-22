package com.munshi_ai.ui.screens.analytics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.munshi_ai.analytics.AnalyticsError
import com.munshi_ai.analytics.Confidence
import com.munshi_ai.analytics.DemandPattern
import com.munshi_ai.analytics.ForecastMethod
import com.munshi_ai.analytics.RangeEstimate
import com.munshi_ai.analytics.StockStatus
import com.munshi_ai.analytics.Urgency
import com.munshi_ai.ui.components.ChipKind
import com.munshi_ai.ui.components.EmptyState
import com.munshi_ai.ui.components.ErrorState
import com.munshi_ai.ui.components.LoadingBox
import com.munshi_ai.ui.components.StatusChip
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.theme.extra
import java.util.Locale

/**
 * Shows the right thing for a [Load]: a spinner while the backend calculates, the backend's own message when there
 * is no sales history, an error with "Try again" for other failures, and [content] when the result is ready.
 */
@Composable
fun <T> LoadStateView(
    state: Load<T>,
    loadingMessage: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    when (state) {
        is Load.Idle -> LoadingBox(modifier, loadingMessage)
        is Load.Loading -> LoadingBox(modifier, loadingMessage)
        is Load.Failed -> {
            if (state.error == AnalyticsError.NO_SALES_HISTORY) {
                EmptyState(
                    title = "No sales history yet",
                    message = state.message + " Make a few sales and come back.",
                    modifier = modifier,
                )
            } else {
                ErrorState(state.message, modifier, title = "Could not calculate this", onRetry = onRetry)
            }
        }
        is Load.Ready -> content(state.value)
    }
}

/** A row of single-choice chips. */
@Composable
fun <T> ChipChoice(
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(options) { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(label(option)) },
            )
        }
    }
}

fun formatPercent(value: Double): String = String.format(Locale.US, "%.1f%%", value)

/** 0.153 -> "15.3%". Support, confidence and sales frequency come from the backend as fractions. */
fun formatFraction(fraction: Double): String = formatPercent(fraction * 100.0)

fun confidenceLabel(confidence: Confidence): String = when (confidence) {
    Confidence.HIGH -> "High confidence"
    Confidence.MEDIUM -> "Medium confidence"
    Confidence.LOW -> "Low confidence"
    Confidence.INSUFFICIENT_DATA -> "Not enough data"
}

fun confidenceHelp(confidence: Confidence): String = when (confidence) {
    Confidence.HIGH -> "There is plenty of regular sales history, so this estimate should be fairly reliable."
    Confidence.MEDIUM -> "The estimate is reasonable, but sales vary from week to week, so treat it as a guide."
    Confidence.LOW -> "Sales are irregular or the history is short, so expect the real number to differ."
    Confidence.INSUFFICIENT_DATA -> "There is too little history for a proper forecast. This is only a simple average."
}

fun forecastMethodLabel(method: ForecastMethod): String = when (method) {
    ForecastMethod.ETS -> "Exponential smoothing (ETS)"
    ForecastMethod.CROSTON_SBA -> "Croston/SBA (for items that sell now and then)"
    ForecastMethod.MEAN_FALLBACK -> "Simple average (not enough history)"
}

fun demandPatternLabel(pattern: DemandPattern): String = when (pattern) {
    DemandPattern.SMOOTH -> "Smooth: steady sales"
    DemandPattern.ERRATIC -> "Erratic: sizes vary a lot"
    DemandPattern.INTERMITTENT -> "Intermittent: many days without sales"
    DemandPattern.LUMPY -> "Lumpy: sparse and uneven"
    DemandPattern.INSUFFICIENT_DATA -> "Not enough data to tell"
}

fun urgencyLabel(urgency: Urgency): String = when (urgency) {
    Urgency.OUT_OF_STOCK -> "Critical: out of stock"
    Urgency.ORDER_NOW -> "High: order now"
    Urgency.ORDER_SOON -> "Medium: order soon"
    Urgency.WATCH -> "Watch"
    Urgency.OK -> "Normal"
}

@Composable
fun ConfidenceChip(confidence: Confidence, modifier: Modifier = Modifier) {
    val kind = when (confidence) {
        Confidence.HIGH -> ChipKind.SUCCESS
        Confidence.MEDIUM -> ChipKind.INFO
        Confidence.LOW -> ChipKind.WARNING
        Confidence.INSUFFICIENT_DATA -> ChipKind.NEUTRAL
    }
    StatusChip(confidenceLabel(confidence), kind, modifier)
}

@Composable
fun UrgencyChip(urgency: Urgency, modifier: Modifier = Modifier) {
    val kind = when (urgency) {
        Urgency.OUT_OF_STOCK -> ChipKind.ERROR
        Urgency.ORDER_NOW -> ChipKind.ERROR
        Urgency.ORDER_SOON -> ChipKind.WARNING
        Urgency.WATCH -> ChipKind.INFO
        Urgency.OK -> ChipKind.SUCCESS
    }
    StatusChip(urgencyLabel(urgency), kind, modifier)
}

@Composable
fun StockStatusChip(status: StockStatus, modifier: Modifier = Modifier) {
    when (status) {
        StockStatus.NOT_STOCKED -> StatusChip("Not stocked", ChipKind.NEUTRAL, modifier)
        StockStatus.OUT_OF_STOCK -> StatusChip("Out of stock", ChipKind.ERROR, modifier)
        StockStatus.LOW_STOCK -> StatusChip("Low stock", ChipKind.WARNING, modifier)
        StockStatus.IN_STOCK -> StatusChip("In stock", ChipKind.SUCCESS, modifier)
    }
}

/** A growth or decline figure with an arrow and a sign, so it is readable without colour. null = not enough history. */
@Composable
fun GrowthText(percent: Double?, modifier: Modifier = Modifier) {
    val text: String
    val color: Color
    when {
        percent == null -> {
            text = "No trend yet"
            color = MaterialTheme.colorScheme.onSurfaceVariant
        }
        percent > 0.05 -> {
            text = "▲ +" + formatPercent(percent)
            color = MaterialTheme.extra.success
        }
        percent < -0.05 -> {
            text = "▼ " + formatPercent(percent)
            color = MaterialTheme.colorScheme.error
        }
        else -> {
            text = "■ 0.0%"
            color = MaterialTheme.colorScheme.onSurfaceVariant
        }
    }
    Text(text, modifier = modifier, color = color, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
}

/** An expected value with the backend's lower and upper estimate. */
@Composable
fun RangeCard(
    title: String,
    estimate: RangeEstimate,
    format: (Double) -> String,
    modifier: Modifier = Modifier,
    caption: String? = null,
) {
    SurfaceCard(modifier = modifier) {
        Column(Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Text(format(estimate.expected), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(
                "Likely " + format(estimate.lower) + " to " + format(estimate.upper),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (caption != null) {
                Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun DetailLine(label: String, value: String, modifier: Modifier = Modifier, bold: Boolean = false) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.padding(horizontal = 6.dp))
        Text(
            value,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

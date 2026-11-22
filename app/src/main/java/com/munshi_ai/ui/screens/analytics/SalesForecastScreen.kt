package com.munshi_ai.ui.screens.analytics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.munshi_ai.analytics.ChartPoint
import com.munshi_ai.analytics.DemandForecast
import com.munshi_ai.analytics.ForecastPeriod
import com.munshi_ai.analytics.SalesForecast
import com.munshi_ai.analytics.TargetType
import com.munshi_ai.data.repository.CategoryInfo
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.ui.common.DateRanges
import com.munshi_ai.ui.common.LocalAppConfig
import com.munshi_ai.ui.common.formatDay
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.components.EmptyState
import com.munshi_ai.ui.components.ProductPickerDialog
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.components.TextInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class ForecastScope(val label: String) {
    SHOP("Whole shop"),
    PRODUCT("One product"),
    CATEGORY("A category"),
}

private enum class PeriodChoice(val label: String) {
    WEEK("Next week"),
    MONTH("Next month"),
    YEAR("Next year"),
    CUSTOM("Custom dates"),
}

private enum class ShopMetric(val label: String) {
    REVENUE("Revenue"),
    PROFIT("Gross profit"),
//    QUANTITY("Quantity"),
}

private sealed interface ForecastView {
    data class Shop(val forecast: SalesForecast) : ForecastView
    data class Demand(val forecast: DemandForecast) : ForecastView
}

private fun <A, B> Load<A>.mapTo(transform: (A) -> B): Load<B> = when (this) {
    is Load.Ready -> Load.Ready(transform(value))
    is Load.Failed -> this
    is Load.Idle -> Load.Idle
    is Load.Loading -> Load.Loading
}

private data class QuantityBucket(val label: String, val quantity: Double)

/**
 * Same split the backend uses for the shop: single days up to 14 days, 7-day weeks up to 92 days, months beyond.
 * Product and category forecasts come as a daily series, so their expected quantities are added up per slice here.
 * (Only the backend's own forecast values are added; nothing is predicted in the app.)
 */
private fun bucketQuantities(series: List<ChartPoint>, days: Int): List<QuantityBucket> {
    val future = series.filter { it.forecast != null }
    if (future.isEmpty()) return emptyList()
    return when {
        days <= 14 -> future.map { QuantityBucket(formatDay(it.date), it.forecast ?: 0.0) }
        days <= 92 -> future.chunked(7).mapIndexed { index, chunk ->
            QuantityBucket(
                "Week ${index + 1} (${formatDay(chunk.first().date)} to ${formatDay(chunk.last().date)})",
                chunk.sumOf { it.forecast ?: 0.0 },
            )
        }
        else -> future.groupBy { it.date.substring(0, 7) }.map { entry ->
            QuantityBucket(entry.key, entry.value.sumOf { it.forecast ?: 0.0 })
        }
    }
}

/**
 * Page 2, Sales forecast. Backend calls used (through AnalyticsStore, which caches them):
 *  - salesForecast(period)               for "Whole shop"
 *  - productForecast(productId, period)  for "One product"
 *  - categoryForecast(categoryId, period) for "A category"
 */
@Composable
fun SalesForecastScreen(repo: MunshiRepository, store: AnalyticsStore, onRefresh: () -> Unit) {
    val symbol = LocalAppConfig.current.symbol
    var scopeName by rememberSaveable { mutableStateOf(ForecastScope.SHOP.name) }
    var periodName by rememberSaveable { mutableStateOf(PeriodChoice.WEEK.name) }
    var metricName by rememberSaveable { mutableStateOf(ShopMetric.REVENUE.name) }
    var customStart by rememberSaveable { mutableStateOf(DateRanges.today()) }
    var customEnd by rememberSaveable { mutableStateOf(DateRanges.daysAgo(-29)) }
    var appliedStart by rememberSaveable { mutableStateOf(DateRanges.today()) }
    var appliedEnd by rememberSaveable { mutableStateOf(DateRanges.daysAgo(-29)) }
    var customError by remember { mutableStateOf<String?>(null) }
    var productId by rememberSaveable { mutableStateOf(-1L) }
    var productName by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable { mutableStateOf(-1L) }
    var showPicker by remember { mutableStateOf(false) }
    var categories by remember { mutableStateOf(emptyList<CategoryInfo>()) }
    var retry by remember { mutableStateOf(0) }
    var state by remember { mutableStateOf<Load<ForecastView>>(Load.Idle) }

    val scope = ForecastScope.valueOf(scopeName)
    val periodChoice = PeriodChoice.valueOf(periodName)
    val metric = ShopMetric.valueOf(metricName)

    val period: ForecastPeriod = when (periodChoice) {
        PeriodChoice.WEEK -> ForecastPeriod.NextWeek
        PeriodChoice.MONTH -> ForecastPeriod.NextMonth
        PeriodChoice.YEAR -> ForecastPeriod.NextYear
        PeriodChoice.CUSTOM -> ForecastPeriod.DateRange(appliedStart, appliedEnd)
    }
    val periodKey = if (periodChoice == PeriodChoice.CUSTOM) "$appliedStart..$appliedEnd" else periodChoice.name
    val selectionReady = scope == ForecastScope.SHOP ||
        (scope == ForecastScope.PRODUCT && productId >= 0) ||
        (scope == ForecastScope.CATEGORY && categoryId >= 0)

    LaunchedEffect(Unit) {
        categories = withContext(Dispatchers.IO) { repo.products.listCategories() }
    }

    LaunchedEffect(scopeName, periodKey, productId, categoryId, retry) {
        if (!selectionReady) {
            state = Load.Idle
            return@LaunchedEffect
        }
        state = Load.Loading
        state = when (scope) {
            ForecastScope.SHOP -> store.shopForecast(period, "shop|$periodKey").mapTo { ForecastView.Shop(it) }
            ForecastScope.PRODUCT -> store.productForecast(productId, period, "product|$productId|$periodKey").mapTo { ForecastView.Demand(it) }
            ForecastScope.CATEGORY -> store.categoryForecast(categoryId, period, "category|$categoryId|$periodKey").mapTo { ForecastView.Demand(it) }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SurfaceCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader("What do you want to forecast?")
                    ChipChoice(ForecastScope.entries.toList(), scope, { it.label }, { scopeName = it.name })
                    if (scope == ForecastScope.PRODUCT) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (productName.isBlank()) "No product chosen" else productName,
                                modifier = Modifier.weight(1f),
                                fontWeight = FontWeight.SemiBold,
                            )
                            OutlinedButton(onClick = { showPicker = true }) {
                                Text(if (productName.isBlank()) "Choose product" else "Change")
                            }
                        }
                    }
                    if (scope == ForecastScope.CATEGORY) {
                        if (categories.isEmpty()) {
                            Text(
                                "You have no product categories yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            ChipChoice(
                                options = categories,
                                selected = categories.firstOrNull { it.id == categoryId },
                                label = { it.name },
                                onSelect = { categoryId = it.id },
                            )
                        }
                    }
                    SectionHeader("For which period?", subtitle = "Forecasts start today")
                    ChipChoice(PeriodChoice.entries.toList(), periodChoice, { it.label }, { periodName = it.name })
                    if (periodChoice == PeriodChoice.CUSTOM) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextInput(customStart, { customStart = it; customError = null }, "From (yyyy-mm-dd)", modifier = Modifier.weight(1f))
                            TextInput(customEnd, { customEnd = it; customError = null }, "To (yyyy-mm-dd)", modifier = Modifier.weight(1f))
                        }
                        if (customError != null) {
                            Text(customError ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(
                            onClick = {
                                val start = customStart.trim()
                                val end = customEnd.trim()
                                customError = when {
                                    !DateRanges.isValid(start) || !DateRanges.isValid(end) -> "Use the format yyyy-mm-dd, for example ${DateRanges.today()}"
                                    start < DateRanges.today() -> "The start date cannot be before today"
                                    end < start -> "The end date cannot be before the start date"
                                    else -> null
                                }
                                if (customError == null) {
                                    appliedStart = start
                                    appliedEnd = end
                                }
                            },
                        ) { Text("Show forecast") }
                    }
                }
            }
        }

        if (!selectionReady) {
            item {
                EmptyState(
                    title = if (scope == ForecastScope.PRODUCT) "Choose a product" else "Choose a category",
                    message = "Pick one above to see its expected sales.",
                )
            }
        } else {
            item {
                LoadStateView(state, "Calculating the forecast", onRetry = { retry++ }) { view ->
                    when (view) {
                        is ForecastView.Shop -> ShopForecastContent(view.forecast, symbol, metric) { metricName = it.name }
                        is ForecastView.Demand -> DemandForecastContent(view.forecast, symbol)
                    }
                }
            }
        }
    }

    if (showPicker) {
        ProductPickerDialog(
            repo = repo,
            onPick = { product ->
                productId = product.id
                productName = product.name
                showPicker = false
            },
            onDismiss = { showPicker = false },
        )
    }
}

@Composable
private fun ShopForecastContent(
    forecast: SalesForecast,
    symbol: String,
    metric: ShopMetric,
    onMetric: (ShopMetric) -> Unit,
) {
    val money: (Double) -> String = { formatMoney(symbol, it) }
    val quantity: (Double) -> String = { formatQuantity(it) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Whole shop · " + formatDay(forecast.startDate) + " to " + formatDay(forecast.endDate) + " (" + forecast.days + " days)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RangeCard("Expected revenue", forecast.revenue, money, Modifier.weight(1f))
            RangeCard("Expected gross profit", forecast.grossProfit, money, Modifier.weight(1f))
        }
//        RangeCard(
//            title = "Expected quantity sold",
//            estimate = forecast.quantity,
//            format = quantity,
//            caption = "Adds up every unit (kg, pieces, packets...), so use revenue and profit for money decisions.",
//        )

        SurfaceCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader("Past sales and forecast", subtitle = "Solid line: what happened. Dashed line: what is expected.")
                ChipChoice(ShopMetric.entries.toList(), metric, { it.label }, onMetric)
                ForecastChart(
                    points = when (metric) {
                        ShopMetric.REVENUE -> forecast.revenueSeries
                        ShopMetric.PROFIT -> forecast.grossProfitSeries
//                        ShopMetric.QUANTITY -> forecast.quantitySeries
                    },
//                    valueFormat = if (metric == ShopMetric.QUANTITY) quantity else money,
                      valueFormat = money,
                )
            }
        }

        SurfaceCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(breakdownTitle(forecast.days), subtitle = "Expected totals")
                forecast.breakdown.forEach { bucket ->
                    Column {
                        Text(
                            if (Regex("\\d{4}-\\d{2}-\\d{2}").matches(bucket.label)) formatDay(bucket.label) else bucket.label,
                            fontWeight = FontWeight.SemiBold,
                        )
                        DetailLine("Revenue", money(bucket.revenue))
                        DetailLine("Gross profit", money(bucket.grossProfit))
//                        DetailLine("Quantity", quantity(bucket.quantity))
                    }
                }
            }
        }

        AboutForecastCard(
            method = forecastMethodLabel(forecast.method),
            confidenceChip = { ConfidenceChip(forecast.confidence) },
            confidenceText = confidenceHelp(forecast.confidence),
            historyDays = forecast.historyDays,
            notes = forecast.notes,
            extra = null,
        )
    }
}

@Composable
private fun DemandForecastContent(forecast: DemandForecast, symbol: String) {
    val money: (Double) -> String = { formatMoney(symbol, it) }
    val unit = forecast.unit?.let { " $it" } ?: ""
    val quantity: (Double) -> String = { formatQuantity(it) + unit }
    val buckets = bucketQuantities(forecast.series, forecast.days)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            (if (forecast.target == TargetType.CATEGORY) "Category " else "") + forecast.name + " · " +
                formatDay(forecast.startDate) + " to " + formatDay(forecast.endDate) + " (" + forecast.days + " days)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
//        RangeCard(
//            title = "Expected quantity sold",
//            estimate = forecast.quantity,
//            format = quantity,
//            caption = if (forecast.target == TargetType.CATEGORY) "Adds up the units of the products in this category." else null,
//        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RangeCard("Expected revenue", forecast.revenue, money, Modifier.weight(1f))
            RangeCard("Expected gross profit", forecast.grossProfit, money, Modifier.weight(1f))
        }
        Text(
            "Revenue and profit are estimates: the expected quantity multiplied by the recent revenue and profit per unit.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        SurfaceCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader("Past sales and forecast", subtitle = "Quantity per day. Solid line: what happened. Dashed line: what is expected.")
                ForecastChart(points = forecast.series, valueFormat = quantity)
                DetailLine("Average expected per day", quantity(forecast.averageDailyDemand), bold = true)
            }
        }

        if (buckets.isNotEmpty()) {
            SurfaceCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionHeader(breakdownTitle(forecast.days), subtitle = "Expected quantity")
                    buckets.forEach { bucket -> DetailLine(bucket.label, quantity(bucket.quantity)) }
                }
            }
        }

        AboutForecastCard(
            method = forecastMethodLabel(forecast.method),
            confidenceChip = { ConfidenceChip(forecast.confidence) },
            confidenceText = confidenceHelp(forecast.confidence),
            historyDays = forecast.historyDays,
            notes = forecast.notes,
            extra = {
                DetailLine("Demand pattern", demandPatternLabel(forecast.demandPattern))
                forecast.intermittent?.let { stats ->
                    DetailLine("Average sale size", formatQuantity(stats.averageDemandSize) + unit)
                    DetailLine("Days between sales", formatQuantity(stats.averageIntervalDays))
                    DetailLine("Expected per day", formatQuantity(stats.expectedDemandPerDay) + unit)
                    if (stats.usesSbaCorrection) {
                        Text(
                            "A correction (SBA) is applied so that rarely sold items are not over-forecast.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
        )
    }
}

private fun breakdownTitle(days: Int): String = when {
    days <= 14 -> "Day by day"
    days <= 92 -> "Week by week"
    else -> "Month by month"
}

@Composable
private fun AboutForecastCard(
    method: String,
    confidenceChip: @Composable () -> Unit,
    confidenceText: String,
    historyDays: Int,
    notes: List<String>,
    extra: (@Composable () -> Unit)?,
) {
    SurfaceCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader("How this forecast was made")
            DetailLine("Method", method)
            DetailLine("History used", "$historyDays days (complete days up to yesterday)")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Confidence", color = MaterialTheme.colorScheme.onSurfaceVariant)
                confidenceChip()
            }
            Text(confidenceText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (extra != null) extra()
//            if (notes.isNotEmpty()) {
//                Spacer(Modifier.height(2.dp))
//                Text("Notes", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
//                notes.forEach { note ->
//                    Text("• $note", style = MaterialTheme.typography.bodySmall)
//                }
//            }
        }
    }
}

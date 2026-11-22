package com.munshi_ai.ui.screens.analytics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.munshi_ai.analytics.AnalyticsConfig
import com.munshi_ai.analytics.BusinessRecommendations
import com.munshi_ai.analytics.InventoryIntelligence
import com.munshi_ai.analytics.PerformanceItem
import com.munshi_ai.analytics.PerformanceReport
import com.munshi_ai.analytics.SalesForecast
import com.munshi_ai.analytics.Urgency
import com.munshi_ai.ui.common.LocalAppConfig
import com.munshi_ai.ui.common.formatDay
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.components.ChipKind
import com.munshi_ai.ui.components.NoticeCard
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.StatCard
import com.munshi_ai.ui.components.StatusChip
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.navigation.Route
import com.munshi_ai.ui.navigation.Routes
import com.munshi_ai.ui.theme.extra

/**
 * Page 1, Overview. Backend calls used (all through AnalyticsStore):
 *  - salesForecast(NextWeek / NextMonth)  -> expected revenue, gross profit, confidence
 *  - performance()                         -> best-performing product
 *  - inventory()                           -> out of stock, replenishment, predicted stockouts
 *  - recommendations()                     -> declining-demand and overstock alerts
 */
@Composable
fun AnalyticsOverviewScreen(
    nav: AppNavigator,
    store: AnalyticsStore,
    onOpenTab: (AnalyticsTab) -> Unit,
    onRefresh: () -> Unit,
) {
    val symbol = LocalAppConfig.current.symbol
    var period by rememberSaveable { mutableStateOf("WEEK") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ---- expected sales
        item {
            SurfaceCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader("Expected sales", subtitle = "What the shop is likely to earn")
                    ChipChoice(
                        options = listOf("WEEK", "MONTH"),
                        selected = period,
                        label = { if (it == "WEEK") "Next week" else "Next month" },
                        onSelect = { period = it },
                    )
                    LoadStateView(
                        state = if (period == "WEEK") store.weekForecast else store.monthForecast,
                        loadingMessage = "Calculating the forecast",
                        onRetry = onRefresh,
                    ) { forecast -> ForecastSummary(forecast, symbol, onSeeDetails = { onOpenTab(AnalyticsTab.FORECAST) }) }
                }
            }
        }

        // ---- inventory counters and the lists that need attention
        item {
            LoadStateView(
                state = store.inventory,
                loadingMessage = "Checking your stock",
                onRetry = onRefresh,
            ) { inventory -> InventoryCards(inventory, onOpenTab) }
        }

        // ---- best product
        item {
            SurfaceCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(
                        "Best-performing product",
                        subtitle = "By revenue over the last 90 days",
                        actionLabel = "Performance",
                        onAction = { onOpenTab(AnalyticsTab.PERFORMANCE) },
                    )
                    LoadStateView(store.performance, "Ranking your products", onRefresh) { report ->
                        BestProduct(report, symbol, nav)
                    }
                }
            }
        }

        item {
            LoadStateView(
                state = store.inventory,
                loadingMessage = "Checking your stock",
                onRetry = onRefresh,
            ) { inventory -> StockLists(inventory, nav, onOpenTab) }
        }

        item {
            LoadStateView(store.recommendations, "Looking for alerts", onRefresh) { advice ->
                AlertCards(advice, nav, onOpenTab)
            }
        }
    }
}

@Composable
private fun ForecastSummary(forecast: SalesForecast, symbol: String, onSeeDetails: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            formatDay(forecast.startDate) + " to " + formatDay(forecast.endDate),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RangeCard("Revenue", forecast.revenue, { formatMoney(symbol, it) }, Modifier.weight(1f))
            RangeCard("Gross profit", forecast.grossProfit, { formatMoney(symbol, it) }, Modifier.weight(1f))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ConfidenceChip(forecast.confidence)
            Text(
                forecast.historyDays.toString() + " days of history",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            confidenceHelp(forecast.confidence),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        forecast.notes.firstOrNull()?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.TextButton(onClick = onSeeDetails) { Text("See the full forecast") }
    }
}

@Composable
private fun InventoryCards(inventory: InventoryIntelligence, onOpenTab: (AnalyticsTab) -> Unit) {
    val outOfStock = inventory.items.count { it.currentStock <= 0.0 }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (outOfStock > 0) {
            NoticeCard(
                title = "$outOfStock product(s) out of stock",
                message = "Customers asking for these cannot be served until you restock.",
                kind = ChipKind.ERROR,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard(
                title = "Need replenishment",
                value = inventory.reorderRecommendations.size.toString(),
                caption = "Order now or soon",
                icon = Icons.Filled.Add,
                tint = MaterialTheme.extra.warning,
                tintContainer = MaterialTheme.extra.warningContainer,
                onClick = { onOpenTab(AnalyticsTab.INVENTORY) },
                modifier = Modifier.weight(1f),
            )
            StatCard(
                title = "Predicted stockouts",
                value = inventory.stockoutPredictions.size.toString(),
                caption = "Within the next ${AnalyticsConfig().stockoutHorizonDays} days",
                icon = Icons.Filled.Warning,
                tint = MaterialTheme.colorScheme.error,
                tintContainer = MaterialTheme.colorScheme.errorContainer,
                onClick = { onOpenTab(AnalyticsTab.INVENTORY) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BestProduct(report: PerformanceReport, symbol: String, nav: AppNavigator) {
    val best = report.bestProducts.byRevenue.firstOrNull()
    if (best == null) {
        Text(
            "No product has sold in the last ${report.windowDays} days.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    BestProductRow(best, symbol, nav)
    val topQuantity = report.bestProducts.byQuantity.firstOrNull()
    val topProfit = report.bestProducts.byGrossProfit.firstOrNull()
    if (topQuantity != null && topQuantity.id != best.id) {
        Text(
            "Most units sold: " + topQuantity.name + " (" + formatQuantity(topQuantity.quantity) + " " + (topQuantity.unit ?: "") + ")",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (topProfit != null && topProfit.id != best.id) {
        Text(
            "Most profit: " + topProfit.name + " (" + formatMoney(symbol, topProfit.grossProfit) + ")",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BestProductRow(item: PerformanceItem, symbol: String, nav: AppNavigator) {
    val productId = item.id
    SurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = if (productId != null) ({ nav.push(Route(Routes.PRODUCT, productId)) }) else null,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Revenue " + formatMoney(symbol, item.revenue) + " · " + formatPercent(item.revenueSharePercent) + " of all sales",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Profit " + formatMoney(symbol, item.grossProfit) + (item.marginPercent?.let { " (" + formatPercent(it) + " margin)" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            GrowthText(item.quantityGrowthPercent)
        }
    }
}

@Composable
private fun StockLists(inventory: InventoryIntelligence, nav: AppNavigator, onOpenTab: (AnalyticsTab) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SurfaceCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    "Products to replenish",
                    subtitle = "${inventory.reorderRecommendations.size} need an order",
                    actionLabel = "See all",
                    onAction = { onOpenTab(AnalyticsTab.INVENTORY) },
                )
                if (inventory.reorderRecommendations.isEmpty()) {
                    Text(
                        "Nothing needs ordering right now.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                inventory.reorderRecommendations.take(3).forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Order " + formatQuantity(item.recommendedOrderQuantity) + " " + item.unit,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        UrgencyChip(item.urgency)
                    }
                }
            }
        }
        SurfaceCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    "Predicted stockouts",
                    subtitle = "${inventory.stockoutPredictions.size} product(s) expected to run out",
                    actionLabel = "See all",
                    onAction = { onOpenTab(AnalyticsTab.INVENTORY) },
                )
                if (inventory.stockoutPredictions.isEmpty()) {
                    Text(
                        "No stockout is expected soon.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                inventory.stockoutPredictions.take(3).forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                formatQuantity(item.currentStock) + " " + item.unit + " left",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(item.estimatedStockoutDate?.let { formatDay(it) } ?: "-", fontWeight = FontWeight.Bold)
                            Text(
                                item.daysUntilStockout?.let { if (it <= 0) "today" else "in $it day(s)" } ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = if ((item.daysUntilStockout ?: 99) <= 3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertCards(advice: BusinessRecommendations, nav: AppNavigator, onOpenTab: (AnalyticsTab) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SurfaceCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    "Declining demand",
                    subtitle = "${advice.decliningDemand.size} product(s) or categories selling less",
                    actionLabel = "See all",
                    onAction = { onOpenTab(AnalyticsTab.ADVICE) },
                )
                if (advice.decliningDemand.isEmpty()) {
                    Text(
                        "No clear drop in demand.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                advice.decliningDemand.take(3).forEach { alert ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(alert.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (alert.isCategory) "Category" else "Product",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        GrowthText(alert.quantityGrowthPercent)
                    }
                }
            }
        }
        SurfaceCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    "Overstock",
                    subtitle = "${advice.overstock.size} product(s) with too much stock",
                    actionLabel = "See all",
                    onAction = { onOpenTab(AnalyticsTab.ADVICE) },
                )
                if (advice.overstock.isEmpty()) {
                    Text(
                        "No overstock found.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                advice.overstock.take(3).forEach { warning ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(warning.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                formatQuantity(warning.currentStock) + " " + warning.unit + " in stock",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        StatusChip("Extra " + formatQuantity(warning.excessQuantity) + " " + warning.unit, ChipKind.WARNING)
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

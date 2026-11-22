package com.munshi_ai.ui.screens.analytics

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.munshi_ai.analytics.Associations
import com.munshi_ai.analytics.BusinessRecommendations
import com.munshi_ai.analytics.DecliningAlert
import com.munshi_ai.analytics.OverstockWarning
import com.munshi_ai.analytics.RelatedCategory
import com.munshi_ai.analytics.RelatedProduct
import com.munshi_ai.ui.common.formatDay
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.components.ChipKind
import com.munshi_ai.ui.components.EmptyState
import com.munshi_ai.ui.components.NoticeCard
import com.munshi_ai.ui.components.SearchField
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.StatusChip
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.navigation.Route
import com.munshi_ai.ui.navigation.Routes
import java.util.Locale

private fun formatLift(lift: Double): String = String.format(Locale.US, "%.2f", lift) + "x"

/**
 * Page 5, Business recommendations. Backend call used (through AnalyticsStore): recommendations().
 * Parts shown: relatedProducts and relatedCategories (either suggestions or the backend's "insufficient data"
 * message), decliningDemand, overstock, and a pointer to replenishProducts / replenishCategories.
 */
@Composable
fun RecommendationsScreen(
    nav: AppNavigator,
    store: AnalyticsStore,
    onOpenTab: (AnalyticsTab) -> Unit,
    onRefresh: () -> Unit,
) {
    var search by rememberSaveable { mutableStateOf("") }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    val state = store.recommendations
    val advice: BusinessRecommendations? = (state as? Load.Ready)?.value
    val query = search.trim()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (advice == null) {
            item { LoadStateView(state, "Looking for useful advice", onRefresh) { } }
        } else {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Suggestions from your sales and stock, as of " + formatDay(advice.asOfDate) + ". You decide what to do with them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SearchField(search, { search = it }, "Search these suggestions")
                }
            }

            // ---- replenishment pointer
            item {
                SurfaceCard(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Replenishment", fontWeight = FontWeight.SemiBold)
                            Text(
                                "${advice.replenishProducts.size} product(s) in ${advice.replenishCategories.size} categor" +
                                    (if (advice.replenishCategories.size == 1) "y" else "ies") + " need an order",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(onClick = { onOpenTab(AnalyticsTab.INVENTORY) }) { Text("See details") }
                    }
                }
            }

            // ---- frequently bought together: products
            item {
                SectionHeader(
                    "Frequently bought together",
                    subtitle = "Products customers often buy in the same sale",
                    actionLabel = if (showHelp) "Hide help" else "What do these mean?",
                    onAction = { showHelp = !showHelp },
                )
            }
            if (showHelp) {
                item {
                    NoticeCard(
                        title = "How to read these numbers",
                        message = "Support: how many sales contain these products together.\n" +
                            "Confidence: when customers buy the other products, how often they also buy this one.\n" +
                            "Lift: above 1.0x means they are bought together more often than by chance.",
                    )
                }
            }
            when (val related = advice.relatedProducts) {
                is Associations.Available -> {
                    val shown = related.suggestions.filter {
                        query.isEmpty() || it.name.contains(query, true) || it.boughtWith.any { other -> other.contains(query, true) }
                    }
                    item {
                        Text(
                            "Based on ${related.basketCount} past sale(s).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (shown.isEmpty()) {
                        item {
                            EmptyState(
                                if (related.suggestions.isEmpty()) "No combinations found" else "No match",
                                if (related.suggestions.isEmpty()) "No products are bought together often enough yet." else "Nothing matches \"$search\".",
                            )
                        }
                    }
                    items(shown, key = { it.productId }) { suggestion ->
                        RelatedProductCard(suggestion) { nav.push(Route(Routes.PRODUCT, suggestion.productId)) }
                    }
                }
                is Associations.Insufficient -> {
                    item {
                        NoticeCard(
                            title = "Not enough purchase history yet",
                            message = related.message + "\n\nSales found: ${related.basketCount}. Sales with two or more products: ${related.multiItemBaskets}.",
                            kind = ChipKind.WARNING,
                        )
                    }
                }
            }

            // ---- frequently bought together: categories
            item {
                SectionHeader("Categories bought together", subtitle = "Groups of products that sell side by side")
            }
            when (val related = advice.relatedCategories) {
                is Associations.Available -> {
                    val shown = related.suggestions.filter {
                        query.isEmpty() || it.name.contains(query, true) || it.boughtWith.any { other -> other.contains(query, true) }
                    }
                    if (shown.isEmpty()) {
                        item {
                            EmptyState(
                                if (related.suggestions.isEmpty()) "No combinations found" else "No match",
                                if (related.suggestions.isEmpty()) "No categories are bought together often enough yet." else "Nothing matches \"$search\".",
                            )
                        }
                    }
                    items(shown, key = { it.categoryId }) { suggestion -> RelatedCategoryCard(suggestion) }
                }
                is Associations.Insufficient -> {
                    item {
                        NoticeCard(
                            title = "Not enough purchase history yet",
                            message = related.message + "\n\nSales found: ${related.basketCount}. Sales with two or more products: ${related.multiItemBaskets}.",
                            kind = ChipKind.WARNING,
                        )
                    }
                }
            }

            // ---- declining demand
            val declining = advice.decliningDemand.filter { query.isEmpty() || it.name.contains(query, true) }
            item {
                SectionHeader("Declining demand", subtitle = "Selling less than in the previous period")
            }
            if (declining.isEmpty()) {
                item {
                    EmptyState(
                        if (advice.decliningDemand.isEmpty()) "No clear drop in demand" else "No match",
                        if (advice.decliningDemand.isEmpty()) "Nothing is selling much less than before." else "Nothing matches \"$search\".",
                    )
                }
            }
            items(declining, key = { (if (it.isCategory) "c" else "p") + (it.id ?: -1L) + it.name }) { alert ->
                DecliningCard(alert, onOpen = if (!alert.isCategory && alert.id != null) alert.id else null) { id ->
                    nav.push(Route(Routes.PRODUCT, id))
                }
            }

            // ---- overstock
            val overstock = advice.overstock.filter { query.isEmpty() || it.name.contains(query, true) }
            item {
                SectionHeader("Overstock warnings", subtitle = "Stock that will take a long time to sell")
            }
            if (overstock.isEmpty()) {
                item {
                    EmptyState(
                        if (advice.overstock.isEmpty()) "No overstock" else "No match",
                        if (advice.overstock.isEmpty()) "No product has far more stock than it needs." else "Nothing matches \"$search\".",
                    )
                }
            }
            items(overstock, key = { it.productId }) { warning ->
                OverstockCard(warning) { nav.push(Route(Routes.PRODUCT, warning.productId)) }
            }
        }
    }
}

@Composable
private fun RelatedProductCard(item: RelatedProduct, onOpen: () -> Unit) {
    SurfaceCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                StockStatusChip(item.stockStatus)
            }
            Text(
                "Often bought with: " + item.boughtWith.joinToString(", "),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Metric("Support", formatFraction(item.support))
                Metric("Confidence", formatFraction(item.confidence))
                Metric("Lift", formatLift(item.lift))
            }
            if (item.worthStocking) {
                StatusChip("Worth stocking", ChipKind.WARNING)
            } else {
                StatusChip("Already well stocked", ChipKind.SUCCESS)
            }
        }
    }
}

@Composable
private fun RelatedCategoryCard(item: RelatedCategory) {
    SurfaceCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "Often bought with: " + item.boughtWith.joinToString(", "),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Metric("Support", formatFraction(item.support))
                Metric("Confidence", formatFraction(item.confidence))
                Metric("Lift", formatLift(item.lift))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusChip("${item.activeProducts} active product(s)", ChipKind.NEUTRAL)
                if (item.productsLowOrOut > 0) {
                    StatusChip("${item.productsLowOrOut} low or out of stock", ChipKind.WARNING)
                } else {
                    StatusChip("Well stocked", ChipKind.SUCCESS)
                }
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DecliningCard(alert: DecliningAlert, onOpen: Long?, open: (Long) -> Unit) {
    SurfaceCard(
        Modifier.fillMaxWidth(),
        onClick = if (onOpen != null) ({ open(onOpen) }) else null,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
            DetailLine("Recent sales", formatQuantity(alert.recentQuantity) + " units")
            DetailLine("Previous sales", formatQuantity(alert.previousQuantity) + " units")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Revenue change", color = MaterialTheme.colorScheme.onSurfaceVariant)
                GrowthText(alert.revenueGrowthPercent)
            }
        }
    }
}

@Composable
private fun OverstockCard(warning: OverstockWarning, onOpen: () -> Unit) {
    SurfaceCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(warning.name, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                StatusChip("Overstock", ChipKind.WARNING)
            }
            DetailLine("Current stock", formatQuantity(warning.currentStock) + " " + warning.unit)
            DetailLine("Average daily demand", formatQuantity(warning.averageDailyDemand) + " " + warning.unit)
            DetailLine("Days of stock cover", warning.daysOfCover?.let { formatQuantity(it) } ?: "No sales")
            DetailLine("Excess quantity", formatQuantity(warning.excessQuantity) + " " + warning.unit, bold = true)
            Text(warning.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

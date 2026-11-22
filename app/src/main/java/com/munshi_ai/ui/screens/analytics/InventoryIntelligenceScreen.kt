package com.munshi_ai.ui.screens.analytics

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.munshi_ai.analytics.CategoryReplenishment
import com.munshi_ai.analytics.InventoryIntelligence
import com.munshi_ai.analytics.ReplenishmentItem
import com.munshi_ai.analytics.Urgency
import com.munshi_ai.ui.common.formatDay
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.components.ChipKind
import com.munshi_ai.ui.components.EmptyState
import com.munshi_ai.ui.components.SearchField
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.StatCard
import com.munshi_ai.ui.components.StatusChip
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.navigation.Route
import com.munshi_ai.ui.navigation.Routes
import com.munshi_ai.ui.theme.extra

private enum class InventorySection(val label: String) {
    REORDER("Reorder"),
    STOCKOUT("Stockouts"),
    LOW("Low stock"),
    OUT("Out of stock"),
    CATEGORIES("Categories"),
}

private enum class Subtitle { ORDER, STOCKOUT, LEVEL }

private fun urgencyFilterLabel(name: String): String =
    if (name == "ALL") "All urgencies" else urgencyLabel(Urgency.valueOf(name)).substringBefore(":")

/**
 * Page 4, Inventory intelligence. Backend call used (through AnalyticsStore): inventory().
 * Lists shown: reorderRecommendations, stockoutPredictions, lowStock, items (for out-of-stock) and categories.
 * Urgency colours follow the backend's Urgency value; the app does not decide urgency itself.
 */
@Composable
fun InventoryIntelligenceScreen(nav: AppNavigator, store: AnalyticsStore, onRefresh: () -> Unit) {
    var sectionName by rememberSaveable { mutableStateOf(InventorySection.REORDER.name) }
    var urgencyName by rememberSaveable { mutableStateOf("ALL") }
    var search by rememberSaveable { mutableStateOf("") }
    val section = InventorySection.valueOf(sectionName)
    val state = store.inventory
    val inventory: InventoryIntelligence? = (state as? Load.Ready)?.value

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (inventory == null) {
            item { LoadStateView(state, "Checking your stock", onRefresh) { } }
        } else {
            val outOfStock = inventory.items.filter { it.currentStock <= 0.0 }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCard(
                            title = "Out of stock",
                            value = outOfStock.size.toString(),
                            caption = "Cannot be sold now",
                            icon = Icons.Filled.Warning,
                            tint = MaterialTheme.colorScheme.error,
                            tintContainer = MaterialTheme.colorScheme.errorContainer,
                            onClick = { sectionName = InventorySection.OUT.name },
                            modifier = Modifier.weight(1f),
                        )
                        StatCard(
                            title = "Low stock",
                            value = inventory.lowStock.size.toString(),
                            caption = "At or below your minimum",
                            icon = Icons.Filled.Warning,
                            tint = MaterialTheme.extra.warning,
                            tintContainer = MaterialTheme.extra.warningContainer,
                            onClick = { sectionName = InventorySection.LOW.name },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCard(
                            title = "Need replenishment",
                            value = inventory.reorderRecommendations.size.toString(),
                            caption = "Order now or soon",
                            icon = Icons.Filled.Add,
                            onClick = { sectionName = InventorySection.REORDER.name },
                            modifier = Modifier.weight(1f),
                        )
                        StatCard(
                            title = "Predicted stockouts",
                            value = inventory.stockoutPredictions.size.toString(),
                            caption = "Expected to run out",
                            icon = Icons.Filled.Warning,
                            tint = MaterialTheme.colorScheme.error,
                            tintContainer = MaterialTheme.colorScheme.errorContainer,
                            onClick = { sectionName = InventorySection.STOCKOUT.name },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            item {
                Text(
                    "As of " + formatDay(inventory.asOfDate) + ". Assumes delivery takes " + inventory.leadTimeDays +
                        " days, you restock every " + inventory.reviewPeriodDays + " days, and you want a " +
                        Math.round(inventory.serviceLevel * 100) + "% chance of not running out.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item { ChipChoice(InventorySection.entries.toList(), section, { it.label }, { sectionName = it.name }) }
            if (section != InventorySection.CATEGORIES) {
                item {
                    SearchField(search, { search = it }, "Search products")
                }
                item {
                    ChipChoice(
                        options = listOf("ALL") + Urgency.entries.filter { it != Urgency.OK }.map { it.name },
                        selected = urgencyName,
                        label = { urgencyFilterLabel(it) },
                        onSelect = { urgencyName = it },
                    )
                }
            }

            when (section) {
                InventorySection.CATEGORIES -> {
                    item { SectionHeader("By category", subtitle = "How many products in each category need ordering") }
                    if (inventory.categories.isEmpty()) {
                        item { EmptyState("No categories", "Your products are not grouped into categories yet.") }
                    }
                    items(inventory.categories, key = { (it.categoryId ?: -1L).toString() + it.name }) { category ->
                        CategoryRow(category)
                    }
                }
                else -> {
                    val source: List<ReplenishmentItem>
                    val subtitle: Subtitle
                    val emptyTitle: String
                    val emptyMessage: String
                    when (section) {
                        InventorySection.REORDER -> {
                            source = inventory.reorderRecommendations
                            subtitle = Subtitle.ORDER
                            emptyTitle = "Nothing to order"
                            emptyMessage = "No product needs ordering right now."
                        }
                        InventorySection.STOCKOUT -> {
                            source = inventory.stockoutPredictions
                            subtitle = Subtitle.STOCKOUT
                            emptyTitle = "No stockouts expected"
                            emptyMessage = "No product is expected to run out soon."
                        }
                        InventorySection.LOW -> {
                            source = inventory.lowStock
                            subtitle = Subtitle.LEVEL
                            emptyTitle = "No low-stock products"
                            emptyMessage = "Every product is above its minimum stock."
                        }
                        else -> {
                            source = outOfStock
                            subtitle = Subtitle.LEVEL
                            emptyTitle = "Nothing is out of stock"
                            emptyMessage = "Every product has some stock."
                        }
                    }
                    val shown = source.filter { item ->
                        (search.isBlank() || item.name.contains(search.trim(), ignoreCase = true)) &&
                            (urgencyName == "ALL" || item.urgency.name == urgencyName)
                    }
                    item {
                        SectionHeader(section.label, subtitle = "${shown.size} of ${source.size} product(s), most urgent first")
                    }
                    if (shown.isEmpty()) {
                        item {
                            EmptyState(
                                title = if (source.isEmpty()) emptyTitle else "No product matches",
                                message = if (source.isEmpty()) emptyMessage else "Try a different search or urgency.",
                            )
                        }
                    }
                    items(shown, key = { it.productId }) { item ->
                        InventoryItemCard(item, subtitle, onOpenProduct = { nav.push(Route(Routes.PRODUCT, item.productId)) })
                    }
                }
            }
        }
    }
}

@Composable
private fun InventoryItemCard(item: ReplenishmentItem, subtitle: Subtitle, onOpenProduct: () -> Unit) {
    var expanded by remember(item.productId) { mutableStateOf(false) }
    SurfaceCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .clickable { expanded = !expanded }
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (item.categoryName != null) {
                        Text(item.categoryName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                UrgencyChip(item.urgency)
            }
            when (subtitle) {
                Subtitle.ORDER -> Text(
                    "Order " + formatQuantity(item.recommendedOrderQuantity) + " " + item.unit + " · " + formatQuantity(item.currentStock) + " " + item.unit + " in stock",
                    fontWeight = FontWeight.Medium,
                )
                Subtitle.STOCKOUT -> Text(
                    "Runs out " + (item.estimatedStockoutDate?.let { formatDay(it) } ?: "-") + " · " +
                        (item.daysUntilStockout?.let { if (it <= 0) "today" else "in $it day(s)" } ?: "no date") +
                        " · " + formatQuantity(item.currentStock) + " " + item.unit + " left",
                    fontWeight = FontWeight.Medium,
                    color = if ((item.daysUntilStockout ?: 99) <= 3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                Subtitle.LEVEL -> Text(
                    formatQuantity(item.currentStock) + " " + item.unit + " in stock · minimum " + formatQuantity(item.minStock) + " " + item.unit,
                    fontWeight = FontWeight.Medium,
                )
            }
            Text(
                if (expanded) "Tap to hide details" else "Tap for details",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (expanded) {
                Spacer(Modifier.height(2.dp))
                DetailLine("Current stock", formatQuantity(item.currentStock) + " " + item.unit)
                DetailLine("Minimum stock", formatQuantity(item.minStock) + " " + item.unit)
                DetailLine("Average daily demand", formatQuantity(item.averageDailyDemand) + " " + item.unit)
                DetailLine("Safety stock", formatQuantity(item.safetyStock) + " " + item.unit)
                DetailLine("Reorder point", formatQuantity(item.reorderPoint) + " " + item.unit)
                DetailLine("Recommended order", formatQuantity(item.recommendedOrderQuantity) + " " + item.unit, bold = true)
                DetailLine("Order up to", formatQuantity(item.orderUpToLevel) + " " + item.unit)
                DetailLine("Days of stock left", item.daysOfCover?.let { formatQuantity(it) } ?: "No sales to measure")
                DetailLine("Delivery time", item.leadTimeDays.toString() + " days")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Forecast confidence", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ConfidenceChip(item.confidence)
                }
                Text(
                    confidenceHelp(item.confidence),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onOpenProduct) { Text("Open product") }
            }
        }
    }
}

@Composable
private fun CategoryRow(category: CategoryReplenishment) {
    SurfaceCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(category.name, fontWeight = FontWeight.SemiBold)
                Text(
                    "${category.activeProducts} active product(s)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusChip(
                    "${category.productsToReplenish} to replenish",
                    if (category.productsToReplenish > 0) ChipKind.WARNING else ChipKind.SUCCESS,
                )
                StatusChip(
                    "${category.urgentProducts} urgent",
                    if (category.urgentProducts > 0) ChipKind.ERROR else ChipKind.NEUTRAL,
                )
            }
        }
    }
}

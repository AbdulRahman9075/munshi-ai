package com.munshi_ai.ui.screens.analytics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.munshi_ai.analytics.AbcClass
import com.munshi_ai.analytics.AbcXyzCell
import com.munshi_ai.analytics.AnalyticsConfig
import com.munshi_ai.analytics.MovementClass
import com.munshi_ai.analytics.PerformanceItem
import com.munshi_ai.analytics.RankedLists
import com.munshi_ai.analytics.XyzClass
import com.munshi_ai.ui.common.LocalAppConfig
import com.munshi_ai.ui.common.formatDay
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.navigation.Route
import com.munshi_ai.ui.navigation.Routes
import com.munshi_ai.ui.theme.extra

private enum class RankScope(val label: String) {
    PRODUCTS("Products"),
    CATEGORIES("Categories"),
}

private enum class RankBy(val label: String) {
    REVENUE("By revenue"),
    PROFIT("By gross profit"),
}

private fun RankedLists.pick(by: RankBy): List<PerformanceItem> = when (by) {
    RankBy.REVENUE -> byRevenue
    RankBy.PROFIT -> byGrossProfit
}

private fun movementLabel(movement: MovementClass): String = when (movement) {
    MovementClass.FAST -> "Fast mover"
    MovementClass.NORMAL -> "Normal mover"
    MovementClass.SLOW -> "Slow mover"
    MovementClass.NONE -> "Not selling"
}

/**
 * Page 3, Product and category performance. Backend call used (through AnalyticsStore): performance().
 * Lists shown: bestProducts / worstProducts / bestCategories / worstCategories (by revenue and gross profit),
 * slowMovingProducts, decliningProducts, decliningCategories, abcXyzProducts, abcXyzCategories.
 * Performance uses complete days up to yesterday; today's sales are not included.
 */
@Composable
fun PerformanceScreen(nav: AppNavigator, store: AnalyticsStore, onRefresh: () -> Unit) {
    val symbol = LocalAppConfig.current.symbol
    var scopeName by rememberSaveable { mutableStateOf(RankScope.PRODUCTS.name) }
    var rankName by rememberSaveable { mutableStateOf(RankBy.REVENUE.name) }
    var detail by remember { mutableStateOf<PerformanceItem?>(null) }
    var detailIsCategory by remember { mutableStateOf(false) }
    var cell by remember { mutableStateOf<AbcXyzCell?>(null) }
    val scope = RankScope.valueOf(scopeName)
    val requestedRank = RankBy.valueOf(rankName)
    val isCategory = scope == RankScope.CATEGORIES
    val availableRanks = RankBy.entries
    val rankBy = requestedRank.takeIf { it in availableRanks } ?: RankBy.REVENUE

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            LoadStateView(store.performance, "Ranking your products", onRefresh) { report ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SurfaceCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SectionHeader(
                                "Show",
                                subtitle = "Last ${report.windowDays} days, " + formatDay(report.fromDate) + " to " + formatDay(report.toDate) +
                                    ". Today's sales are not included.",
                            )
                            ChipChoice(RankScope.entries.toList(), scope, { it.label }, { scopeName = it.name })
                            ChipChoice(availableRanks, rankBy, { it.label }, { rankName = it.name })
                        }
                    }
                    val best = (if (isCategory) report.bestCategories else report.bestProducts).pick(rankBy)
                    val worst = (if (isCategory) report.worstCategories else report.worstProducts).pick(rankBy)
                    RankingCard(
                        title = "Best performers",
                        subtitle = rankBy.label.lowercase(),
                        items = best,
                        rankBy = rankBy,
                        symbol = symbol,
                        emptyText = "Nothing has sold in this period yet.",
                    ) { item ->
                        detailIsCategory = isCategory
                        detail = item
                    }
                    RankingCard(
                        title = "Worst performers",
                        subtitle = rankBy.label.lowercase() + ". New products are left out for the first two weeks.",
                        items = worst,
                        rankBy = rankBy,
                        symbol = symbol,
                        emptyText = "No product is performing poorly.",
                    ) { item ->
                        detailIsCategory = isCategory
                        detail = item
                    }
                    if (!isCategory) {
                        RankingCard(
                            title = "Slow-moving products",
                            subtitle = "Sold on the fewest days recently",
                            items = report.slowMovingProducts.take(10),
                            rankBy = rankBy,
                            symbol = symbol,
                            emptyText = "No slow-moving products.",
                        ) { item ->
                            detailIsCategory = false
                            detail = item
                        }
                    }
                    RankingCard(
                        title = "Declining demand",
                        subtitle = if (isCategory) "Categories selling less than before" else "Products selling less than before",
                        items = if (isCategory) report.decliningCategories else report.decliningProducts,
                        rankBy = rankBy,
                        symbol = symbol,
                        emptyText = "No clear drop in demand.",
                    ) { item ->
                        detailIsCategory = isCategory
                        detail = item
                    }
//                    AbcXyzCard(
//                        cells = if (isCategory) report.abcXyzCategories else report.abcXyzProducts,
//                        isCategory = isCategory,
//                        onCell = { cell = it },
//                    )
                }
            }
        }
    }

    val shownDetail = detail
    if (shownDetail != null) {
        PerformanceDetailDialog(
            item = shownDetail,
            symbol = symbol,
            productId = if (detailIsCategory) null else shownDetail.id,
            onOpenProduct = { id ->
                detail = null
                nav.push(Route(Routes.PRODUCT, id))
            },
            onDismiss = { detail = null },
        )
    }
    val shownCell = cell
    val report = (store.performance as? Load.Ready)?.value
    if (shownCell != null && report != null) {
        val pool = if (isCategory) report.categories else report.products
        CellMembersDialog(
            cell = shownCell,
            members = shownCell.itemIds.mapNotNull { id -> pool.firstOrNull { it.id == id } },
            isCategory = isCategory,
            symbol = symbol,
            onOpen = { item ->
                cell = null
                detailIsCategory = isCategory
                detail = item
            },
            onDismiss = { cell = null },
        )
    }
}

@Composable
private fun RankingCard(
    title: String,
    subtitle: String,
    items: List<PerformanceItem>,
    rankBy: RankBy,
    symbol: String,
    emptyText: String,
    onItem: (PerformanceItem) -> Unit,
) {
    SurfaceCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(title, subtitle = subtitle)
            if (items.isEmpty()) {
                Text(emptyText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider()
                PerformanceRow(index + 1, item, rankBy, symbol, onClick = { onItem(item) })
            }
        }
    }
}

@Composable
private fun PerformanceRow(rank: Int, item: PerformanceItem, rankBy: RankBy, symbol: String, onClick: () -> Unit) {
    val main = when (rankBy) {
        RankBy.REVENUE -> formatMoney(symbol, item.revenue)
        RankBy.PROFIT -> formatMoney(symbol, item.grossProfit)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$rank", modifier = Modifier.width(26.dp), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(item.name, fontWeight = FontWeight.SemiBold)
            Text(
                formatMoney(symbol, item.revenue) + " revenue · " + formatMoney(symbol, item.grossProfit) + " profit" +
                    (item.marginPercent?.let { " · " + formatPercent(it) + " margin" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                formatPercent(item.revenueSharePercent) + " of revenue · " + formatPercent(item.profitSharePercent) + " of profit",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(main, fontWeight = FontWeight.Bold)
            GrowthText(item.revenueGrowthPercent)
        }
    }
}

@Composable
private fun PerformanceDetailDialog(
    item: PerformanceItem,
    symbol: String,
    productId: Long?,
    onOpenProduct: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.name) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (item.categoryName != null) DetailLine("Category", item.categoryName)
                DetailLine("Revenue", formatMoney(symbol, item.revenue))
                if (item.quantity != null) DetailLine("Quantity sold", formatQuantity(item.quantity) + (item.unit?.let { " $it" } ?: ""))
                DetailLine("Gross profit", formatMoney(symbol, item.grossProfit))
                DetailLine("Profit margin", item.marginPercent?.let { formatPercent(it) } ?: "Not available")
                DetailLine("Share of revenue", formatPercent(item.revenueSharePercent))
                DetailLine("Share of profit", formatPercent(item.profitSharePercent))
                DetailLine("Days with a sale", item.salesDays.toString())
                DetailLine("Sales frequency", formatFraction(item.salesFrequency) + " of recent days")
                if (item.quantity != null) {
                    DetailLine("Recent units", formatQuantity(item.recentQuantity ?: 0.0))
                    DetailLine("Previous units", formatQuantity(item.previousQuantity ?: 0.0))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Quantity trend", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        GrowthText(item.quantityGrowthPercent)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Revenue trend", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    GrowthText(item.revenueGrowthPercent)
                }
                DetailLine("Movement", movementLabel(item.movement))
                DetailLine("ABC class", item.abc.name)
                DetailLine("XYZ class", item.xyz?.name ?: "Not enough history")
                if (item.currentStock != null) DetailLine("Stock now", formatQuantity(item.currentStock) + (item.unit?.let { " $it" } ?: ""))
            }
        },
        confirmButton = {
            if (productId != null) {
                TextButton(onClick = { onOpenProduct(productId) }) { Text("Open product") }
            } else {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            if (productId != null) TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

// ------------------------------------------------------------------------------------ ABC-XYZ

private fun abcMeaning(abc: AbcClass, config: AnalyticsConfig): String = when (abc) {
    AbcClass.A -> "A: top sellers that bring in the first ${(config.abcAThreshold * 100).toInt()}% of revenue"
    AbcClass.B -> "B: the next ${((config.abcBThreshold - config.abcAThreshold) * 100).toInt()}% of revenue"
    AbcClass.C -> "C: the rest, ${((1.0 - config.abcBThreshold) * 100).toInt()}% of revenue"
}

private fun xyzMeaning(xyz: XyzClass): String = when (xyz) {
    XyzClass.X -> "X: steady demand, easy to plan"
    XyzClass.Y -> "Y: demand goes up and down"
    XyzClass.Z -> "Z: very irregular demand"
}

@Composable
private fun cellColor(abc: AbcClass, xyz: XyzClass?): Color {
    val extra = MaterialTheme.extra
    val scheme = MaterialTheme.colorScheme
    val score = abc.ordinal + (xyz?.ordinal ?: 1)
    return when {
        xyz == null -> scheme.surfaceVariant
        score <= 1 -> extra.successContainer
        score <= 2 -> extra.infoContainer
        score <= 3 -> extra.warningContainer
        else -> scheme.errorContainer
    }
}

//@Composable
//private fun AbcXyzCard(cells: List<AbcXyzCell>, isCategory: Boolean, onCell: (AbcXyzCell) -> Unit) {
//    val config = AnalyticsConfig()
//    val hasUnknown = cells.any { it.xyz == null && it.count > 0 }
//    val columns: List<XyzClass?> = if (hasUnknown) XyzClass.entries + listOf<XyzClass?>(null) else XyzClass.entries
//    SurfaceCard(Modifier.fillMaxWidth()) {
//        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
//            SectionHeader(
//                "ABC-XYZ matrix",
//                subtitle = "How your " + (if (isCategory) "categories" else "products") + " split by sales size (A-C) and how steady they are (X-Z). Tap a box to see what is in it.",
//            )
//            if (cells.isEmpty() || cells.all { it.count == 0 }) {
//                EmptyState("Nothing to classify yet", "There are no sales in the period to build the matrix.")
//            } else {
//                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
//                    Spacer(Modifier.width(28.dp))
//                    columns.forEach { xyz ->
//                        Text(
//                            xyz?.name ?: "n/a",
//                            modifier = Modifier.weight(1f),
//                            textAlign = TextAlign.Center,
//                            fontWeight = FontWeight.Bold,
//                            color = MaterialTheme.colorScheme.onSurfaceVariant,
//                        )
//                    }
//                }
//                AbcClass.entries.forEach { abc ->
//                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
//                        Text(abc.name, modifier = Modifier.width(28.dp), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
//                        columns.forEach { xyz ->
//                            val found = cells.firstOrNull { it.abc == abc && it.xyz == xyz }
//                            MatrixCell(abc, xyz, found, Modifier.weight(1f), onCell)
//                        }
//                    }
//                }
//                Spacer(Modifier.height(4.dp))
//                AbcClass.entries.forEach { Text(abcMeaning(it, config), style = MaterialTheme.typography.bodySmall) }
//                XyzClass.entries.forEach { Text(xyzMeaning(it), style = MaterialTheme.typography.bodySmall) }
//                if (hasUnknown) {
//                    Text(
//                        "n/a: fewer than 4 full weeks of sales, so steadiness cannot be judged yet.",
//                        style = MaterialTheme.typography.bodySmall,
//                    )
//                }
//            }
//        }
//    }
//}

@Composable
private fun MatrixCell(abc: AbcClass, xyz: XyzClass?, cell: AbcXyzCell?, modifier: Modifier, onCell: (AbcXyzCell) -> Unit) {
    val count = cell?.count ?: 0
    val color = cellColor(abc, xyz)
    Box(
        modifier = modifier
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (count > 0) color else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .let { if (cell != null && count > 0) it.clickable { onCell(cell) } else it },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(count.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(abc.name + (xyz?.name ?: ""), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun CellMembersDialog(
    cell: AbcXyzCell,
    members: List<PerformanceItem>,
    isCategory: Boolean,
    symbol: String,
    onOpen: (PerformanceItem) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Class " + cell.abc.name + (cell.xyz?.name ?: " (steadiness unknown)")) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "${cell.count} " + (if (isCategory) "categor" + (if (cell.count == 1) "y" else "ies") else "product" + (if (cell.count == 1) "" else "s")),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (members.isEmpty()) {
                    Text("These items are no longer in the performance list.", style = MaterialTheme.typography.bodyMedium)
                }
                members.forEachIndexed { index, item ->
                    if (index > 0) HorizontalDivider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onOpen(item) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                formatPercent(item.revenueSharePercent) + " of revenue",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(formatMoney(symbol, item.revenue), fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

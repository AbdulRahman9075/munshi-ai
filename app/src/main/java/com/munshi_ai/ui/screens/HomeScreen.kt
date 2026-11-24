package com.munshi_ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.CustomerInfo
import com.munshi_ai.data.repository.DailySales
import com.munshi_ai.data.repository.DashboardSummary
import com.munshi_ai.data.repository.InventoryValuation
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.db.userFacingError
import com.munshi_ai.data.repository.ProductInfo
import com.munshi_ai.data.repository.ProductSalesRow
import com.munshi_ai.data.repository.PurchaseSummary
import com.munshi_ai.data.repository.SalesSummary
import com.munshi_ai.data.repository.StockInfo
import com.munshi_ai.data.repository.TransactionFilter
import com.munshi_ai.ui.common.DateRanges
import com.munshi_ai.ui.common.LocalAppConfig
import com.munshi_ai.ui.common.NearEndEffect
import com.munshi_ai.ui.common.PagedList
import com.munshi_ai.ui.common.dayOfMonthLabel
import com.munshi_ai.ui.common.formatCompact
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.common.weekdayLabel
import com.munshi_ai.ui.components.AppHeader
import com.munshi_ai.ui.components.ChipKind
import com.munshi_ai.ui.components.DonutChart
import com.munshi_ai.ui.components.DonutPart
import com.munshi_ai.ui.components.EmptyState
import com.munshi_ai.ui.components.ErrorState
import com.munshi_ai.ui.components.LegendDot
import com.munshi_ai.ui.components.LoadingBox
import com.munshi_ai.ui.components.RankedBars
import com.munshi_ai.ui.components.RankedItem
import com.munshi_ai.ui.components.ReceiptDialog
import com.munshi_ai.ui.components.SearchField
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.StatCard
import com.munshi_ai.ui.components.StatusChip
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.components.TransactionRow
import com.munshi_ai.ui.components.TrendChart
import com.munshi_ai.ui.components.CustomerRow
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.navigation.Route
import com.munshi_ai.ui.navigation.Routes
import com.munshi_ai.ui.theme.extra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class HomePeriod(val label: String, val days: Int) {
    TODAY("Today", 1),
    WEEK("7 days", 7),
    MONTH("30 days", 30),
}

private data class HomeData(
    val summary: SalesSummary,
    val purchases: PurchaseSummary,
    val valuation: InventoryValuation,
    val dashboard: DashboardSummary,
    val trend: List<DailySales>,
    val topProducts: List<ProductSalesRow>,
    val lowStock: List<StockInfo>,
)

private data class SearchResults(val products: List<ProductInfo>, val customers: List<CustomerInfo>)

/** Blocking: run on Dispatchers.IO. Everything comes from the repositories. */
private fun loadHome(repo: MunshiRepository, period: HomePeriod): HomeData {
    val to = DateRanges.today()
    val from = DateRanges.daysAgo(period.days - 1)
    val chartDays = if (period == HomePeriod.TODAY) 7 else period.days
    val chartFrom = DateRanges.daysAgo(chartDays - 1)
    val byDay = repo.reports.dailySales(chartFrom, to).associateBy { it.day }
    val trend = DateRanges.between(chartFrom, to).map { day -> byDay[day] ?: DailySales(day, 0L, 0.0, 0.0, 0.0) }
    return HomeData(
        summary = repo.reports.salesSummary(from, to),
        purchases = repo.summaries.purchaseSummary(from, to),
        valuation = repo.summaries.inventoryValuation(),
        dashboard = repo.reports.dashboard(),
        trend = trend,
        topProducts = repo.reports.topProducts(from, to, 5),
        lowStock = repo.inventory.listLowStock(),
    )
}

@Composable
fun HomeScreen(repo: MunshiRepository, nav: AppNavigator) {
    val config = LocalAppConfig.current
    val symbol = config.symbol
    var period by rememberSaveable { mutableStateOf(HomePeriod.TODAY.name) }
    val selectedPeriod = HomePeriod.valueOf(period)
    var search by rememberSaveable { mutableStateOf("") }
    var refreshKey by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<HomeData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    var receiptId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(selectedPeriod, refreshKey) {
        error = null
        try {
            data = withContext(Dispatchers.IO) { loadHome(repo, selectedPeriod) }
        } catch (e: Exception) {
            error = userFacingError(e, "Could not load the dashboard.")
        }
    }

    LaunchedEffect(search) {
        if (search.isBlank()) {
            results = null
        } else {
            results = withContext(Dispatchers.IO) {
                SearchResults(
                    products = repo.products.searchProducts(search, 8),
                    customers = repo.customers.searchCustomers(search, 8),
                )
            }
        }
    }

    val recent = remember(refreshKey) {
        PagedList<com.munshi_ai.data.repository.TransactionHeader>(pageSize = 10) { offset, limit ->
            repo.sales.listTransactions(TransactionFilter(limit = limit, offset = offset))
        }
    }
    LaunchedEffect(recent) { recent.reload() }
    val listState = rememberLazyListState()
    NearEndEffect(listState, recent)

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            AppHeader(
                title = config.shopName,
                subtitle = "Your shop at a glance",
                onAvatarClick = { nav.push(Route(Routes.SETTINGS)) },
                actions = {
                    IconButton(onClick = { nav.push(Route(Routes.REPORTS)) }) {
                        Icon(Icons.Filled.DateRange, contentDescription = "Open reports")
                    }
                },
            )
        }
        item {
            SearchField(
                value = search,
                onValueChange = { search = it },
                placeholder = "Search products or customers",
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        if (search.isNotBlank()) {
            val found = results
            if (found == null) {
                item { LoadingBox() }
            } else if (found.products.isEmpty() && found.customers.isEmpty()) {
                item { EmptyState("No matches", "Nothing in your products or customers matches \"$search\".") }
            } else {
                if (found.products.isNotEmpty()) {
                    item { SectionHeader("Products", Modifier.padding(horizontal = 16.dp)) }
                    items(found.products, key = { "p" + it.id }) { product ->
                        SurfaceCard(Modifier.padding(horizontal = 16.dp), onClick = { nav.push(Route(Routes.PRODUCT, product.id)) }) {
                            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(product.name, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${formatQuantity(product.stockQuantity)} ${product.unit} in stock · ${formatMoney(symbol, product.sellingPrice)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (product.isLowStock) StatusChip("Low stock", ChipKind.WARNING)
                            }
                        }
                    }
                }
                if (found.customers.isNotEmpty()) {
                    item { SectionHeader("Customers", Modifier.padding(horizontal = 16.dp)) }
                    items(found.customers, key = { "c" + it.id }) { customer ->
                        CustomerRow(
                            customer = customer,
                            symbol = symbol,
                            onClick = { nav.push(Route(Routes.LEDGER, customer.id)) },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        } else {
            val current = data
            if (current == null && error == null) item { LoadingBox(message = "Loading your dashboard") }
            if (error != null) {
                item { ErrorState(error ?: "", onRetry = { refreshKey++ }) }
            }
            if (current != null) {
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(HomePeriod.entries.toList()) { option ->
                            FilterChip(
                                selected = option == selectedPeriod,
                                onClick = { period = option.name },
                                label = { Text(option.label) },
                            )
                        }
                    }
                }
                item {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatCard(
                                title = "Sales",
                                value = formatMoney(symbol, current.summary.totalSales),
                                caption = "${current.summary.transactionCount} sale(s)",
                                icon = Icons.Filled.ShoppingCart,
                                modifier = Modifier.weight(1f),
                            )
                            StatCard(
                                title = "Purchases",
                                value = formatMoney(symbol, current.purchases.value),
                                caption = "Stock received, at current cost",
                                icon = Icons.Filled.Add,
                                tint = MaterialTheme.colorScheme.secondary,
                                tintContainer = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatCard(
                                title = "Gross profit",
                                value = formatMoney(symbol, current.summary.profit),
                                caption = "After discounts",
                                icon = Icons.Filled.Info,
                                tint = MaterialTheme.extra.success,
                                tintContainer = MaterialTheme.extra.successContainer,
                                modifier = Modifier.weight(1f),
                            )
                            StatCard(
                                title = "Outstanding credit",
                                value = formatMoney(symbol, current.dashboard.totalOutstanding),
                                caption = "${current.dashboard.customersOwing} customer(s) owe",
                                icon = Icons.Filled.Person,
                                tint = MaterialTheme.extra.warning,
                                tintContainer = MaterialTheme.extra.warningContainer,
                                onClick = { nav.openTab(Routes.CUSTOMERS) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        StatCard(
                            title = "Inventory",
                            value = formatMoney(symbol, current.valuation.costValue),
                            caption = "Stock value at cost · ${current.valuation.activeProducts} products · " +
                                "${current.dashboard.lowStockCount} low on stock",
                            icon = Icons.AutoMirrored.Filled.List,
                            onClick = { nav.openTab(Routes.INVENTORY) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                item {
                    SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            SectionHeader(
                                title = "Sales trend",
                                subtitle = "Last ${current.trend.size} days",
                            )
                            Spacer(Modifier.height(12.dp))
                            if (current.trend.all { it.totalSales <= 0.0 }) {
                                Text(
                                    "No sales in this period yet.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                TrendChart(
                                    values = current.trend.map { it.totalSales },
                                    labels = current.trend.map { if (current.trend.size <= 7) weekdayLabel(it.day) else dayOfMonthLabel(it.day) },
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "Highest day: " + formatMoney(symbol, current.trend.maxOf { it.totalSales }),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                item {
                    SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            SectionHeader(title = "Cash and credit", subtitle = selectedPeriod.label)
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                DonutChart(
                                    parts = listOf(
                                        DonutPart(current.summary.cashCollected, MaterialTheme.colorScheme.primary),
                                        DonutPart(current.summary.creditGiven, MaterialTheme.extra.warning),
                                    ),
                                    centerText = if (current.summary.totalSales > 0.0) {
                                        "${Math.round(current.summary.cashCollected / current.summary.totalSales * 100)}% paid"
                                    } else {
                                        "No sales"
                                    },
                                )
                                Spacer(Modifier.width(20.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    LegendDot(MaterialTheme.colorScheme.primary, "Collected " + formatMoney(symbol, current.summary.cashCollected))
                                    LegendDot(MaterialTheme.extra.warning, "On khata " + formatMoney(symbol, current.summary.creditGiven))
                                }
                            }
                        }
                    }
                }
                item {
                    SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            SectionHeader(title = "Top products", subtitle = "By sales, ${selectedPeriod.label.lowercase()}")
                            Spacer(Modifier.height(12.dp))
                            if (current.topProducts.isEmpty()) {
                                Text(
                                    "No products sold in this period yet.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                val biggest = current.topProducts.maxOf { it.revenue }.coerceAtLeast(1.0)
                                RankedBars(
                                    current.topProducts.map {
                                        RankedItem(
                                            label = it.name,
                                            valueText = formatMoney(symbol, it.revenue),
                                            fraction = (it.revenue / biggest).toFloat(),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
                item {
                    SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            SectionHeader(
                                title = "Low-stock alerts",
                                subtitle = if (current.lowStock.isEmpty()) "Everything is above its alert level" else "${current.lowStock.size} product(s) need restocking",
                                actionLabel = if (current.lowStock.isEmpty()) null else "Inventory",
                                onAction = { nav.openTab(Routes.INVENTORY) },
                            )
                            if (current.lowStock.isNotEmpty()) Spacer(Modifier.height(8.dp))
                            current.lowStock.take(5).forEach { stock ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.extra.warning)
                                    Spacer(Modifier.width(10.dp))
                                    Text(stock.name, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                                    Text(
                                        "${formatQuantity(stock.stockQuantity)} ${stock.unit} left",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (current.lowStock.size > 5) {
                                Text(
                                    "and ${current.lowStock.size - 5} more",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item { QuickAction("New sale") { nav.openTab(Routes.POS) } }
                        item { QuickAction("Add product") { nav.openTab(Routes.INVENTORY) } }
                        item { QuickAction("Receive payment") { nav.openTab(Routes.CUSTOMERS) } }
                        item { QuickAction("Reports") { nav.push(Route(Routes.REPORTS)) } }
                        item { QuickAction("Analytics") { nav.push(Route(Routes.ANALYTICS)) } }
                        item { QuickAction("AI command") { nav.openTab(Routes.ASSISTANT) } }
                    }
                }
            }

            item {
                SectionHeader(
                    title = "Recent transactions",
                    subtitle = "Tap one to see its receipt",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    actionLabel = "Refresh",
                    onAction = { refreshKey++ },
                )
            }
            items(recent.items, key = { it.id }) { transaction ->
                TransactionRow(
                    transaction = transaction,
                    symbol = symbol,
                    onClick = { receiptId = transaction.id },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            if (recent.isLoading) item { LoadingBox() }
            if (recent.error != null && !recent.isLoading) {
                item { ErrorState(recent.error ?: "", onRetry = { refreshKey++ }) }
            }
            if (recent.hasLoaded && recent.items.isEmpty() && !recent.isLoading && recent.error == null) {
                item {
                    EmptyState(
                        title = "No transactions yet",
                        message = "Completed sales will appear here.",
                        actionLabel = "Make a sale",
                        onAction = { nav.openTab(Routes.POS) },
                    )
                }
            }
        }
    }

    receiptId?.let { id -> ReceiptDialog(repo, id, onDismiss = { receiptId = null }) }
}

@Composable
private fun QuickAction(label: String, onClick: () -> Unit) {
    androidx.compose.material3.AssistChip(onClick = onClick, label = { Text(label) })
}

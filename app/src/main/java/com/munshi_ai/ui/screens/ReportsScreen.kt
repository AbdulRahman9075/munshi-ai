package com.munshi_ai.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import com.munshi_ai.data.db.userFacingError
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.CustomerInfo
import com.munshi_ai.data.repository.DailySales
import com.munshi_ai.data.repository.InventoryValuation
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.ProductSalesRow
import com.munshi_ai.data.repository.PurchaseSummary
import com.munshi_ai.data.repository.SalesSummary
import com.munshi_ai.financial.FinancialStatementBundle
import com.munshi_ai.financial.FinancialStatementExporter
import com.munshi_ai.ui.common.DateRanges
import com.munshi_ai.ui.common.LocalAppConfig
import com.munshi_ai.ui.common.NearEndEffect
import com.munshi_ai.ui.common.PagedList
import com.munshi_ai.ui.common.dayOfMonthLabel
import com.munshi_ai.ui.common.formatDay
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.common.weekdayLabel
import com.munshi_ai.ui.components.AppHeader
import com.munshi_ai.ui.components.BarChart
import com.munshi_ai.ui.components.CustomerRow
import com.munshi_ai.ui.components.DonutChart
import com.munshi_ai.ui.components.DonutPart
import com.munshi_ai.ui.components.EmptyState
import com.munshi_ai.ui.components.ErrorState
import com.munshi_ai.ui.components.ExportFormat
import com.munshi_ai.ui.components.InfoDialog
import com.munshi_ai.ui.components.LegendDot
import com.munshi_ai.ui.components.LoadingBox
import com.munshi_ai.ui.components.RankedBars
import com.munshi_ai.ui.components.RankedItem
import com.munshi_ai.ui.components.ReportExportRequest
import com.munshi_ai.ui.components.ReportExporter
import com.munshi_ai.ui.components.SearchField
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.StatCard
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.components.TextInput
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.navigation.Route
import com.munshi_ai.ui.navigation.Routes
import com.munshi_ai.ui.theme.extra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ReportRange(val label: String) {
    TODAY("Today"),
    WEEK("7 days"),
    MONTH("This month"),
    DAYS30("30 days"),
    CUSTOM("Custom"),
}

private data class ReportData(
    val from: String,
    val to: String,
    val summary: SalesSummary,
    val purchases: PurchaseSummary,
    val daily: List<DailySales>,
    val chartDays: List<DailySales>,
    val topProducts: List<ProductSalesRow>,
    val valuation: InventoryValuation,
    val financial: FinancialStatementBundle,
    val totalOutstanding: Double,
    val customersOwing: Long,
    val lowStockCount: Long,
)

/** Blocking: run on Dispatchers.IO. */
private fun loadReport(repo: MunshiRepository, from: String, to: String): ReportData {
    val daily = repo.reports.dailySales(from, to)
    val byDay = daily.associateBy { it.day }
    val allDays = DateRanges.between(from, to, maxDays = 93)
    val chartDays = if (allDays.size in 1..92) {
        allDays.map { day -> byDay[day] ?: DailySales(day, 0L, 0.0, 0.0, 0.0) }
    } else {
        daily
    }
    val dashboard = repo.reports.dashboard()
    return ReportData(
        from = from,
        to = to,
        summary = repo.reports.salesSummary(from, to),
        purchases = repo.summaries.purchaseSummary(from, to),
        daily = daily,
        chartDays = chartDays,
        topProducts = repo.reports.topProducts(from, to, 20),
        valuation = repo.summaries.inventoryValuation(),
        financial = repo.financialStatements.statements(from, to),
        totalOutstanding = dashboard.totalOutstanding,
        customersOwing = dashboard.customersOwing,
        lowStockCount = dashboard.lowStockCount,
    )
}

/**
 * Reports for a date range, read from the database. A combined file is created through Android's document picker.
 */
@Composable
fun ReportsScreen(repo: MunshiRepository, nav: AppNavigator, exporter: ReportExporter? = null) {
    val symbol = LocalAppConfig.current.symbol
    var range by rememberSaveable { mutableStateOf(ReportRange.WEEK.name) }
    val selectedRange = ReportRange.valueOf(range)
    var customFrom by rememberSaveable { mutableStateOf(DateRanges.daysAgo(29)) }
    var customTo by rememberSaveable { mutableStateOf(DateRanges.today()) }
    var appliedFrom by rememberSaveable { mutableStateOf(DateRanges.daysAgo(29)) }
    var appliedTo by rememberSaveable { mutableStateOf(DateRanges.today()) }
    var customError by remember { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var refreshKey by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<ReportData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var exportNotice by remember { mutableStateOf<String?>(null) }
    var exportRequest by remember { mutableStateOf<ReportExportRequest?>(null) }
    val context = LocalContext.current
    val exportScope = rememberCoroutineScope()

    fun finishExport(uri: Uri?, format: ExportFormat) {
        val request = exportRequest
        exportRequest = null
        if (uri == null || request == null) return
        exportScope.launch {
            try {
                val statements = withContext(Dispatchers.IO) {
                    repo.financialStatements.statements(request.fromDate, request.toDate)
                }
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open the selected file")
                    output.use {
                        if (format == ExportFormat.PDF) FinancialStatementExporter.writePdf(it, statements, symbol)
                        else FinancialStatementExporter.writeExcel(it, statements, symbol)
                    }
                }
                exportNotice = "${format.label} financial reports saved."
            } catch (e: Exception) {
                exportNotice = userFacingError(e, "Could not create the ${format.label} report.")
            }
        }
    }

    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        finishExport(uri, ExportFormat.PDF)
    }
    val excelLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    ) { uri -> finishExport(uri, ExportFormat.EXCEL) }

    fun launchExport(format: ExportFormat, fromDate: String, toDate: String) {
        val request = ReportExportRequest(format, fromDate, toDate)
        if (exporter != null) {
            exporter.export(request)
        } else {
            exportRequest = request
            val fileName = "MunshiAI_Financial_Reports_${fromDate}_$toDate" +
                if (format == ExportFormat.PDF) ".pdf" else ".xlsx"
            if (format == ExportFormat.PDF) pdfLauncher.launch(fileName) else excelLauncher.launch(fileName)
        }
    }

    val from: String
    val to: String
    when (selectedRange) {
        ReportRange.TODAY -> { from = DateRanges.today(); to = DateRanges.today() }
        ReportRange.WEEK -> { from = DateRanges.daysAgo(6); to = DateRanges.today() }
        ReportRange.MONTH -> { from = DateRanges.monthStart(); to = DateRanges.today() }
        ReportRange.DAYS30 -> { from = DateRanges.daysAgo(29); to = DateRanges.today() }
        ReportRange.CUSTOM -> { from = appliedFrom; to = appliedTo }
    }

    LaunchedEffect(from, to, refreshKey) {
        error = null
        try {
            data = withContext(Dispatchers.IO) { loadReport(repo, from, to) }
        } catch (e: Exception) {
            error = userFacingError(e, "Could not load the report.")
        }
    }

    val balances = remember(search, refreshKey) {
        PagedList<CustomerInfo>(pageSize = 20) { offset, limit ->
            repo.customers.listCustomers(search = search, onlyOwing = true, limit = limit, offset = offset)
        }
    }
    LaunchedEffect(balances) { balances.reload() }
    val listState = rememberLazyListState()
    NearEndEffect(listState, balances)

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            AppHeader(
                title = "Reports",
                subtitle = formatDay(from) + " to " + formatDay(to),
                onBack = { nav.pop() },
                onAvatarClick = { nav.push(Route(Routes.SETTINGS)) },
            )
        }
        item {
            SurfaceCard(
                Modifier.padding(horizontal = 16.dp),
                onClick = { nav.push(Route(Routes.ANALYTICS)) },
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Business analytics", fontWeight = FontWeight.Bold)
                        Text(
                            "Sales forecast, best and worst sellers, stock advice",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("Open", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        item {
            SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("Date range", subtitle = "All figures below follow this range")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ReportRange.entries.toList()) { option ->
                            FilterChip(
                                selected = option == selectedRange,
                                onClick = { range = option.name },
                                label = { Text(option.label) },
                            )
                        }
                    }
                    if (selectedRange == ReportRange.CUSTOM) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextInput(customFrom, { customFrom = it; customError = null }, "From (yyyy-mm-dd)", modifier = Modifier.weight(1f))
                            TextInput(customTo, { customTo = it; customError = null }, "To (yyyy-mm-dd)", modifier = Modifier.weight(1f))
                        }
                        if (customError != null) {
                            Text(customError ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(
                            onClick = {
                                val start = customFrom.trim()
                                val end = customTo.trim()
                                if (!DateRanges.isValid(start) || !DateRanges.isValid(end)) {
                                    customError = "Use the format yyyy-mm-dd, for example 2026-10-31"
                                } else if (start > end) {
                                    customError = "The start date must not be after the end date"
                                } else {
                                    appliedFrom = start
                                    appliedTo = end
                                    customError = null
                                }
                            },
                        ) { Text("Apply range") }
                    }
                }
            }
        }

        val current = data
        if (current == null) {
            item {
                if (error != null) ErrorState(error ?: "", title = "Report could not load", onRetry = { refreshKey++ }) else LoadingBox()
            }
        } else {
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
                            caption = "${formatQuantity(current.purchases.unitsReceived)} units received, at current cost",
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
                            caption = "Sales minus cost, after discounts",
                            icon = Icons.Filled.Info,
                            tint = MaterialTheme.extra.success,
                            tintContainer = MaterialTheme.extra.successContainer,
                            modifier = Modifier.weight(1f),
                        )
                        StatCard(
                            title = "Discounts given",
                            value = formatMoney(symbol, current.summary.totalDiscount),
                            caption = "Included in the figures",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCard(
                            title = "Cash collected",
                            value = formatMoney(symbol, current.summary.cashCollected),
                            caption = "Paid at the time of sale",
                            modifier = Modifier.weight(1f),
                        )
                        StatCard(
                            title = "Credit given",
                            value = formatMoney(symbol, current.summary.creditGiven),
                            caption = "Put on khata",
                            icon = Icons.Filled.Person,
                            tint = MaterialTheme.extra.warning,
                            tintContainer = MaterialTheme.extra.warningContainer,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            item {
                FinancialRecordsSection(
                    repo = repo,
                    bundle = current.financial,
                    toDate = current.to,
                    symbol = symbol,
                    onSaved = { refreshKey++ },
                )
            }
            item {
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        SectionHeader("Sales by day", subtitle = "${current.daily.size} day(s) with sales")
                        Spacer(Modifier.height(12.dp))
                        if (current.chartDays.none { it.totalSales > 0.0 }) {
                            Text(
                                "No sales in this date range.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            BarChart(
                                values = current.chartDays.map { it.totalSales },
                                labels = current.chartDays.map { if (current.chartDays.size <= 7) weekdayLabel(it.day) else dayOfMonthLabel(it.day) },
                            )
                        }
                    }
                }
            }
            item {
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        SectionHeader("Cash and credit")
                        Spacer(Modifier.height(10.dp))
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
                            Spacer(Modifier.padding(horizontal = 10.dp))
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
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionHeader("Inventory valuation", subtitle = "Stock on the shelves right now")
                        ValuationLine("Products", current.valuation.activeProducts.toString())
                        ValuationLine("Units in stock", formatQuantity(current.valuation.unitsInStock))
                        ValuationLine("Value at cost", formatMoney(symbol, current.valuation.costValue))
                        ValuationLine("Value at selling price", formatMoney(symbol, current.valuation.retailValue))
                        ValuationLine("Potential margin", formatMoney(symbol, current.valuation.potentialMargin), bold = true)
                        ValuationLine("Products low on stock", current.lowStockCount.toString())
                    }
                }
            }
            item {
                SectionHeader(
                    title = "Products and customers",
                    subtitle = "Search the lists below",
                    modifier = Modifier.padding(horizontal = 16.dp),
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
            val shownProducts = current.topProducts.filter { search.isBlank() || it.name.contains(search.trim(), ignoreCase = true) }
            item {
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        SectionHeader("Top products", subtitle = "By sales in this range")
                        Spacer(Modifier.height(10.dp))
                        if (shownProducts.isEmpty()) {
                            Text(
                                if (search.isBlank()) "No products sold in this range." else "No sold product matches \"$search\".",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val biggest = shownProducts.maxOf { it.revenue }.coerceAtLeast(1.0)
                            RankedBars(
                                shownProducts.map {
                                    RankedItem(
                                        label = "${it.name} · ${formatQuantity(it.unitsSold)} ${it.unit}",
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
                SectionHeader(
                    title = "Customer outstanding balances",
                    subtitle = "Total owed: " + formatMoney(symbol, current.totalOutstanding) + " by ${current.customersOwing} customer(s)",
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            items(balances.items, key = { it.id }) { customer ->
                CustomerRow(
                    customer = customer,
                    symbol = symbol,
                    onClick = { nav.push(Route(Routes.LEDGER, customer.id)) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            if (balances.isLoading) item { LoadingBox() }
            if (balances.hasLoaded && balances.items.isEmpty() && !balances.isLoading) {
                item {
                    EmptyState(
                        title = if (search.isBlank()) "Nobody owes you money" else "No customer found",
                        message = if (search.isBlank()) "Customers with a khata balance will be listed here." else "No customer with a balance matches \"$search\".",
                        icon = Icons.Filled.Warning,
                    )
                }
            }
            item {
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader("Export financial reports", subtitle = "For the date range above")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ExportFormat.entries.forEach { format ->
                                OutlinedButton(
                                    onClick = {
                                        launchExport(format, current.from, current.to)
                                    },
                                    modifier = Modifier.weight(1f),
                                ) { Text("Export ${format.label}") }
                            }
                        }
                        Text(
                            "One PDF contains all three statements and supporting registers. Excel saves them in one workbook with separate sheets.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    exportNotice?.let { message ->
        InfoDialog(title = "Financial report", message = message, onDismiss = { exportNotice = null })
    }
}

@Composable
private fun ValuationLine(label: String, value: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium)
    }
}

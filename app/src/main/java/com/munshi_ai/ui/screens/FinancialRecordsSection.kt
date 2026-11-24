package com.munshi_ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.db.userFacingError
import com.munshi_ai.financial.FinancialStatementBundle
import com.munshi_ai.ui.common.DateRanges
import com.munshi_ai.ui.common.formatMoney
//import com.munshi_ai.ui.components.DetailLine
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.screens.analytics.DetailLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class FinanceForm { EXPENSE, ASSET }

@Composable
internal fun FinancialRecordsSection(
    repo: MunshiRepository,
    bundle: FinancialStatementBundle,
    toDate: String,
    symbol: String,
    onSaved: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var form by remember { mutableStateOf<FinanceForm?>(null) }
    var date by remember { mutableStateOf(DateRanges.today()) }
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var residual by remember { mutableStateOf("0") }
    var lifeMonths by remember { mutableStateOf("60") }
    var paymentMethod by remember { mutableStateOf("CASH") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun openForm(next: FinanceForm) {
        form = next
        date = DateRanges.today()
        name = ""
        category = ""
        description = ""
        amount = ""
        residual = "0"
        lifeMonths = "60"
        paymentMethod = "CASH"
        error = null
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SurfaceCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                SectionHeader("Profit and loss", subtitle = "${bundle.profitLoss.fromDate} to ${bundle.profitLoss.toDate}")
                DetailLine("Net sales", formatMoney(symbol, bundle.profitLoss.netSales))
                DetailLine("Cost of goods sold", formatMoney(symbol, bundle.profitLoss.costOfGoodsSold))
                DetailLine("Gross profit", formatMoney(symbol, bundle.profitLoss.grossProfit))
                DetailLine("Operating expenses", formatMoney(symbol, bundle.profitLoss.operatingExpenses))
                DetailLine("Depreciation", formatMoney(symbol, bundle.profitLoss.depreciation))
                DetailLine("Net profit", formatMoney(symbol, bundle.profitLoss.netProfit), bold = true)
            }
        }
        SurfaceCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                SectionHeader("Balance sheet", subtitle = "As of ${bundle.balanceSheet.asOfDate}")
                DetailLine("Cash from recorded activity", formatMoney(symbol, bundle.balanceSheet.cash))
                DetailLine("Customer receivables", formatMoney(symbol, bundle.balanceSheet.receivables))
                DetailLine("Inventory at current cost", formatMoney(symbol, bundle.balanceSheet.inventory))
                DetailLine("Fixed assets, net", formatMoney(symbol, bundle.balanceSheet.fixedAssets))
                DetailLine("Total assets", formatMoney(symbol, bundle.balanceSheet.totalAssets), bold = true)
                DetailLine("Accounts payable", formatMoney(symbol, bundle.balanceSheet.accountsPayable))
                DetailLine("Customer advances", formatMoney(symbol, bundle.balanceSheet.customerAdvances))
                DetailLine("Bank overdraft", formatMoney(symbol, bundle.balanceSheet.bankOverdraft))
                DetailLine("Total liabilities", formatMoney(symbol, bundle.balanceSheet.totalLiabilities), bold = true)
                DetailLine("Owner's equity (balancing amount)", formatMoney(symbol, bundle.balanceSheet.ownersEquity), bold = true)
            }
        }
        SurfaceCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                SectionHeader("Cash flow", subtitle = "${bundle.cashFlow.fromDate} to ${bundle.cashFlow.toDate}")
                DetailLine("Beginning cash", formatMoney(symbol, bundle.cashFlow.beginningCash))
                DetailLine("Operating cash flow", formatMoney(symbol, bundle.cashFlow.operatingCashFlow))
                DetailLine("Investing cash flow", formatMoney(symbol, bundle.cashFlow.investingCashFlow))
                DetailLine("Net change", formatMoney(symbol, bundle.cashFlow.netChange), bold = true)
                DetailLine("Ending cash", formatMoney(symbol, bundle.cashFlow.endingCash), bold = true)
            }
        }
        Text(
            "Opening cash is assumed to be zero. Inventory uses current product cost. Owner's equity is a balancing amount because opening capital is not recorded. Supplier payments after purchase and taxes are not tracked by the app.",
            modifier = Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SurfaceCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                SectionHeader("Shop expenses", subtitle = "${bundle.expenses.size} in selected range")
                OutlinedButton(onClick = { openForm(FinanceForm.EXPENSE) }) { Text("Add expense") }
                if (bundle.expenses.isEmpty()) Text("No expenses recorded in this range.", style = MaterialTheme.typography.bodySmall)
                bundle.expenses.forEach { item ->
                    DetailLine("${item.date} · ${item.category}", formatMoney(symbol, item.amount))
                    Text("${item.description} · ${item.paymentMethod}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        SurfaceCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                SectionHeader("Shop assets", subtitle = "${bundle.assets.size} recorded through $toDate")
                OutlinedButton(onClick = { openForm(FinanceForm.ASSET) }) { Text("Add asset") }
                if (bundle.assets.isEmpty()) Text("No assets recorded yet.", style = MaterialTheme.typography.bodySmall)
                bundle.assets.forEach { item ->
                    DetailLine(item.name, formatMoney(symbol, item.cost))
                    Text("Purchased ${item.purchaseDate} · residual ${formatMoney(symbol, item.residualValue)} · ${item.usefulLifeMonths} months · ${item.paymentMethod}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    val currentForm = form ?: return
    AlertDialog(
        onDismissRequest = { if (!saving) form = null },
        title = { Text(when (currentForm) {
            FinanceForm.EXPENSE -> "Add shop expense"
            FinanceForm.ASSET -> "Add shop asset"
        }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FinancialField("Date (yyyy-mm-dd)", date) { date = it }
                when (currentForm) {
                    FinanceForm.EXPENSE -> {
                        FinancialField("Category", category) { category = it }
                        FinancialField("Description", description) { description = it }
                        FinancialField("Amount", amount) { amount = it }
                    }
                    FinanceForm.ASSET -> {
                        FinancialField("Asset name", name) { name = it }
                        FinancialField("Purchase cost", amount) { amount = it }
                        FinancialField("Residual value", residual) { residual = it }
                        FinancialField("Useful life (months)", lifeMonths) { lifeMonths = it }
                    }
                }
                FinancialField("Payment method: CASH, BANK, OTHER", paymentMethod) { paymentMethod = it }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving, onClick = {
                saving = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            when (currentForm) {
                                FinanceForm.EXPENSE -> repo.financialStatements.addExpense(date, category, description, amount.toDouble(), paymentMethod)
                                FinanceForm.ASSET -> repo.financialStatements.addAsset(name, date, amount.toDouble(), residual.toDouble(), lifeMonths.toInt(), paymentMethod)
                            }
                        }
                        form = null
                        onSaved()
                    } catch (e: Exception) {
                        error = userFacingError(e, "Could not save this financial record.")
                    } finally {
                        saving = false
                    }
                }
            }) { Text(if (saving) "Saving…" else "Save") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = { form = null }) { Text("Cancel") } },
    )
}

@Composable
private fun FinancialField(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(value, onValueChange, modifier = Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true)
}

package com.munshi_ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.TransactionFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class HomeData(
    val shopName: String,
    val symbol: String,
    val sales: Double,
    val low: Int,
    val net: Double,
    val recent: List<Pair<String, Double>>,
)

private fun loadHome(repo: MunshiRepository): HomeData {
    val dashboard = repo.reports.dashboard()
    val recentSales = repo.sales.listTransactions(TransactionFilter(type = "SALE", limit = 10))
        .map { (it.receiptNo ?: "Sale #${it.id}") to it.totalAmount }
    return HomeData(
        shopName = repo.settings.getShopName().ifBlank { "MunshiAI" },
        symbol = repo.settings.getCurrency().symbol,
        sales = dashboard.today.totalSales,
        low = dashboard.lowStockCount.toInt(),
        net = dashboard.netBalance,
        recent = recentSales,
    )
}

@Composable
fun HomeScreen(repo: MunshiRepository, onNavigate: (String) -> Unit) {
    var shopName by remember { mutableStateOf("MunshiAI") }
    var symbol by remember { mutableStateOf("Rs") }
    var sales by remember { mutableDoubleStateOf(0.0) }
    var low by remember { mutableIntStateOf(0) }
    var due by remember { mutableDoubleStateOf(0.0) }
    var recent by remember { mutableStateOf(emptyList<Pair<String,Double>>()) }
    // database reads run off the main thread
    suspend fun refresh() {
        val data = withContext(Dispatchers.IO) { loadHome(repo) }
        shopName=data.shopName; symbol=data.symbol; sales=data.sales; low=data.low; due=data.net; recent=data.recent
    }
    LaunchedEffect(Unit) { refresh() }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text(shopName, style=MaterialTheme.typography.headlineMedium)
        Text("Your shop at a glance", style=MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            MetricCard("Today's sales", "$symbol ${"%.2f".format(sales)}", Modifier.weight(1f))
            MetricCard("Low stock", low.toString(), Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        MetricCard("Ledger balance (net)", "$symbol ${"%.2f".format(due)}", Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick={onNavigate("POS")}, modifier=Modifier.fillMaxWidth()) { Text("Open Point of Sale") }
        OutlinedButton(onClick={onNavigate("Inventory")}, modifier=Modifier.fillMaxWidth()) { Text("Manage Inventory") }
        OutlinedButton(onClick={onNavigate("AI Prompt")}, modifier=Modifier.fillMaxWidth()) { Text("AI command prompt") }
        Spacer(Modifier.height(12.dp))
        Text("Recent sales", style=MaterialTheme.typography.titleLarge)
        if(recent.isEmpty()) Text("No sales recorded yet.", Modifier.padding(top=8.dp))
        LazyColumn { items(recent) { item -> ListItem(headlineContent={Text(item.first)}, supportingContent={Text("Sale receipt")}, trailingContent={Text("$symbol ${"%.2f".format(item.second)}")}) } }
    }
}
@Composable private fun MetricCard(title:String, value:String, modifier:Modifier=Modifier) {
    Card(modifier) { Column(Modifier.padding(14.dp)) { Text(title, style=MaterialTheme.typography.labelLarge); Spacer(Modifier.height(4.dp)); Text(value, style=MaterialTheme.typography.titleLarge) } }
}

package com.munshi_ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.ProductInfo
import com.munshi_ai.data.repository.ProductRef
import com.munshi_ai.data.repository.RepoResult
import com.munshi_ai.data.repository.SaleItemInput
import com.munshi_ai.data.repository.SaleRequest
import com.munshi_ai.data.repository.StockWarning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PosScreen(repo: MunshiRepository) {
    var search by remember { mutableStateOf("") }
    var cart by remember { mutableStateOf(mapOf<Long,Int>()) }
    // products added to the cart, kept so they stay in the cart when the search text changes
    var known by remember { mutableStateOf(mapOf<Long,ProductInfo>()) }
    var message by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var products by remember { mutableStateOf(emptyList<ProductInfo>()) }
    var symbol by remember { mutableStateOf("Rs") }
    val scope = rememberCoroutineScope()
    // database reads run off the main thread; reload on search change and after every sale (stock changes)
    LaunchedEffect(search, refresh) {
        val (list, currencySymbol) = withContext(Dispatchers.IO) {
            repo.products.listProducts(search = search, limit = 500) to repo.settings.getCurrency().symbol
        }
        products = list
        symbol = currencySymbol
    }
    val latest = known + products.associateBy { it.id }
    val selected = cart.keys.mapNotNull { latest[it] }
    val total = selected.sumOf { it.sellingPrice*(cart[it.id]?:0) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Point of Sale", style=MaterialTheme.typography.headlineMedium)
        OutlinedTextField(search,{search=it},modifier=Modifier.fillMaxWidth(),label={Text("Find product")},singleLine=true)
        Text("Products", style=MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.weight(1f)) { items(products,key={it.id}) { p -> ProductChoice(p,symbol, onAdd={cart=cart+(p.id to ((cart[p.id]?:0)+1)); known=known+(p.id to p)}) } }
        Divider()
        Text("Cart: ${selected.size} product types", style=MaterialTheme.typography.titleMedium)
        selected.forEach { p ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
                Text("${p.name} × ${cart[p.id]}"); Row {
                    TextButton(onClick={ val n=(cart[p.id]?:1)-1; cart=if(n<=0) cart-p.id else cart+(p.id to n) }) { Text("−") }
                    TextButton(onClick={cart=cart+(p.id to ((cart[p.id]?:0)+1))}) { Text("+") }
                }
            }
        }
        Text("Total: $symbol ${"%.2f".format(total)}", style=MaterialTheme.typography.titleLarge)
        Button(onClick={
            if(selected.isEmpty()) message="Add at least one product."
            else if(selected.any { (cart[it.id]?:0).toDouble()>it.stockQuantity }) message="Stock is insufficient for one or more products."
            else scope.launch {
                val request = SaleRequest(
                    items = selected.map { SaleItemInput(ProductRef(id = it.id), (cart[it.id] ?: 0).toDouble()) },
                    notes = "POS sale",
                )
                when(val result = withContext(Dispatchers.IO) { repo.sales.recordSale(request) }) {
                    is RepoResult.Success -> {
                        val outcome = result.data
                        cart = emptyMap(); known = emptyMap(); refresh++
                        message = "Sale saved: ${outcome.transaction.header.receiptNo}" + lowStockNote(outcome.warnings)
                    }
                    is RepoResult.Failure -> { message = "Sale failed: ${result.message}" }
                }
            }
        },modifier=Modifier.fillMaxWidth()) { Text("Complete cash sale") }
        if(message.isNotBlank()) Text(message, Modifier.padding(top=6.dp))
    }
}
private fun lowStockNote(warnings: List<StockWarning>): String =
    if(warnings.isEmpty()) "" else "  •  Low stock: " + warnings.joinToString { it.productName }
@Composable private fun ProductChoice(p: ProductInfo, symbol:String, onAdd:()->Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical=3.dp)) {
        Row(Modifier.fillMaxWidth().padding(10.dp),horizontalArrangement=Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) { Text(p.name,style=MaterialTheme.typography.titleSmall); Text("Stock ${p.stockQuantity} ${p.unit} • $symbol ${p.sellingPrice}") }
            TextButton(onClick=onAdd,enabled=p.stockQuantity>0) { Text("Add") }
        }
    }
}

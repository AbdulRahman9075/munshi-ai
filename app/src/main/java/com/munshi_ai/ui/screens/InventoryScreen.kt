package com.munshi_ai.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import com.munshi_ai.data.repository.NewProduct
import com.munshi_ai.data.repository.ProductInfo
import com.munshi_ai.data.repository.RepoResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun InventoryScreen(repo: MunshiRepository) {
    var search by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }
    var products by remember { mutableStateOf(emptyList<ProductInfo>()) }
    var symbol by remember { mutableStateOf("Rs") }
    // database reads run off the main thread; reload when the search text changes or a product is added
    LaunchedEffect(search, refresh) {
        val (list, currencySymbol) = withContext(Dispatchers.IO) {
            repo.products.listProducts(search = search, limit = 500) to repo.settings.getCurrency().symbol
        }
        products = list
        symbol = currencySymbol
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Inventory", style=MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(search,{search=it}, modifier=Modifier.fillMaxWidth(), label={Text("Search products or aliases")}, singleLine=true)
        Spacer(Modifier.height(8.dp))
        Button(onClick={showAdd=true}, modifier=Modifier.fillMaxWidth()) { Text("Add product") }
        LazyColumn { items(products, key={it.id}) { ProductItem(it, symbol) } }
    }
    if(showAdd) AddProductDialog(repo, onDismiss={showAdd=false}, onSaved={showAdd=false; refresh++})
}
@Composable private fun ProductItem(p: ProductInfo, symbol: String) {
    Card(Modifier.fillMaxWidth().padding(vertical=4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(p.name, style=MaterialTheme.typography.titleMedium)
            Text("${p.categoryName ?: "Uncategorised"} • ${p.unit}")
            Text("Stock: ${p.stockQuantity}  |  Low-stock threshold: ${p.lowStockThreshold}")
            Text("Selling: $symbol ${p.sellingPrice}  •  Cost: ${p.costPrice}")
            if(p.isLowStock) Text("Low stock", color=MaterialTheme.colorScheme.error)
        }
    }
}
@Composable private fun AddProductDialog(repo: MunshiRepository, onDismiss:()->Unit, onSaved:()->Unit) {
    var name by remember { mutableStateOf("") }; var urdu by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }; var unit by remember { mutableStateOf("pcs") }
    var price by remember { mutableStateOf("") }; var cost by remember { mutableStateOf("") }
    var stock by remember { mutableStateOf("0") }; var low by remember { mutableStateOf("5") }
    var error by remember { mutableStateOf("") }
    var categories by remember { mutableStateOf(emptyList<String>()) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { categories = withContext(Dispatchers.IO) { repo.products.listCategories().map { it.name } } }
    AlertDialog(onDismissRequest=onDismiss, title={Text("Add product")},
        text={ Column(Modifier.heightIn(max=520.dp)) {
            OutlinedTextField(name,{name=it},label={Text("Product name *")},singleLine=true)
            OutlinedTextField(urdu,{urdu=it},label={Text("Name in Urdu (optional)")},singleLine=true)
            OutlinedTextField(category,{category=it},label={Text("Category (existing or new)")},singleLine=true)
            if(categories.isNotEmpty()) Text("Existing categories: ${categories.joinToString()}", style=MaterialTheme.typography.bodySmall)
            OutlinedTextField(unit,{unit=it},label={Text("Unit *")},singleLine=true)
            OutlinedTextField(price,{price=it},label={Text("Selling price")},singleLine=true)
            OutlinedTextField(cost,{cost=it},label={Text("Cost price")},singleLine=true)
            OutlinedTextField(stock,{stock=it},label={Text("Opening stock")},singleLine=true)
            OutlinedTextField(low,{low=it},label={Text("Low-stock threshold")},singleLine=true)
            if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
        }}, confirmButton={TextButton(onClick={
            if(name.isBlank() || unit.isBlank()) { error="Product name and unit are required."; return@TextButton }
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    repo.products.createProduct(
                        NewProduct(
                            name = name,
                            sellingPrice = price.toDoubleOrNull() ?: 0.0,
                            nameUrdu = urdu,
                            categoryName = category,
                            unit = unit,
                            costPrice = cost.toDoubleOrNull() ?: 0.0,
                            lowStockThreshold = low.toDoubleOrNull() ?: 5.0,
                            openingStock = stock.toDoubleOrNull() ?: 0.0,
                        )
                    )
                }
                when(result) {
                    is RepoResult.Success -> onSaved()
                    is RepoResult.Failure -> { error = result.message }
                }
            }
        }) { Text("Save") }}, dismissButton={TextButton(onClick=onDismiss){Text("Cancel")}})
}

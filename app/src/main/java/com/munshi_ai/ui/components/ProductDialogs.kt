package com.munshi_ai.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.CategoryInfo
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.NewProduct
import com.munshi_ai.data.repository.ProductInfo
import com.munshi_ai.data.repository.ProductRef
import com.munshi_ai.data.repository.RepoError
import com.munshi_ai.data.repository.RepoResult
import com.munshi_ai.data.repository.StockAddRequest
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.common.parseAmount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ProductFormValues(
    val name: String,
    val nameUrdu: String,
    val category: String,
    val unit: String,
    val sellingPrice: Double,
    val costPrice: Double,
    val lowStock: Double,
    val openingStock: Double,
    val aliases: List<String>,
)

/** Blocking: call on Dispatchers.IO. Creates the product, or updates [product] when it is not null. */
private fun saveProduct(repo: MunshiRepository, product: ProductInfo?, values: ProductFormValues): RepoResult<Long> {
    if (product == null) {
        return repo.products.createProduct(
            NewProduct(
                name = values.name,
                sellingPrice = values.sellingPrice,
                nameUrdu = values.nameUrdu.ifBlank { null },
                categoryName = values.category.ifBlank { null },
                unit = values.unit,
                costPrice = values.costPrice,
                lowStockThreshold = values.lowStock,
                openingStock = values.openingStock,
                aliases = values.aliases,
            ),
        )
    }
    val categoryName = values.category.trim()
    var categoryId: Long? = null
    if (categoryName.isNotEmpty()) {
        val existing = repo.products.listCategories().firstOrNull { it.name.equals(categoryName, ignoreCase = true) }
        if (existing != null) {
            categoryId = existing.id
        } else {
            when (val created = repo.products.createCategory(categoryName)) {
                is RepoResult.Success -> categoryId = created.data
                is RepoResult.Failure -> return created
            }
        }
    }
    val update = repo.products.updateProduct(
        product.id,
        mapOf(
            "name" to values.name,
            "nameUrdu" to values.nameUrdu.trim().ifEmpty { null },
            "categoryId" to categoryId,
            "unit" to values.unit,
            "sellingPrice" to values.sellingPrice,
            "costPrice" to values.costPrice,
            "lowStockThreshold" to values.lowStock,
        ),
    )
    return when (update) {
        is RepoResult.Success -> RepoResult.Success(product.id)
        is RepoResult.Failure -> update
    }
}

/** Add ([product] = null) or edit a product. Stock is changed with [StockActionDialog], not here. */
@Composable
fun ProductFormDialog(
    repo: MunshiRepository,
    product: ProductInfo?,
    onDismiss: () -> Unit,
    onSaved: (Long) -> Unit,
) {
    val editing = product != null
    var name by remember { mutableStateOf(product?.name ?: "") }
    var nameUrdu by remember { mutableStateOf(product?.nameUrdu ?: "") }
    var category by remember { mutableStateOf(product?.categoryName ?: "") }
    var unit by remember { mutableStateOf(product?.unit ?: "pcs") }
    var sellingPrice by remember { mutableStateOf(product?.let { formatQuantity(it.sellingPrice) } ?: "") }
    var costPrice by remember { mutableStateOf(product?.let { formatQuantity(it.costPrice) } ?: "") }
    var lowStock by remember { mutableStateOf(product?.let { formatQuantity(it.lowStockThreshold) } ?: "5") }
    var openingStock by remember { mutableStateOf("0") }
    var aliases by remember { mutableStateOf("") }
    var nameError by remember { mutableStateOf<String?>(null) }
    var unitError by remember { mutableStateOf<String?>(null) }
    var sellError by remember { mutableStateOf<String?>(null) }
    var costError by remember { mutableStateOf<String?>(null) }
    var lowError by remember { mutableStateOf<String?>(null) }
    var openingError by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var categories by remember { mutableStateOf(emptyList<CategoryInfo>()) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        categories = withContext(Dispatchers.IO) { repo.products.listCategories() }
    }
    val suggestions = categories.filter { it.name.contains(category.trim(), ignoreCase = true) }.take(12)

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (editing) "Edit product" else "Add product") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextInput(name, { name = it; nameError = null }, "Product name *", error = nameError)
                TextInput(nameUrdu, { nameUrdu = it }, "Name in Urdu (optional)")
                TextInput(category, { category = it }, "Category", supportingText = "Pick one below or type a new one")
                if (suggestions.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(suggestions, key = { it.id }) { option ->
                            FilterChip(
                                selected = option.name.equals(category.trim(), ignoreCase = true),
                                onClick = { category = option.name },
                                label = { Text(option.name) },
                            )
                        }
                    }
                }
                TextInput(unit, { unit = it; unitError = null }, "Unit * (pcs, kg, litre, packet...)", error = unitError)
                NumberField(sellingPrice, { sellingPrice = it; sellError = null }, "Selling price *", error = sellError)
                NumberField(costPrice, { costPrice = it; costError = null }, "Cost price", error = costError)
                NumberField(lowStock, { lowStock = it; lowError = null }, "Low-stock alert at", error = lowError)
                if (!editing) {
                    NumberField(openingStock, { openingStock = it; openingError = null }, "Opening stock", error = openingError)
                    TextInput(aliases, { aliases = it }, "Other names, comma separated", supportingText = "e.g. doodh, milk")
                }
                if (saveError != null) {
                    Text(saveError ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving,
                onClick = {
                    var valid = true
                    if (name.isBlank()) { nameError = "Name is required"; valid = false }
                    if (unit.isBlank()) { unitError = "Unit is required"; valid = false }
                    val sell = parseAmount(sellingPrice)
                    if (sell == null || sell < 0.0) { sellError = "Enter the selling price"; valid = false }
                    val cost = if (costPrice.isBlank()) 0.0 else parseAmount(costPrice)
                    if (cost == null || cost < 0.0) { costError = "Enter a valid cost"; valid = false }
                    val low = if (lowStock.isBlank()) 0.0 else parseAmount(lowStock)
                    if (low == null || low < 0.0) { lowError = "Enter a valid number"; valid = false }
                    val opening = if (openingStock.isBlank()) 0.0 else parseAmount(openingStock)
                    if (!editing && (opening == null || opening < 0.0)) { openingError = "Enter a valid number"; valid = false }
                    if (!valid || sell == null || cost == null || low == null || opening == null) return@TextButton

                    val values = ProductFormValues(
                        name = name.trim(),
                        nameUrdu = nameUrdu,
                        category = category,
                        unit = unit.trim(),
                        sellingPrice = sell,
                        costPrice = cost,
                        lowStock = low,
                        openingStock = opening,
                        aliases = aliases.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                    )
                    scope.launch {
                        saving = true
                        saveError = null
                        val result = withContext(Dispatchers.IO) { saveProduct(repo, product, values) }
                        saving = false
                        when (result) {
                            is RepoResult.Success -> onSaved(result.data)
                            is RepoResult.Failure -> {
                                saveError = result.message
                                if (result.error == RepoError.DUPLICATE) nameError = "This product already exists"
                            }
                        }
                    }
                },
            ) { Text(if (saving) "Saving..." else "Save") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancel") } },
    )
}

enum class StockAction(val title: String, val quantityLabel: String) {
    ADD("Add stock", "Quantity received"),
    COUNT("Set counted stock", "Counted quantity on shelf"),
    WASTAGE("Record wastage", "Quantity lost or damaged"),
}

/** Add stock received, set the stock to a counted number, or remove wasted stock. [onDone] gets a confirmation message. */
@Composable
fun StockActionDialog(
    repo: MunshiRepository,
    product: ProductInfo,
    action: StockAction,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    var quantity by remember { mutableStateOf(if (action == StockAction.COUNT) formatQuantity(product.stockQuantity) else "") }
    var cost by remember { mutableStateOf(formatQuantity(product.costPrice)) }
    var selling by remember { mutableStateOf(formatQuantity(product.sellingPrice)) }
    var note by remember { mutableStateOf("") }
    var quantityError by remember { mutableStateOf<String?>(null) }
    var priceError by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("${action.title}: ${product.name}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "Current stock: ${formatQuantity(product.stockQuantity)} ${product.unit}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                NumberField(quantity, { quantity = it; quantityError = null }, "${action.quantityLabel} (${product.unit})", error = quantityError)
                if (action == StockAction.ADD) {
                    NumberField(cost, { cost = it; priceError = null }, "Cost price (per ${product.unit})", error = priceError)
                    NumberField(selling, { selling = it; priceError = null }, "Selling price (per ${product.unit})")
                }
                TextInput(note, { note = it }, "Note (optional)")
                if (saveError != null) {
                    Text(saveError ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving,
                onClick = {
                    val value = parseAmount(quantity)
                    val invalidQuantity = value == null || (if (action == StockAction.COUNT) value < 0.0 else value <= 0.0)
                    if (invalidQuantity || value == null) {
                        quantityError = if (action == StockAction.COUNT) "Enter 0 or more" else "Enter a quantity greater than zero"
                        return@TextButton
                    }
                    val newCost = parseAmount(cost)
                    val newSelling = parseAmount(selling)
                    if (action == StockAction.ADD && (newCost == null || newCost < 0.0 || newSelling == null || newSelling < 0.0)) {
                        priceError = "Enter valid prices"
                        return@TextButton
                    }
                    scope.launch {
                        saving = true
                        saveError = null
                        val outcome: RepoResult<String> = withContext(Dispatchers.IO) {
                            when (action) {
                                StockAction.ADD -> when (
                                    val r = repo.inventory.addStock(
                                        StockAddRequest(
                                            product = ProductRef(id = product.id),
                                            quantity = value,
                                            costPrice = if (newCost != null && newCost != product.costPrice) newCost else null,
                                            sellingPrice = if (newSelling != null && newSelling != product.sellingPrice) newSelling else null,
                                            notes = note.trim().ifEmpty { null },
                                        ),
                                    )
                                ) {
                                    is RepoResult.Success ->
                                        RepoResult.Success("Added ${formatQuantity(r.data.quantityAdded)} ${r.data.unit} of ${r.data.productName}. Stock is now ${formatQuantity(r.data.newStock)}.")
                                    is RepoResult.Failure -> r
                                }
                                StockAction.COUNT -> when (val r = repo.inventory.adjustStock(product.id, value, note)) {
                                    is RepoResult.Success ->
                                        RepoResult.Success("Stock of ${r.data.productName} set to ${formatQuantity(r.data.newStock)} ${r.data.unit}.")
                                    is RepoResult.Failure -> r
                                }
                                StockAction.WASTAGE -> when (val r = repo.inventory.recordWastage(product.id, value, note)) {
                                    is RepoResult.Success ->
                                        RepoResult.Success("Removed ${formatQuantity(value)} ${r.data.unit} of ${r.data.productName}. Stock is now ${formatQuantity(r.data.newStock)}.")
                                    is RepoResult.Failure -> r
                                }
                            }
                        }
                        saving = false
                        when (outcome) {
                            is RepoResult.Success -> onDone(outcome.data)
                            is RepoResult.Failure -> saveError = outcome.message
                        }
                    }
                },
            ) { Text(if (saving) "Saving..." else "Save") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancel") } },
    )
}

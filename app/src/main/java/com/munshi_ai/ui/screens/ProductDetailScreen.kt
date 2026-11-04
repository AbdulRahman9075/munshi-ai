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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.MovementInfo
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.ProductInfo
import com.munshi_ai.data.repository.RepoResult
import com.munshi_ai.ui.common.LocalAppConfig
import com.munshi_ai.ui.common.NearEndEffect
import com.munshi_ai.ui.common.PagedList
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.common.formatShortDateTime
import com.munshi_ai.ui.components.AppHeader
import com.munshi_ai.ui.components.ChipKind
import com.munshi_ai.ui.components.ConfirmDialog
import com.munshi_ai.ui.components.EmptyState
import com.munshi_ai.ui.components.ErrorState
import com.munshi_ai.ui.components.LoadingBox
import com.munshi_ai.ui.components.NoticeCard
import com.munshi_ai.ui.components.ProductFormDialog
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.StatusChip
import com.munshi_ai.ui.components.StockAction
import com.munshi_ai.ui.components.StockActionDialog
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.components.TextInput
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.theme.extra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun movementLabel(type: String): String = when (type) {
    "OPENING" -> "Opening stock"
    "PURCHASE" -> "Stock received"
    "SALE" -> "Sold"
    "RETURN_IN" -> "Customer return"
    "RETURN_OUT" -> "Returned to supplier"
    "ADJUSTMENT" -> "Stock count"
    "WASTAGE" -> "Wastage"
    else -> type
}

/** One product: details, edit, add stock, count, wastage, other names (aliases) and the stock history. */
@Composable
fun ProductDetailScreen(repo: MunshiRepository, productId: Long, nav: AppNavigator) {
    val symbol = LocalAppConfig.current.symbol
    var refreshKey by remember { mutableIntStateOf(0) }
    var product by remember { mutableStateOf<ProductInfo?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var showEdit by remember { mutableStateOf(false) }
    var stockAction by remember { mutableStateOf<StockAction?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    var newAlias by remember { mutableStateOf("") }
    var aliasError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(productId, refreshKey) {
        loadError = null
        when (val result = withContext(Dispatchers.IO) { repo.products.getProduct(productId) }) {
            is RepoResult.Success -> product = result.data
            is RepoResult.Failure -> loadError = result.message
        }
    }

    val history = remember(productId, refreshKey) {
        PagedList<MovementInfo>(pageSize = 20) { offset, limit ->
            repo.inventory.listMovements(productId, limit, offset)
        }
    }
    LaunchedEffect(history) { history.reload() }
    val listState = rememberLazyListState()
    NearEndEffect(listState, history)

    val current = product
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            AppHeader(title = current?.name ?: "Product", subtitle = "Product details", onBack = { nav.pop() })
        }
        if (current == null) {
            item {
                if (loadError != null) {
                    ErrorState(loadError ?: "", title = "Product not found", onRetry = { refreshKey++ })
                } else {
                    LoadingBox()
                }
            }
        } else {
            if (notice != null) {
                item {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        NoticeCard(message = notice ?: "", kind = ChipKind.SUCCESS)
                        TextButton(onClick = { notice = null }) { Text("Dismiss") }
                    }
                }
            }
            item {
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(current.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                val sub = listOfNotNull(current.nameUrdu?.takeIf { it.isNotBlank() }, current.categoryName ?: "Uncategorised")
                                Text(
                                    sub.joinToString(" · "),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            when {
                                current.stockQuantity <= 0.0 -> StatusChip("Out of stock", ChipKind.ERROR)
                                current.isLowStock -> StatusChip("Low stock", ChipKind.WARNING)
                                else -> StatusChip("In stock", ChipKind.SUCCESS)
                            }
                        }
                        Text(
                            "${formatQuantity(current.stockQuantity)} ${current.unit}",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (current.stockQuantity <= 0.0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "Alert when stock is ${formatQuantity(current.lowStockThreshold)} ${current.unit} or less",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            DetailValue("Selling price", formatMoney(symbol, current.sellingPrice))
                            DetailValue("Cost price", formatMoney(symbol, current.costPrice))
                            DetailValue("Margin", formatMoney(symbol, current.sellingPrice - current.costPrice))
                        }
                        Text(
                            "Stock value at cost: " + formatMoney(symbol, Math.max(current.stockQuantity, 0.0) * current.costPrice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { stockAction = StockAction.ADD }, modifier = Modifier.weight(1f)) { Text("Add stock") }
                        OutlinedButton(onClick = { showEdit = true }, modifier = Modifier.weight(1f)) { Text("Edit product") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { stockAction = StockAction.COUNT }, modifier = Modifier.weight(1f)) { Text("Set count") }
                        OutlinedButton(onClick = { stockAction = StockAction.WASTAGE }, modifier = Modifier.weight(1f)) { Text("Wastage") }
                    }
                }
            }
            item {
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        SectionHeader("Other names", subtitle = "Words you or the AI assistant use for this product")
                        Spacer(Modifier.height(8.dp))
                        if (current.aliases.isEmpty()) {
                            Text(
                                "No other names yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        current.aliases.forEach { alias ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(alias, modifier = Modifier.weight(1f))
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) { repo.products.removeAlias(current.id, alias) }
                                            refreshKey++
                                        }
                                    },
                                ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        TextInput(newAlias, { newAlias = it; aliasError = null }, "Add another name", error = aliasError)
                        Button(
                            onClick = {
                                scope.launch {
                                    when (val result = withContext(Dispatchers.IO) { repo.products.addAlias(current.id, newAlias) }) {
                                        is RepoResult.Success -> {
                                            newAlias = ""
                                            refreshKey++
                                        }
                                        is RepoResult.Failure -> aliasError = result.message
                                    }
                                }
                            },
                            enabled = newAlias.isNotBlank(),
                        ) { Text("Add name") }
                    }
                }
            }
            item {
                SectionHeader(
                    title = "Stock history",
                    subtitle = "Every change to this product's stock",
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            items(history.items, key = { it.id }) { movement ->
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(movementLabel(movement.movementType), fontWeight = FontWeight.SemiBold)
                            Text(
                                formatShortDateTime(movement.timestamp) + (movement.note?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            (if (movement.quantity > 0) "+" else "") + formatQuantity(movement.quantity) + " " + movement.unit,
                            fontWeight = FontWeight.Bold,
                            color = if (movement.quantity > 0) MaterialTheme.extra.success else MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            if (history.isLoading) item { LoadingBox() }
            if (history.hasLoaded && history.items.isEmpty() && !history.isLoading) {
                item { EmptyState("No stock history", "Stock changes will be listed here.") }
            }
            item {
                TextButton(onClick = { confirmRemove = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("Remove product from lists", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (showEdit && current != null) {
        ProductFormDialog(
            repo = repo,
            product = current,
            onDismiss = { showEdit = false },
            onSaved = {
                showEdit = false
                notice = "Product updated."
                refreshKey++
            },
        )
    }
    val action = stockAction
    if (action != null && current != null) {
        StockActionDialog(
            repo = repo,
            product = current,
            action = action,
            onDismiss = { stockAction = null },
            onDone = { message ->
                stockAction = null
                notice = message
                refreshKey++
            },
        )
    }
    if (confirmRemove && current != null) {
        ConfirmDialog(
            title = "Remove product?",
            message = "${current.name} will be hidden from lists and searches. Its sales history is kept.",
            confirmLabel = "Remove",
            destructive = true,
            onConfirm = {
                confirmRemove = false
                scope.launch {
                    val result = withContext(Dispatchers.IO) { repo.products.setProductActive(current.id, false) }
                    if (result is RepoResult.Success) nav.pop() else notice = (result as? RepoResult.Failure)?.message
                }
            },
            onDismiss = { confirmRemove = false },
        )
    }
}

@Composable
private fun DetailValue(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

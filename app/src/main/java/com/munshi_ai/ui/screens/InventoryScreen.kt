package com.munshi_ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.CategoryInfo
import com.munshi_ai.data.repository.InventoryValuation
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.ProductInfo
import com.munshi_ai.ui.common.LocalAppConfig
import com.munshi_ai.ui.common.NearEndEffect
import com.munshi_ai.ui.common.PagedList
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.components.AppHeader
import com.munshi_ai.ui.components.ChipKind
import com.munshi_ai.ui.components.EmptyState
import com.munshi_ai.ui.components.ErrorState
import com.munshi_ai.ui.components.LoadingBox
import com.munshi_ai.ui.components.NoticeCard
import com.munshi_ai.ui.components.ProductFormDialog
import com.munshi_ai.ui.components.SearchField
import com.munshi_ai.ui.components.StatCard
import com.munshi_ai.ui.components.StatusChip
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.navigation.Route
import com.munshi_ai.ui.navigation.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class InventoryStats(val valuation: InventoryValuation, val lowStockCount: Int)

@Composable
fun InventoryScreen(repo: MunshiRepository, nav: AppNavigator) {
    val symbol = LocalAppConfig.current.symbol
    var search by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable { mutableStateOf(-1L) }
    var lowOnly by rememberSaveable { mutableStateOf(false) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var categories by remember { mutableStateOf(emptyList<CategoryInfo>()) }
    var stats by remember { mutableStateOf<InventoryStats?>(null) }

    LaunchedEffect(refreshKey) {
        val loaded = withContext(Dispatchers.IO) {
            Pair(
                repo.products.listCategories().filter { it.productCount > 0 },
                InventoryStats(repo.summaries.inventoryValuation(), repo.inventory.listLowStock().size),
            )
        }
        categories = loaded.first
        stats = loaded.second
    }

    val pager = remember(search, categoryId, lowOnly, refreshKey) {
        PagedList<ProductInfo>(pageSize = 30) { offset, limit ->
            repo.products.listProducts(
                search = search,
                categoryId = if (categoryId >= 0) categoryId else null,
                lowStockOnly = lowOnly,
                limit = limit,
                offset = offset,
            )
        }
    }
    LaunchedEffect(pager) { pager.reload() }
    val listState = rememberLazyListState()
    NearEndEffect(listState, pager)

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                AppHeader(
                    title = "Inventory",
                    subtitle = "Products, stock and prices",
                    onAvatarClick = { nav.push(Route(Routes.SETTINGS)) },
                )
            }
            val currentStats = stats
            if (currentStats != null) {
                item {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCard(
                            title = "Stock value",
                            value = formatMoney(symbol, currentStats.valuation.costValue),
                            caption = "${currentStats.valuation.activeProducts} products at cost",
                            modifier = Modifier.weight(1f),
                        )
                        StatCard(
                            title = "Low stock",
                            value = currentStats.lowStockCount.toString(),
                            caption = if (currentStats.lowStockCount == 0) "All good" else "Need restocking",
                            modifier = Modifier.weight(1f),
                            onClick = { lowOnly = true },
                        )
                    }
                }
            }
            item {
                SearchField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = "Search name, Urdu name or other name",
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        FilterChip(
                            selected = !lowOnly && categoryId < 0,
                            onClick = { lowOnly = false; categoryId = -1L },
                            label = { Text("All") },
                        )
                    }
                    item {
                        FilterChip(selected = lowOnly, onClick = { lowOnly = !lowOnly }, label = { Text("Low stock") })
                    }
                    items(categories, key = { it.id }) { category ->
                        FilterChip(
                            selected = categoryId == category.id,
                            onClick = { categoryId = if (categoryId == category.id) -1L else category.id },
                            label = { Text("${category.name} (${category.productCount})") },
                        )
                    }
                }
            }
            if (notice != null) {
                item {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        NoticeCard(message = notice ?: "", kind = ChipKind.SUCCESS)
                        TextButton(onClick = { notice = null }) { Text("Dismiss") }
                    }
                }
            }
            items(pager.items, key = { it.id }) { product ->
                InventoryProductRow(
                    product = product,
                    symbol = symbol,
                    onClick = { nav.push(Route(Routes.PRODUCT, product.id)) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            if (pager.isLoading) item { LoadingBox() }
            if (pager.error != null && !pager.isLoading) {
                item { ErrorState(pager.error ?: "", title = "Could not load products", onRetry = { refreshKey++ }) }
            }
            if (pager.hasLoaded && pager.items.isEmpty() && !pager.isLoading && pager.error == null) {
                item {
                    EmptyState(
                        title = if (search.isBlank() && !lowOnly && categoryId < 0) "No products yet" else "No products found",
                        message = if (search.isBlank() && !lowOnly && categoryId < 0) "Add your first product to start tracking stock." else "Try a different search or filter.",
                        actionLabel = if (search.isBlank() && !lowOnly && categoryId < 0) "Add product" else null,
                        onAction = { showAdd = true },
                    )
                }
            }
        }
        FloatingActionButton(
            onClick = { showAdd = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = "Add product")
        }
    }

    if (showAdd) {
        ProductFormDialog(
            repo = repo,
            product = null,
            onDismiss = { showAdd = false },
            onSaved = {
                showAdd = false
                notice = "Product added."
                refreshKey++
            },
        )
    }
}

@Composable
private fun InventoryProductRow(
    product: ProductInfo,
    symbol: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SurfaceCard(modifier = modifier.fillMaxWidth(), onClick = onClick) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        product.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(product.nameUrdu?.takeIf { it.isNotBlank() }, product.categoryName ?: "Uncategorised").joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when {
                    product.stockQuantity <= 0.0 -> StatusChip("Out of stock", ChipKind.ERROR)
                    product.isLowStock -> StatusChip("Low stock", ChipKind.WARNING)
                    else -> StatusChip("In stock", ChipKind.SUCCESS)
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LabeledValue("Stock", "${formatQuantity(product.stockQuantity)} ${product.unit}")
                LabeledValue("Selling", formatMoney(symbol, product.sellingPrice))
                LabeledValue("Cost", formatMoney(symbol, product.costPrice))
            }
        }
    }
}

@Composable
private fun LabeledValue(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

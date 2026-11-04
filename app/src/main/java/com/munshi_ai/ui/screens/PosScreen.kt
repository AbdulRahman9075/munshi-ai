package com.munshi_ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import com.munshi_ai.ui.components.QuantityDialog
import com.munshi_ai.ui.components.ReceiptDialog
import com.munshi_ai.ui.components.SearchField
import com.munshi_ai.ui.components.StatusChip
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.navigation.Route
import com.munshi_ai.ui.navigation.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Point of sale: pick products into the cart here, then review and check out. */
@Composable
fun PosScreen(repo: MunshiRepository, nav: AppNavigator, cart: PosCartState) {
    var showCheckout by rememberSaveable { mutableStateOf(false) }
    var receiptId by remember { mutableStateOf<Long?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    if (showCheckout && cart.itemCount > 0) {
        PosCheckoutScreen(
            repo = repo,
            cart = cart,
            onBack = { showCheckout = false },
            onSaleSaved = { transactionId, message ->
                showCheckout = false
                receiptId = transactionId
                notice = message
                refreshKey++
            },
        )
    } else {
        PosCatalog(
            repo = repo,
            nav = nav,
            cart = cart,
            refreshKey = refreshKey,
            notice = notice,
            onDismissNotice = { notice = null },
            onReview = { showCheckout = true },
        )
    }

    receiptId?.let { id -> ReceiptDialog(repo, id, onDismiss = { receiptId = null }) }
}

@Composable
private fun PosCatalog(
    repo: MunshiRepository,
    nav: AppNavigator,
    cart: PosCartState,
    refreshKey: Int,
    notice: String?,
    onDismissNotice: () -> Unit,
    onReview: () -> Unit,
) {
    val symbol = LocalAppConfig.current.symbol
    var search by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable { mutableStateOf(-1L) }
    var categories by remember { mutableStateOf(emptyList<CategoryInfo>()) }
    var message by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<ProductInfo?>(null) }

    LaunchedEffect(refreshKey) {
        categories = withContext(Dispatchers.IO) { repo.products.listCategories().filter { it.productCount > 0 } }
    }

    val pager = remember(search, categoryId, refreshKey) {
        PagedList<ProductInfo>(pageSize = 30) { offset, limit ->
            repo.products.listProducts(
                search = search,
                categoryId = if (categoryId >= 0) categoryId else null,
                limit = limit,
                offset = offset,
            )
        }
    }
    LaunchedEffect(pager) { pager.reload() }
    val listState = rememberLazyListState()
    NearEndEffect(listState, pager)

    Column(Modifier.fillMaxSize()) {
        AppHeader(
            title = "Point of sale",
            subtitle = "Tap a product to add it to the cart",
            onAvatarClick = { nav.push(Route(Routes.SETTINGS)) },
        )
        SearchField(
            value = search,
            onValueChange = { search = it },
            placeholder = "Search by name or other name (doodh, chawal...)",
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        if (categories.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    FilterChip(selected = categoryId < 0, onClick = { categoryId = -1L }, label = { Text("All") })
                }
                items(categories, key = { it.id }) { category ->
                    FilterChip(
                        selected = categoryId == category.id,
                        onClick = { categoryId = category.id },
                        label = { Text(category.name) },
                    )
                }
            }
        }
        if (notice != null) {
            NoticeCard(
                message = notice,
                title = "Sale saved",
                kind = ChipKind.SUCCESS,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            TextButton(onClick = onDismissNotice, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Dismiss") }
        }
        if (message != null) {
            NoticeCard(
                message = message ?: "",
                kind = ChipKind.WARNING,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(pager.items, key = { it.id }) { product ->
                val inCart = cart.quantityOf(product.id)
                ProductChoiceRow(
                    product = product,
                    symbol = symbol,
                    inCart = inCart,
                    onAdd = {
                        message = if (cart.add(product)) null else "Only ${formatQuantity(product.stockQuantity)} ${product.unit} of ${product.name} in stock."
                    },
                    onRemoveOne = { cart.setQuantity(product.id, inCart - 1.0) },
                    onEditQuantity = { editing = product },
                )
            }
            if (pager.isLoading) item { LoadingBox() }
            if (pager.error != null && !pager.isLoading) {
                item { ErrorState(pager.error ?: "", title = "Could not load products") }
            }
            if (pager.hasLoaded && pager.items.isEmpty() && !pager.isLoading && pager.error == null) {
                item {
                    EmptyState(
                        title = if (search.isBlank()) "No products yet" else "No products found",
                        message = if (search.isBlank()) "Add products in Inventory to start selling." else "Nothing matches \"$search\".",
                        actionLabel = if (search.isBlank()) "Open inventory" else null,
                        onAction = { nav.openTab(Routes.INVENTORY) },
                    )
                }
            }
        }

        if (cart.itemCount > 0) {
            Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${cart.itemCount} item(s) in cart",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            formatMoney(symbol, cart.subtotal),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    OutlinedButton(onClick = { cart.clear() }) { Text("Clear") }
                    Row(Modifier.padding(start = 8.dp)) {
                        Button(onClick = onReview) { Text("Review cart") }
                    }
                }
            }
        }
    }

    editing?.let { product ->
        QuantityDialog(
            title = product.name,
            unit = product.unit,
            initial = cart.quantityOf(product.id).takeIf { it > 0.0 } ?: 1.0,
            maxQuantity = product.stockQuantity,
            onConfirm = { quantity ->
                if (cart.quantityOf(product.id) > 0.0) {
                    cart.setQuantity(product.id, quantity)
                } else {
                    cart.add(product, quantity)
                }
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun ProductChoiceRow(
    product: ProductInfo,
    symbol: String,
    inCart: Double,
    onAdd: () -> Unit,
    onRemoveOne: () -> Unit,
    onEditQuantity: () -> Unit,
) {
    val outOfStock = product.stockQuantity <= 0.0
    SurfaceCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    product.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${formatMoney(symbol, product.sellingPrice)} / ${product.unit}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${formatQuantity(product.stockQuantity)} ${product.unit} in stock",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (outOfStock) {
                        StatusChip("Out of stock", ChipKind.ERROR)
                    } else if (product.isLowStock) {
                        StatusChip("Low stock", ChipKind.WARNING)
                    }
                }
            }
            if (inCart > 0.0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onRemoveOne) { Text("−") }
                    TextButton(onClick = onEditQuantity) { Text(formatQuantity(inCart), fontWeight = FontWeight.Bold) }
                    TextButton(onClick = onAdd, enabled = inCart < product.stockQuantity) { Text("+") }
                }
            } else {
                FilledTonalButton(onClick = onAdd, enabled = !outOfStock) { Text("Add") }
            }
        }
    }
}

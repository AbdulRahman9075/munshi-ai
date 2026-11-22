package com.munshi_ai.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.ProductInfo
import com.munshi_ai.ui.common.NearEndEffect
import com.munshi_ai.ui.common.PagedList
import com.munshi_ai.ui.common.formatQuantity

/** Search the products in the database (name, Urdu name, aliases) and pick one. */
@Composable
fun ProductPickerDialog(
    repo: MunshiRepository,
    onPick: (ProductInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    val pager = remember(search) {
        PagedList<ProductInfo>(pageSize = 20) { offset, limit ->
            repo.products.listProducts(search = search, limit = limit, offset = offset)
        }
    }
    LaunchedEffect(pager) { pager.reload() }
    val listState = rememberLazyListState()
    NearEndEffect(listState, pager)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a product") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchField(search, { search = it }, "Search products")
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(pager.items, key = { it.id }) { product ->
                        SurfaceCard(Modifier.fillMaxWidth(), onClick = { onPick(product) }) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(product.name, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        (product.categoryName ?: "Uncategorised") + " · " + formatQuantity(product.stockQuantity) + " " + product.unit + " in stock",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    if (pager.isLoading) item { LoadingBox() }
                    if (pager.items.isEmpty() && pager.hasLoaded && !pager.isLoading) {
                        item {
                            Text(
                                "No products found.",
                                modifier = Modifier.padding(12.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

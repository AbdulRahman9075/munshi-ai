package com.munshi_ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.CustomerInfo
import com.munshi_ai.data.repository.DashboardSummary
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.ui.common.LocalAppConfig
import com.munshi_ai.ui.common.NearEndEffect
import com.munshi_ai.ui.common.PagedList
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.components.AppHeader
import com.munshi_ai.ui.components.ChipKind
import com.munshi_ai.ui.components.CustomerFormDialog
import com.munshi_ai.ui.components.CustomerRow
import com.munshi_ai.ui.components.EmptyState
import com.munshi_ai.ui.components.ErrorState
import com.munshi_ai.ui.components.LoadingBox
import com.munshi_ai.ui.components.NoticeCard
import com.munshi_ai.ui.components.SearchField
import com.munshi_ai.ui.components.StatCard
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.navigation.Route
import com.munshi_ai.ui.navigation.Routes
import com.munshi_ai.ui.theme.extra
import androidx.compose.material3.MaterialTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Customers and their khata balances. Tap a customer to open the full ledger. */
@Composable
fun CustomerLedgerScreen(repo: MunshiRepository, nav: AppNavigator) {
    val symbol = LocalAppConfig.current.symbol
    var search by rememberSaveable { mutableStateOf("") }
    var onlyOwing by rememberSaveable { mutableStateOf(false) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var summary by remember { mutableStateOf<DashboardSummary?>(null) }

    LaunchedEffect(refreshKey) {
        summary = withContext(Dispatchers.IO) { repo.reports.dashboard() }
    }

    val pager = remember(search, onlyOwing, refreshKey) {
        PagedList<CustomerInfo>(pageSize = 30) { offset, limit ->
            repo.customers.listCustomers(search = search, onlyOwing = onlyOwing, limit = limit, offset = offset)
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
                    title = "Customers",
                    subtitle = "Khata and ledger",
                    onAvatarClick = { nav.push(Route(Routes.SETTINGS)) },
                )
            }
            val current = summary
            if (current != null) {
                item {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCard(
                            title = "Total outstanding",
                            value = formatMoney(symbol, current.totalOutstanding),
                            caption = "Money customers owe you",
                            tint = MaterialTheme.extra.warning,
                            tintContainer = MaterialTheme.extra.warningContainer,
                            modifier = Modifier.weight(1f),
                        )
                        StatCard(
                            title = "Customers owing",
                            value = current.customersOwing.toString(),
                            caption = "With a balance to collect",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            item {
                SearchField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = "Search name, phone or other name",
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item { FilterChip(selected = !onlyOwing, onClick = { onlyOwing = false }, label = { Text("All customers") }) }
                    item { FilterChip(selected = onlyOwing, onClick = { onlyOwing = true }, label = { Text("Owing money") }) }
                }
            }
            if (notice != null) {
                item {
                    NoticeCard(
                        message = notice ?: "",
                        kind = ChipKind.SUCCESS,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            items(pager.items, key = { it.id }) { customer ->
                CustomerRow(
                    customer = customer,
                    symbol = symbol,
                    onClick = { nav.push(Route(Routes.LEDGER, customer.id)) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            if (pager.isLoading) item { LoadingBox() }
            if (pager.error != null && !pager.isLoading) {
                item { ErrorState(pager.error ?: "", title = "Could not load customers", onRetry = { refreshKey++ }) }
            }
            if (pager.hasLoaded && pager.items.isEmpty() && !pager.isLoading && pager.error == null) {
                val plain = search.isBlank() && !onlyOwing
                item {
                    EmptyState(
                        title = if (plain) "No customers yet" else "No customers found",
                        message = if (plain) "Add a customer to start tracking khata." else "Try a different search or filter.",
                        actionLabel = if (plain) "Add customer" else null,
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
            Icon(Icons.Filled.Add, contentDescription = "Add customer")
        }
    }

    if (showAdd) {
        CustomerFormDialog(
            repo = repo,
            customer = null,
            onDismiss = { showAdd = false },
            onSaved = { id ->
                showAdd = false
                notice = "Customer added."
                refreshKey++
                nav.push(Route(Routes.LEDGER, id))
            },
        )
    }
}

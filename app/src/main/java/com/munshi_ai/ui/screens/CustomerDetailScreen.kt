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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.CustomerInfo
import com.munshi_ai.data.repository.LedgerLine
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.RepoResult
import com.munshi_ai.ui.common.LocalAppConfig
import com.munshi_ai.ui.common.NearEndEffect
import com.munshi_ai.ui.common.PagedList
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatShortDateTime
import com.munshi_ai.ui.components.AdjustmentDialog
import com.munshi_ai.ui.components.AppHeader
import com.munshi_ai.ui.components.ChipKind
import com.munshi_ai.ui.components.ConfirmDialog
import com.munshi_ai.ui.components.CustomerFormDialog
import com.munshi_ai.ui.components.EmptyState
import com.munshi_ai.ui.components.ErrorState
import com.munshi_ai.ui.components.LoadingBox
import com.munshi_ai.ui.components.NoticeCard
import com.munshi_ai.ui.components.PaymentDialog
import com.munshi_ai.ui.components.ReceiptDialog
import com.munshi_ai.ui.components.SearchField
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.StatusChip
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.theme.extra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ledgerFilters = listOf(
    null to "All",
    "CREDIT" to "Credit given",
    "PAYMENT" to "Payments",
    "ADJUSTMENT" to "Adjustments",
)

/** The khata ledger of one customer: balance, actions, and every credit, payment and adjustment. */
@Composable
fun CustomerDetailScreen(repo: MunshiRepository, customerId: Long, nav: AppNavigator) {
    val symbol = LocalAppConfig.current.symbol
    var refreshKey by remember { mutableIntStateOf(0) }
    var customer by remember { mutableStateOf<CustomerInfo?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("ALL") }
    var notice by remember { mutableStateOf<String?>(null) }
    var errorNotice by remember { mutableStateOf<String?>(null) }
    var showPayment by remember { mutableStateOf(false) }
    var showAdjust by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var confirmDeactivate by remember { mutableStateOf(false) }
    var receiptId by remember { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(customerId, refreshKey) {
        loadError = null
        when (val result = withContext(Dispatchers.IO) { repo.customers.getCustomer(customerId) }) {
            is RepoResult.Success -> customer = result.data
            is RepoResult.Failure -> loadError = result.message
        }
    }

    val pager = remember(customerId, search, filter, refreshKey) {
        PagedList<LedgerLine>(pageSize = 30) { offset, limit ->
            repo.summaries.ledgerLines(
                customerId = customerId,
                search = search,
                entryType = if (filter == "ALL") null else filter,
                limit = limit,
                offset = offset,
            )
        }
    }
    LaunchedEffect(pager) { pager.reload() }
    val listState = rememberLazyListState()
    NearEndEffect(listState, pager)

    val current = customer
    // The balance after each entry is worked out from today's balance, so it is only shown for the full, unfiltered ledger.
    val showRunningBalance = search.isBlank() && filter == "ALL"
    val balancesAfter = ArrayList<Double>()
    if (current != null) {
        var running = current.balance
        pager.items.forEach { line ->
            balancesAfter.add(Math.round(running * 100.0) / 100.0)
            running -= line.entry.amount
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { AppHeader(title = current?.name ?: "Customer", subtitle = "Ledger", onBack = { nav.pop() }) }

        if (current == null) {
            item {
                if (loadError != null) {
                    ErrorState(loadError ?: "", title = "Customer not found", onRetry = { refreshKey++ })
                } else {
                    LoadingBox()
                }
            }
        } else {
            if (notice != null) {
                item {
                    NoticeCard(
                        message = notice ?: "",
                        kind = ChipKind.SUCCESS,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            if (errorNotice != null) {
                item {
                    NoticeCard(
                        message = errorNotice ?: "",
                        kind = ChipKind.ERROR,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            item {
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            when {
                                current.balance > 0.0 -> "Customer owes you"
                                current.balance < 0.0 -> "Customer paid in advance"
                                else -> "Balance settled"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            formatMoney(symbol, Math.abs(current.balance)),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (current.balance > 0.0) MaterialTheme.extra.warning else MaterialTheme.colorScheme.onSurface,
                        )
                        val contact = listOfNotNull(
                            current.nameUrdu?.takeIf { it.isNotBlank() },
                            current.phone?.takeIf { it.isNotBlank() },
                            current.address?.takeIf { it.isNotBlank() },
                        )
                        if (contact.isNotEmpty()) {
                            Text(
                                contact.joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val limit = current.creditLimit
                        if (limit != null && limit > 0.0) {
                            val used = (current.balance / limit).coerceIn(0.0, 1.0).toFloat()
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(progress = { used }, modifier = Modifier.fillMaxWidth())
                            Text(
                                "Credit limit ${formatMoney(symbol, limit)} · ${Math.round(used * 100)}% used",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text(
                                "No credit limit set",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { showPayment = true }, modifier = Modifier.weight(1f)) { Text("Receive payment") }
                        OutlinedButton(onClick = { showAdjust = true }, modifier = Modifier.weight(1f)) { Text("Adjust balance") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showEdit = true }, modifier = Modifier.weight(1f)) { Text("Edit details") }
                        TextButton(onClick = { confirmDeactivate = true }, modifier = Modifier.weight(1f)) {
                            Text("Deactivate", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            item {
                SectionHeader(
                    title = "Ledger history",
                    subtitle = "Newest first. Tap a sale to see its receipt.",
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            item {
                SearchField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = "Search note, receipt, method or date",
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(ledgerFilters, key = { it.second }) { option ->
                        val key = option.first ?: "ALL"
                        FilterChip(selected = filter == key, onClick = { filter = key }, label = { Text(option.second) })
                    }
                }
            }
            items(pager.items.size, key = { pager.items[it].entry.id }) { index ->
                val line = pager.items[index]
                LedgerEntryCard(
                    line = line,
                    symbol = symbol,
                    balanceAfter = if (showRunningBalance && index < balancesAfter.size) balancesAfter[index] else null,
                    onOpenReceipt = { line.entry.transactionId?.let { receiptId = it } },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            if (pager.isLoading) item { LoadingBox() }
            if (pager.error != null && !pager.isLoading) {
                item { ErrorState(pager.error ?: "", title = "Could not load the ledger", onRetry = { refreshKey++ }) }
            }
            if (pager.hasLoaded && pager.items.isEmpty() && !pager.isLoading && pager.error == null) {
                item {
                    EmptyState(
                        title = if (search.isBlank() && filter == "ALL") "No ledger entries yet" else "No entries found",
                        message = if (search.isBlank() && filter == "ALL") "Credit sales, payments and adjustments will appear here." else "Try a different search or filter.",
                    )
                }
            }
        }
    }

    if (showPayment && current != null) {
        PaymentDialog(
            repo = repo,
            customer = current,
            symbol = symbol,
            onDismiss = { showPayment = false },
            onDone = { message ->
                showPayment = false
                errorNotice = null
                notice = message
                refreshKey++
            },
        )
    }
    if (showAdjust && current != null) {
        AdjustmentDialog(
            repo = repo,
            customer = current,
            symbol = symbol,
            onDismiss = { showAdjust = false },
            onDone = { message ->
                showAdjust = false
                errorNotice = null
                notice = message
                refreshKey++
            },
        )
    }
    if (showEdit && current != null) {
        CustomerFormDialog(
            repo = repo,
            customer = current,
            onDismiss = { showEdit = false },
            onSaved = {
                showEdit = false
                errorNotice = null
                notice = "Customer details saved."
                refreshKey++
            },
        )
    }
    if (confirmDeactivate && current != null) {
        ConfirmDialog(
            title = "Deactivate customer?",
            message = "${current.name} will be hidden from customer lists. Their ledger is kept. A customer with a balance must be settled first.",
            confirmLabel = "Deactivate",
            destructive = true,
            onConfirm = {
                confirmDeactivate = false
                scope.launch {
                    when (val result = withContext(Dispatchers.IO) { repo.customers.setCustomerActive(current.id, false) }) {
                        is RepoResult.Success -> nav.pop()
                        is RepoResult.Failure -> {
                            notice = null
                            errorNotice = result.message
                        }
                    }
                }
            },
            onDismiss = { confirmDeactivate = false },
        )
    }
    receiptId?.let { id -> ReceiptDialog(repo, id, onDismiss = { receiptId = null }) }
}

@Composable
private fun LedgerEntryCard(
    line: LedgerLine,
    symbol: String,
    balanceAfter: Double?,
    onOpenReceipt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entry = line.entry
    val isPayment = entry.amount < 0.0
    val typeLabel = when (entry.entryType) {
        "CREDIT" -> "Credit given"
        "PAYMENT" -> "Payment received"
        else -> "Adjustment"
    }
    val detail = listOfNotNull(
        line.receiptNo?.let { "Receipt $it" },
        entry.paymentMethod?.lowercase()?.replaceFirstChar { it.uppercase() },
        entry.note?.takeIf { it.isNotBlank() },
        if (entry.source != "MANUAL") "via AI" else null,
    ).joinToString(" · ")
    SurfaceCard(modifier = modifier.fillMaxWidth(), onClick = if (entry.transactionId != null) onOpenReceipt else null) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(typeLabel, fontWeight = FontWeight.SemiBold)
                    StatusChip(
                        if (isPayment) (if (entry.entryType == "PAYMENT") "Paid" else "Owes less") else "Owes more",
                        if (isPayment) ChipKind.SUCCESS else ChipKind.WARNING,
                    )
                }
                Text(
                    formatShortDateTime(entry.timestamp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (detail.isNotEmpty()) {
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    (if (isPayment) "− " else "+ ") + formatMoney(symbol, Math.abs(entry.amount)),
                    fontWeight = FontWeight.Bold,
                    color = if (isPayment) MaterialTheme.extra.success else MaterialTheme.colorScheme.onSurface,
                )
                if (balanceAfter != null) {
                    Text(
                        "Balance " + formatMoney(symbol, balanceAfter),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

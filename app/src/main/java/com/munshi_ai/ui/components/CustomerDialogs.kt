package com.munshi_ai.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.CustomerInfo
import com.munshi_ai.data.repository.CustomerRef
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.NewCustomer
import com.munshi_ai.data.repository.PaymentMethod
import com.munshi_ai.data.repository.PaymentRequest
import com.munshi_ai.data.repository.RepoResult
import com.munshi_ai.ui.common.PagedList
import com.munshi_ai.ui.common.NearEndEffect
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.common.parseAmount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PHONE_PATTERN = Regex("[+0-9][0-9\\- ]{6,19}")

/** Create ([customer] = null) or edit a customer. [onSaved] receives the customer id. */
@Composable
fun CustomerFormDialog(
    repo: MunshiRepository,
    customer: CustomerInfo?,
    onDismiss: () -> Unit,
    onSaved: (Long) -> Unit,
) {
    val editing = customer != null
    var name by remember { mutableStateOf(customer?.name ?: "") }
    var nameUrdu by remember { mutableStateOf(customer?.nameUrdu ?: "") }
    var phone by remember { mutableStateOf(customer?.phone ?: "") }
    var address by remember { mutableStateOf(customer?.address ?: "") }
    var creditLimit by remember { mutableStateOf(customer?.creditLimit?.let { formatQuantity(it) } ?: "") }
    var aliases by remember { mutableStateOf("") }
    var nameError by remember { mutableStateOf<String?>(null) }
    var phoneError by remember { mutableStateOf<String?>(null) }
    var limitError by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (editing) "Edit customer" else "New customer") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextInput(name, { name = it; nameError = null }, "Name *", error = nameError)
                TextInput(nameUrdu, { nameUrdu = it }, "Name in Urdu (optional)")
                TextInput(phone, { phone = it; phoneError = null }, "Phone (optional)", error = phoneError, keyboardType = KeyboardType.Phone)
                TextInput(address, { address = it }, "Address (optional)")
                NumberField(creditLimit, { creditLimit = it; limitError = null }, "Credit limit (optional)", error = limitError, supportingText = "Leave empty for no limit")
                if (!editing) {
                    TextInput(aliases, { aliases = it }, "Other names, comma separated (optional)", supportingText = "e.g. Aslam bhai, Aslam sahab")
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
                    if (phone.isNotBlank() && !PHONE_PATTERN.matches(phone.trim())) {
                        phoneError = "Enter a valid phone number"; valid = false
                    }
                    val limit = if (creditLimit.isBlank()) null else parseAmount(creditLimit)
                    if (creditLimit.isNotBlank() && (limit == null || limit < 0.0)) {
                        limitError = "Enter a valid amount"; valid = false
                    }
                    if (!valid) return@TextButton
                    scope.launch {
                        saving = true
                        saveError = null
                        val result: RepoResult<Long> = withContext(Dispatchers.IO) {
                            if (customer == null) {
                                repo.customers.createCustomer(
                                    NewCustomer(
                                        name = name,
                                        nameUrdu = nameUrdu.trim().ifEmpty { null },
                                        phone = phone.trim().ifEmpty { null },
                                        address = address.trim().ifEmpty { null },
                                        creditLimit = limit,
                                        aliases = aliases.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                                    ),
                                )
                            } else {
                                when (
                                    val update = repo.customers.updateCustomer(
                                        customer.id,
                                        mapOf(
                                            "name" to name,
                                            "nameUrdu" to nameUrdu.trim().ifEmpty { null },
                                            "phone" to phone.trim().ifEmpty { null },
                                            "address" to address.trim().ifEmpty { null },
                                            "creditLimit" to limit,
                                        ),
                                    )
                                ) {
                                    is RepoResult.Success -> RepoResult.Success(customer.id)
                                    is RepoResult.Failure -> update
                                }
                            }
                        }
                        saving = false
                        when (result) {
                            is RepoResult.Success -> onSaved(result.data)
                            is RepoResult.Failure -> saveError = result.message
                        }
                    }
                },
            ) { Text(if (saving) "Saving..." else "Save") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A customer receives money against their khata. */
@Composable
fun PaymentDialog(
    repo: MunshiRepository,
    customer: CustomerInfo,
    symbol: String,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    var amount by remember { mutableStateOf(if (customer.balance > 0.0) formatQuantity(customer.balance) else "") }
    var method by remember { mutableStateOf(PaymentMethod.CASH) }
    var notes by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Receive payment") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "${customer.name} currently " + when {
                        customer.balance > 0.0 -> "owes ${formatMoney(symbol, customer.balance)}"
                        customer.balance < 0.0 -> "has paid ${formatMoney(symbol, -customer.balance)} in advance"
                        else -> "has no balance"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                NumberField(amount, { amount = it; error = null }, "Amount received ($symbol)", error = error)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(PaymentMethod.entries.toList()) { option ->
                        FilterChip(
                            selected = method == option,
                            onClick = { method = option },
                            label = { Text(option.name.lowercase().replaceFirstChar { it.uppercase() }) },
                        )
                    }
                }
                TextInput(notes, { notes = it }, "Note (optional)")
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving,
                onClick = {
                    val value = parseAmount(amount)
                    if (value == null || value <= 0.0) {
                        error = "Enter an amount greater than zero"
                        return@TextButton
                    }
                    scope.launch {
                        saving = true
                        val result = withContext(Dispatchers.IO) {
                            repo.ledger.recordPayment(
                                PaymentRequest(
                                    customer = CustomerRef(id = customer.id),
                                    amount = value,
                                    method = method,
                                    notes = notes.trim().ifEmpty { null },
                                ),
                            )
                        }
                        saving = false
                        when (result) {
                            is RepoResult.Success -> onDone(
                                "Received ${formatMoney(symbol, result.data.amountPaid)} from ${result.data.customerName}. " +
                                    "Balance is now ${formatMoney(symbol, result.data.newBalance)}.",
                            )
                            is RepoResult.Failure -> error = result.message
                        }
                    }
                },
            ) { Text(if (saving) "Saving..." else "Save payment") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A manual correction of a customer's balance. A note is required. */
@Composable
fun AdjustmentDialog(
    repo: MunshiRepository,
    customer: CustomerInfo,
    symbol: String,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    var amount by remember { mutableStateOf("") }
    var increase by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf("") }
    var amountError by remember { mutableStateOf<String?>(null) }
    var noteError by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Adjust balance") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Use this only to correct a mistake. It is recorded in the ledger with your note.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(selected = increase, onClick = { increase = true }, label = { Text("Customer owes more") })
                    }
                    item {
                        FilterChip(selected = !increase, onClick = { increase = false }, label = { Text("Customer owes less") })
                    }
                }
                NumberField(amount, { amount = it; amountError = null }, "Amount ($symbol)", error = amountError)
                TextInput(note, { note = it; noteError = null }, "Reason *", error = noteError)
                if (saveError != null) {
                    Text(saveError ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving,
                onClick = {
                    val value = parseAmount(amount)
                    var valid = true
                    if (value == null || value <= 0.0) { amountError = "Enter an amount greater than zero"; valid = false }
                    if (note.isBlank()) { noteError = "A reason is required"; valid = false }
                    if (!valid || value == null) return@TextButton
                    val signed = if (increase) value else -value
                    scope.launch {
                        saving = true
                        val result = withContext(Dispatchers.IO) { repo.ledger.addAdjustment(customer.id, signed, note) }
                        saving = false
                        when (result) {
                            is RepoResult.Success -> onDone("Balance adjusted by ${if (increase) "+" else "-"}${formatMoney(symbol, value)}.")
                            is RepoResult.Failure -> saveError = result.message
                        }
                    }
                },
            ) { Text(if (saving) "Saving..." else "Save adjustment") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Search the customer list (from the database) and pick one. The "New customer" button creates one on the spot. */
@Composable
fun CustomerPickerDialog(
    repo: MunshiRepository,
    onPick: (CustomerInfo) -> Unit,
    onDismiss: () -> Unit,
    symbol: String,
) {
    var search by remember { mutableStateOf("") }
    var showNew by remember { mutableStateOf(false) }
    val pager = remember(search) {
        PagedList<CustomerInfo>(pageSize = 20) { offset, limit ->
            repo.customers.listCustomers(search = search, limit = limit, offset = offset)
        }
    }
    LaunchedEffect(pager) { pager.reload() }
    val listState = rememberLazyListState()
    NearEndEffect(listState, pager)
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select customer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchField(search, { search = it }, "Search name, phone or alias")
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(pager.items, key = { it.id }) { customer ->
                        CustomerRow(customer, symbol, onClick = { onPick(customer) })
                    }
                    if (pager.items.isEmpty() && pager.hasLoaded && !pager.isLoading) {
                        item {
                            Text(
                                "No customers found.",
                                modifier = Modifier.padding(12.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (pager.isLoading) item { LoadingBox() }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showNew = true }) { Text("New customer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    if (showNew) {
        CustomerFormDialog(
            repo = repo,
            customer = null,
            onDismiss = { showNew = false },
            onSaved = { id ->
                showNew = false
                scope.launch {
                    val created = withContext(Dispatchers.IO) { repo.customers.getCustomer(id) }
                    if (created is RepoResult.Success) onPick(created.data)
                }
            },
        )
    }
}

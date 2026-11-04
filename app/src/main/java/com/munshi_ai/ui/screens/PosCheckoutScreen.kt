package com.munshi_ai.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.CustomerRef
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.ProductRef
import com.munshi_ai.data.repository.RepoError
import com.munshi_ai.data.repository.RepoResult
import com.munshi_ai.data.repository.SaleItemInput
import com.munshi_ai.data.repository.SaleOutcome
import com.munshi_ai.data.repository.SaleRequest
import com.munshi_ai.ui.common.LocalAppConfig
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.common.parseAmount
import com.munshi_ai.ui.components.AppHeader
import com.munshi_ai.ui.components.ChipKind
import com.munshi_ai.ui.components.ConfirmDialog
import com.munshi_ai.ui.components.CustomerPickerDialog
import com.munshi_ai.ui.components.NoticeCard
import com.munshi_ai.ui.components.NumberField
import com.munshi_ai.ui.components.QuantityDialog
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.SurfaceCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Double.twoDecimals(): Double = Math.round(this * 100.0) / 100.0

/**
 * Review the cart, choose cash or khata (credit), apply a discount and save the sale through
 * SalesRepository.recordSale / recordCreditSale. Nothing is saved until "Complete sale" is pressed.
 */
@Composable
fun PosCheckoutScreen(
    repo: MunshiRepository,
    cart: PosCartState,
    onBack: () -> Unit,
    onSaleSaved: (transactionId: Long, message: String) -> Unit,
) {
    val symbol = LocalAppConfig.current.symbol
    var showPicker by remember { mutableStateOf(false) }
    var editingProductId by remember { mutableStateOf<Long?>(null) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var limitMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    BackHandler(enabled = !saving) { onBack() }

    val subtotal = cart.subtotal
    val discountValue: Double? = if (cart.discountText.isBlank()) 0.0 else parseAmount(cart.discountText)
    val discountError: String? = when {
        discountValue == null -> "Enter a number"
        discountValue < 0.0 -> "Discount cannot be negative"
        discountValue > subtotal -> "Discount is more than the sale amount"
        else -> null
    }
    val discount = if (discountError == null && discountValue != null) discountValue else 0.0
    val total = (subtotal - discount).twoDecimals()
    val isCredit = cart.mode == PaymentMode.CREDIT
    val paidValue: Double? = if (cart.amountPaidText.isBlank()) 0.0 else parseAmount(cart.amountPaidText)
    val paidError: String? = if (!isCredit) null else when {
        paidValue == null -> "Enter a number"
        paidValue < 0.0 -> "Amount cannot be negative"
        paidValue >= total -> "Must be less than the total. Use Cash for a full payment."
        else -> null
    }
    val paidNow = if (isCredit && paidError == null && paidValue != null) paidValue else total
    val onKhata = if (isCredit) (total - paidNow).twoDecimals() else 0.0
    val stockProblem = cart.lines.firstOrNull { it.quantity > it.product.stockQuantity }
    val customerMissing = isCredit && cart.customer == null
    val canSubmit = !saving && cart.itemCount > 0 && discountError == null && paidError == null &&
        !customerMissing && stockProblem == null

    fun submit(overrideLimit: Boolean) {
        scope.launch {
            saving = true
            errorMessage = null
            val request = SaleRequest(
                items = cart.lines.map { SaleItemInput(ProductRef(id = it.product.id), it.quantity) },
                customer = cart.customer?.let { CustomerRef(id = it.id) },
                discount = discount,
                amountPaid = if (isCredit) paidNow else null,
                overrideCreditLimit = overrideLimit,
                notes = "POS sale",
            )
            val result: RepoResult<SaleOutcome> = withContext(Dispatchers.IO) {
                if (isCredit) repo.sales.recordCreditSale(request) else repo.sales.recordSale(request)
            }
            saving = false
            when (result) {
                is RepoResult.Success -> {
                    val outcome = result.data
                    val header = outcome.transaction.header
                    val warnings = if (outcome.warnings.isEmpty()) "" else
                        " Low stock: " + outcome.warnings.joinToString { it.productName } + "."
                    val balance = if (outcome.customerBalance != null && header.customerName != null)
                        " ${header.customerName} owes ${formatMoney(symbol, outcome.customerBalance)}." else ""
                    val message = "${header.receiptNo ?: "Sale"} saved for ${formatMoney(symbol, header.totalAmount)}.$balance$warnings"
                    cart.clear()
                    onSaleSaved(header.id, message)
                }
                is RepoResult.Failure -> {
                    if (result.error == RepoError.CREDIT_LIMIT_EXCEEDED) {
                        limitMessage = result.message
                    } else {
                        errorMessage = result.message
                    }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        AppHeader(title = "Checkout", subtitle = "${cart.itemCount} item(s)", onBack = onBack)

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(cart.lines, key = { it.product.id }) { line ->
                SurfaceCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(line.product.name, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${formatMoney(symbol, line.product.sellingPrice)} / ${line.product.unit}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(formatMoney(symbol, line.lineTotal), fontWeight = FontWeight.Bold)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { cart.setQuantity(line.product.id, line.quantity - 1.0) }) { Text("−") }
                            TextButton(onClick = { editingProductId = line.product.id }) {
                                Text("${formatQuantity(line.quantity)} ${line.product.unit}", fontWeight = FontWeight.Bold)
                            }
                            TextButton(
                                onClick = { cart.add(line.product) },
                                enabled = line.quantity < line.product.stockQuantity,
                            ) { Text("+") }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { cart.remove(line.product.id) }) {
                                Text("Remove", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        if (line.quantity > line.product.stockQuantity) {
                            Text(
                                "Only ${formatQuantity(line.product.stockQuantity)} ${line.product.unit} in stock",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            item { SectionHeader("Payment") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = cart.mode == PaymentMode.CASH,
                        onClick = { cart.mode = PaymentMode.CASH },
                        label = { Text("Cash (paid in full)") },
                    )
                    FilterChip(
                        selected = cart.mode == PaymentMode.CREDIT,
                        onClick = { cart.mode = PaymentMode.CREDIT },
                        label = { Text("Credit / khata") },
                    )
                }
            }
            item {
                SurfaceCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (isCredit) "Customer (required for credit)" else "Customer (optional)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val customer = cart.customer
                        if (customer == null) {
                            Text("Walk-in customer", style = MaterialTheme.typography.bodyLarge)
                        } else {
                            Text(customer.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Currently owes ${formatMoney(symbol, customer.balance)}" +
                                    (customer.creditLimit?.let { " · limit ${formatMoney(symbol, it)}" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { showPicker = true }) {
                                Text(if (customer == null) "Choose customer" else "Change")
                            }
                            if (customer != null) {
                                TextButton(onClick = { cart.customer = null }) { Text("Remove") }
                            }
                        }
                        if (customerMissing) {
                            Text(
                                "Choose a customer to put this sale on khata.",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            item {
                NumberField(
                    value = cart.discountText,
                    onValueChange = { cart.discountText = it },
                    label = "Discount ($symbol, optional)",
                    error = discountError,
                    imeAction = if (isCredit) ImeAction.Next else ImeAction.Done,
                )
            }
            if (isCredit) {
                item {
                    NumberField(
                        value = cart.amountPaidText,
                        onValueChange = { cart.amountPaidText = it },
                        label = "Paid now ($symbol, optional)",
                        error = paidError,
                        supportingText = "The rest goes on the customer's khata",
                        imeAction = ImeAction.Done,
                    )
                }
            }
            item {
                SurfaceCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SummaryLine("Subtotal", formatMoney(symbol, subtotal))
                        if (discount > 0.0) SummaryLine("Discount", "- " + formatMoney(symbol, discount))
                        HorizontalDivider()
                        SummaryLine("Total", formatMoney(symbol, total), bold = true)
                        if (isCredit) {
                            SummaryLine("Paid now", formatMoney(symbol, paidNow))
                            SummaryLine("Added to khata", formatMoney(symbol, onKhata), bold = true)
                        }
                    }
                }
            }
            if (errorMessage != null) {
                item { NoticeCard(message = errorMessage ?: "", title = "Sale not saved", kind = ChipKind.ERROR) }
            }
        }

        Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Button(
                    onClick = { submit(overrideLimit = false) },
                    enabled = canSubmit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Text(
                        if (saving) "Saving..." else if (isCredit) "Complete credit sale · ${formatMoney(symbol, total)}"
                        else "Complete cash sale · ${formatMoney(symbol, total)}",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }

    if (showPicker) {
        CustomerPickerDialog(
            repo = repo,
            symbol = symbol,
            onPick = { customer ->
                cart.customer = customer
                showPicker = false
            },
            onDismiss = { showPicker = false },
        )
    }

    val editingLine = cart.lines.firstOrNull { it.product.id == editingProductId }
    if (editingLine != null) {
        QuantityDialog(
            title = editingLine.product.name,
            unit = editingLine.product.unit,
            initial = editingLine.quantity,
            maxQuantity = editingLine.product.stockQuantity,
            onConfirm = { quantity ->
                cart.setQuantity(editingLine.product.id, quantity)
                editingProductId = null
            },
            onDismiss = { editingProductId = null },
        )
    }

    limitMessage?.let { message ->
        ConfirmDialog(
            title = "Credit limit exceeded",
            message = "$message\n\nDo you want to save this sale anyway?",
            confirmLabel = "Sell anyway",
            dismissLabel = "Go back",
            onConfirm = {
                limitMessage = null
                submit(overrideLimit = true)
            },
            onDismiss = { limitMessage = null },
        )
    }
}

@Composable
private fun SummaryLine(label: String, value: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
    }
}

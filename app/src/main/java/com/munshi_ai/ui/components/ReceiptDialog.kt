package com.munshi_ai.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.Receipt
import com.munshi_ai.data.repository.RepoResult
import com.munshi_ai.ui.common.formatDateTime
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatQuantity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface ReceiptState {
    data object Loading : ReceiptState
    data class Ready(val receipt: Receipt, val settings: Map<String, String>) : ReceiptState
    data class Failed(val message: String) : ReceiptState
}

/**
 * Shows a saved transaction as a receipt. The shop name, address, phone, header and footer come from AppSetting;
 * the lines come from the transaction itself.
 */
@Composable
fun ReceiptDialog(repo: MunshiRepository, transactionId: Long, onDismiss: () -> Unit) {
    var state by remember(transactionId) { mutableStateOf<ReceiptState>(ReceiptState.Loading) }

    LaunchedEffect(transactionId) {
        state = withContext(Dispatchers.IO) {
            when (val result = repo.sales.getReceipt(transactionId)) {
                is RepoResult.Success -> ReceiptState.Ready(result.data, repo.settings.getAll())
                is RepoResult.Failure -> ReceiptState.Failed(result.message)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Receipt") },
        text = {
            when (val current = state) {
                is ReceiptState.Loading -> LoadingBox()
                is ReceiptState.Failed -> ErrorState(current.message)
                is ReceiptState.Ready -> ReceiptBody(current.receipt, current.settings)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun ReceiptBody(receipt: Receipt, settings: Map<String, String>) {
    val header = receipt.detail.header
    val symbol = receipt.currencySymbol
    val shopName = receipt.shopName.ifBlank { "MunshiAI" }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(shopName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        settings["shopNameUrdu"]?.takeIf { it.isNotBlank() }?.let {
            Text(it, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        settings["shopAddress"]?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        settings["shopPhone"]?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        settings["receiptHeader"]?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        HorizontalDivider()
        ReceiptLine("Receipt", header.receiptNo ?: "#${header.id}")
        ReceiptLine("Date", formatDateTime(header.timestamp))
        ReceiptLine("Customer", header.customerName?.takeIf { it.isNotBlank() } ?: "Walk-in customer")
        HorizontalDivider()
        receipt.detail.lines.forEach { line ->
            Column {
                Text(line.productName, fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "${formatQuantity(line.quantity)} ${line.unit} × ${formatMoney(symbol, line.unitPrice)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(formatMoney(symbol, line.lineTotal))
                }
            }
        }
        HorizontalDivider()
        ReceiptLine("Subtotal", formatMoney(symbol, header.subtotal))
        if (header.discount > 0.0) ReceiptLine("Discount", "- " + formatMoney(symbol, header.discount))
        ReceiptLine("Total", formatMoney(symbol, header.totalAmount), bold = true)
        ReceiptLine("Paid", formatMoney(symbol, header.amountPaid))
        if (header.balanceDue > 0.0) ReceiptLine("Added to khata", formatMoney(symbol, header.balanceDue), bold = true)
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            when (header.paymentStatus) {
                "PAID" -> StatusChip("Paid in full", ChipKind.SUCCESS)
                "PARTIAL" -> StatusChip("Partly paid", ChipKind.WARNING)
                else -> StatusChip("On khata", ChipKind.WARNING)
            }
        }
        settings["receiptFooter"]?.takeIf { it.isNotBlank() }?.let {
            HorizontalDivider()
            Text(it, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ReceiptLine(label: String, value: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
    }
}

package com.munshi_ai.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.CustomerInfo
import com.munshi_ai.data.repository.TransactionHeader
import com.munshi_ai.ui.common.formatMoney
import com.munshi_ai.ui.common.formatShortDateTime

/** One line of transaction history: who, receipt number and time, amount and payment status. */
@Composable
fun TransactionRow(
    transaction: TransactionHeader,
    symbol: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SurfaceCard(modifier = modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = transaction.customerName?.takeIf { it.isNotBlank() } ?: "Walk-in customer",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = (transaction.receiptNo ?: "#${transaction.id}") + " · " + formatShortDateTime(transaction.timestamp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatMoney(symbol, transaction.totalAmount),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (transaction.type != "SALE") StatusChip(transaction.type.lowercase().replaceFirstChar { it.uppercase() }, ChipKind.INFO)
                    when (transaction.paymentStatus) {
                        "PAID" -> StatusChip("Paid", ChipKind.SUCCESS)
                        "PARTIAL" -> StatusChip("Part paid", ChipKind.WARNING)
                        else -> StatusChip("On khata", ChipKind.WARNING)
                    }
                }
            }
        }
    }
}

/** A customer in a list: name, phone and what they owe. */
@Composable
fun CustomerRow(
    customer: CustomerInfo,
    symbol: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SurfaceCard(modifier = modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = customer.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val detail = listOfNotNull(customer.nameUrdu, customer.phone).filter { it.isNotBlank() }.joinToString(" · ")
                if (detail.isNotEmpty()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatMoney(symbol, Math.abs(customer.balance)),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                when {
                    customer.balance > 0.0 -> StatusChip("Owes", ChipKind.WARNING)
                    customer.balance < 0.0 -> StatusChip("Advance", ChipKind.INFO)
                    else -> StatusChip("Settled", ChipKind.SUCCESS)
                }
            }
        }
    }
}

package com.munshi_ai.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import com.munshi_ai.ui.common.formatQuantity
import com.munshi_ai.ui.common.parseAmount

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = "Cancel",
    destructive: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    confirmLabel,
                    color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismissLabel) } },
    )
}

@Composable
fun InfoDialog(title: String, message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
    )
}

/** Asks for a quantity (decimals allowed). [maxQuantity] null = no upper limit. */
@Composable
fun QuantityDialog(
    title: String,
    unit: String,
    initial: Double,
    maxQuantity: Double?,
    onConfirm: (Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(formatQuantity(initial)) }
    val parsed = parseAmount(text)
    val error: String? = when {
        parsed == null -> "Enter a number"
        parsed <= 0.0 -> "Quantity must be more than zero"
        maxQuantity != null && parsed > maxQuantity -> "Only ${formatQuantity(maxQuantity)} $unit in stock"
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            NumberField(
                value = text,
                onValueChange = { text = it },
                label = "Quantity ($unit)",
                error = error,
                imeAction = ImeAction.Done,
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (parsed != null && error == null) onConfirm(parsed) },
                enabled = error == null,
            ) { Text("Update") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

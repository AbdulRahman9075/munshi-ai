package com.munshi_ai.ui.common

import com.munshi_ai.command.CommandControllerResult
import com.munshi_ai.command.CommandExecution
import com.munshi_ai.data.repository.BalanceInfo
import com.munshi_ai.data.repository.PaymentResult
import com.munshi_ai.data.repository.ProductInfo
import com.munshi_ai.data.repository.SaleOutcome
import com.munshi_ai.data.repository.SalesReport
import com.munshi_ai.data.repository.StockAddResult
import com.munshi_ai.data.repository.StockInfo
import com.munshi_ai.ui.components.ChipKind

/** A finished AI command, written for the shopkeeper. */
data class AiResultView(val title: String, val lines: List<String>, val kind: ChipKind)

fun describeCommandResult(result: CommandControllerResult, symbol: String): AiResultView = when (result) {
    is CommandControllerResult.Information -> AiResultView(result.title, result.lines, ChipKind.INFO)
    is CommandControllerResult.Success ->
        AiResultView("Done", result.executions.map { describeExecution(it, symbol) }, ChipKind.SUCCESS)
    is CommandControllerResult.NoAction ->
        AiResultView(
            "No action found",
            listOf("The assistant did not find a supported action in that command, so nothing was changed. Please rephrase it."),
            ChipKind.WARNING,
        )
    is CommandControllerResult.Failure.ModelFailed ->
        AiResultView("AI unavailable", listOf(result.message), ChipKind.ERROR)
    is CommandControllerResult.Failure.InvalidOutput ->
        AiResultView(
            "Not understood",
            listOf("The model's answer was not in the expected format, so nothing was changed.", result.message),
            ChipKind.ERROR,
        )
    is CommandControllerResult.Failure.ExecutionFailed -> {
        val lines = ArrayList<String>()
        result.completed.forEach { lines += "Done: " + describeExecution(it, symbol) }
        lines += "Could not do '${result.failedCommand}': ${result.message}"
        if (result.candidates.isNotEmpty()) {
            lines += "Did you mean: " + result.candidates.joinToString { it.label } + "?"
        }
        AiResultView("Could not finish", lines, ChipKind.ERROR)
    }
}

private fun describeExecution(execution: CommandExecution, symbol: String): String = when (val d = execution.data) {
    is com.munshi_ai.experimental.ExperimentalOutcome -> d.lines.joinToString("\n")
    is SaleOutcome -> {
        val h = d.transaction.header
        buildString {
            append("Sale saved (${h.receiptNo}): ${formatMoney(symbol, h.totalAmount)}")
            if (h.balanceDue > 0.0) append(", ${formatMoney(symbol, h.balanceDue)} added to khata")
            if (h.customerName != null && d.customerBalance != null) {
                append(". ${h.customerName} owes ${formatMoney(symbol, d.customerBalance)}")
            }
            if (d.warnings.isNotEmpty()) append(". Low stock: ${d.warnings.joinToString { it.productName }}")
        }
    }
    is ProductInfo -> "Product added: ${d.name} (${d.unit}), stock ${formatQuantity(d.stockQuantity)}"
    is StockInfo -> "${d.name}: ${formatQuantity(d.stockQuantity)} ${d.unit} in stock" + if (d.isLow) " (low)" else ""
    is BalanceInfo -> "${d.customerName} owes ${formatMoney(symbol, d.balance)}"
    is PaymentResult ->
        "Received ${formatMoney(symbol, d.amountPaid)} from ${d.customerName}. Balance is now ${formatMoney(symbol, d.newBalance)}"
    is StockAddResult -> "Added ${formatQuantity(d.quantityAdded)} ${d.unit} of ${d.productName}. Stock is now ${formatQuantity(d.newStock)}"
    is SalesReport -> "Sales ${d.fromDate} to ${d.toDate}: ${formatMoney(symbol, d.summary.totalSales)} in " +
        "${d.summary.transactionCount} sale(s). Collected ${formatMoney(symbol, d.summary.cashCollected)}, " +
        "on khata ${formatMoney(symbol, d.summary.creditGiven)}"
    else -> "${execution.commandName} done"
}

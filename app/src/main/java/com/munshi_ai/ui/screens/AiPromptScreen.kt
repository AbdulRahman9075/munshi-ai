package com.munshi_ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.munshi_ai.command.CommandController
import com.munshi_ai.command.CommandControllerResult
import com.munshi_ai.command.CommandExecution
import com.munshi_ai.command.MunshiCommandRepositoryAdapter
import com.munshi_ai.data.repository.BalanceInfo
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.PaymentResult
import com.munshi_ai.data.repository.ProductInfo
import com.munshi_ai.data.repository.SaleOutcome
import com.munshi_ai.data.repository.SalesReport
import com.munshi_ai.data.repository.StockAddResult
import com.munshi_ai.data.repository.StockInfo
import com.munshi_ai.slm.MunshiSystemPrompt
import com.munshi_ai.slm.SlmConfig
import com.munshi_ai.slm.SlmEngine
import com.munshi_ai.slm.SlmOutcome
import com.munshi_ai.slm.SlmResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AiPromptScreen(repository: MunshiRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val slmEngine = remember {
        SlmEngine.getInstance(
            context,
            SlmConfig(
                systemPrompt = MunshiSystemPrompt.SYSTEM_PROMPT,
                useExtraBufferTypes = false,
                cacheSystemPrompt = true,
                grammarAssetName = "intent.gbnf",
                guardInvalidGrammar = true,
            )
        )
    }
    // Checks the model's output and, only if it is valid, runs the matching repository functions.
    val controller = remember {
        CommandController(
            MunshiCommandRepositoryAdapter(repository),
            aiLog = repository.aiLog
        )
    }

    var userInput by remember { mutableStateOf("") }
    var modelOutput by remember { mutableStateOf("") }
    var commandResult by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var isPreparingModel by remember { mutableStateOf(true) }
    var isModelReady by remember { mutableStateOf(false) }
    var modelLoadFailed by remember { mutableStateOf(false) }

    LaunchedEffect(slmEngine) {
        status = "Preparing model..."
        val loaded = withContext(Dispatchers.IO) { slmEngine.loadModel() }
        when (loaded) {
            is SlmOutcome.Success -> {
                isModelReady = true
                modelLoadFailed = false
                status = "Ready"
            }
            is SlmOutcome.Failure -> {
                modelLoadFailed = true
                status = loaded.message
            }
        }
        isPreparingModel = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("AI Prompt")

        OutlinedTextField(
            value = userInput,
            onValueChange = { userInput = it },
            label = { Text("Enter your prompt") },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 200.dp),
            maxLines = Int.MAX_VALUE,
            enabled = !isLoading
        )

        Button(
            onClick = {
                val rawInput = userInput

                if (rawInput.isBlank()) {
                    status = "Enter a prompt first."
                    return@Button
                }

                scope.launch {
                    isLoading = true
                    modelOutput = ""
                    commandResult = ""
                    status = "Loading model..."

                    try {
                        val loaded = withContext(Dispatchers.IO) { slmEngine.loadModel() }
                        isModelReady = loaded is SlmOutcome.Success
                        modelLoadFailed = loaded is SlmOutcome.Failure

                        val outcome: SlmOutcome<SlmResult> = if (loaded is SlmOutcome.Failure) {
                            loaded
                        } else {
                            status = "Running model..."
                            withContext(Dispatchers.IO) { slmEngine.generate(rawInput) }
                        }

                        if (outcome is SlmOutcome.Success) {
                            modelOutput = outcome.value.text
                        }

                        status = "Running command..."
                        val (result, symbol) = withContext(Dispatchers.IO) {
                            controller.onModelOutput(rawInput, outcome) to repository.settings.getCurrency().symbol
                        }
                        commandResult = describe(result, symbol)
                        status = "Done"
                    } catch (e: Exception) {
                        status = "Error: ${e.message ?: "Unknown error"}"
                    } finally {
                        isLoading = false
                    }
                }
            },
            enabled = !isLoading && !isPreparingModel && (isModelReady || modelLoadFailed),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(when {
                isLoading -> "Running..."
                isPreparingModel -> "Preparing model..."
                modelLoadFailed -> "Retry Model Load"
                else -> "Run Model"
            })
        }

        if (isLoading || isPreparingModel) {
            CircularProgressIndicator()
        }

        if (status.isNotBlank()) {
            Text(status)
        }

        if (commandResult.isNotBlank()) {
            Text("Result")
            Text(commandResult)
        }

        OutlinedTextField(
            value = modelOutput,
            onValueChange = {},
            label = { Text("Raw Model Output") },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            readOnly = true
        )
    }
}

private fun money(value: Double) = "%.2f".format(value)

private fun describe(result: CommandControllerResult, symbol: String): String = when (result) {
    is CommandControllerResult.Success ->
        result.executions.joinToString("\n") { describe(it, symbol) }
    is CommandControllerResult.NoAction ->
        "No supported action was found in that command. Please rephrase it."
    is CommandControllerResult.Failure.ModelFailed -> result.message
    is CommandControllerResult.Failure.InvalidOutput ->
        "The model's answer was not in the expected format, so nothing was changed.\n${result.message}"
    is CommandControllerResult.Failure.ExecutionFailed -> buildString {
        if (result.completed.isNotEmpty()) {
            append("Done:\n")
            append(result.completed.joinToString("\n") { describe(it, symbol) })
            append("\n\n")
        }
        append("Could not do '${result.failedCommand}': ${result.message}")
        if (result.candidates.isNotEmpty()) {
            append("\nDid you mean: ${result.candidates.joinToString { it.label }}?")
        }
    }
}

private fun describe(execution: CommandExecution, symbol: String): String = when (val d = execution.data) {
    is SaleOutcome -> {
        val h = d.transaction.header
        buildString {
            append("Sale saved (${h.receiptNo}): $symbol ${money(h.totalAmount)}")
            if (h.balanceDue > 0.0) append(", $symbol ${money(h.balanceDue)} added to khata")
            if (h.customerName != null && d.customerBalance != null) {
                append("\n${h.customerName} owes $symbol ${money(d.customerBalance)}")
            }
            if (d.warnings.isNotEmpty()) append("\nLow stock: ${d.warnings.joinToString { it.productName }}")
        }
    }
    is ProductInfo -> "Product added: ${d.name} (${d.unit}), stock ${d.stockQuantity}"
    is StockInfo -> "${d.name}: ${d.stockQuantity} ${d.unit} in stock" + if (d.isLow) " (low)" else ""
    is BalanceInfo -> "${d.customerName} owes $symbol ${money(d.balance)}"
    is PaymentResult ->
        "Received $symbol ${money(d.amountPaid)} from ${d.customerName}. Balance now $symbol ${money(d.newBalance)}"
    is StockAddResult -> "Added ${d.quantityAdded} ${d.unit} of ${d.productName}. Stock now ${d.newStock}"
    is SalesReport -> "Sales ${d.fromDate} to ${d.toDate}: $symbol ${money(d.summary.totalSales)} " +
        "in ${d.summary.transactionCount} sales (cash $symbol ${money(d.summary.cashCollected)}, " +
        "credit $symbol ${money(d.summary.creditGiven)})"
    else -> "${execution.commandName} done"
}

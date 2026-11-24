package com.munshi_ai.command

import android.os.SystemClock
import com.munshi_ai.data.db.userFacingError
import com.munshi_ai.data.repository.AiLogEntry
import com.munshi_ai.data.repository.AiLogRepository
import com.munshi_ai.data.repository.AiLogStatus
import com.munshi_ai.data.repository.RepoError
import com.munshi_ai.data.repository.RepoResult
import com.munshi_ai.data.repository.SaleOutcome
import com.munshi_ai.slm.FinishReason
import com.munshi_ai.slm.SlmEngine
import com.munshi_ai.slm.SlmOutcome
import com.munshi_ai.slm.SlmResult

/**
 * Checks what the model wrote and, only if it is in the required format, carries the commands out.
 *
 *   val repo = MunshiRepository.getInstance(context)
 *   val controller = CommandController(MunshiCommandRepositoryAdapter(repo), aiLog = repo.aiLog)
 *   controller.resultListener = CommandResultListener { command, result -> /* show it; post to the UI thread */ }
 *
 *   // from the UI, for each typed command:
 *   controller.submit(SlmEngine.getInstance(context), "2 kilo cheeni Ali ko do")
 *
 * Steps for each model output:
 *  1. The whole output is format-checked (CommandValidator). If anything is wrong, NOTHING runs.
 *  2. "[]" means the model found no supported action: NoAction.
 *  3. The commands run in order through the adapter. The first failure stops the rest; commands that already
 *     ran stay done and are reported in ExecutionFailed.completed.
 *
 * onModelOutput runs on the thread that calls it, so call it off the main thread.
 */
class CommandController(
    private val repository: CommandRepositoryAdapter,
    private val aiLog: AiLogRepository? = null,
    private val modelName: String? = null,
) {

    /** Gets every result, on the thread that called onModelOutput. Post to the UI thread before touching views. */
    @Volatile var resultListener: CommandResultListener? = null

    /**
     * UI entry point: runs [command] through the model on the SLM worker thread, then handles the output
     * (format check, repository calls, log, [resultListener]).
     */
    fun submit(slm: SlmEngine, command: String) {
        val text = command.trim()
        if (text.isEmpty()) return
        slm.generateAsync(text) { outcome -> onModelOutput(text, outcome) }
    }

    /** Handles the SLM layer's outcome for [command]: checks it, runs it, logs it, reports to [resultListener] and returns the result. */
    fun onModelOutput(command: String, outcome: SlmOutcome<SlmResult>): CommandControllerResult {
        val started = SystemClock.elapsedRealtime()
        val result = process(outcome)
        val controllerMs = SystemClock.elapsedRealtime() - started
        writeLog(command, outcome, result, controllerMs)
        resultListener?.onCommandResult(command, result)
        return result
    }

    fun process(outcome: SlmOutcome<SlmResult>): CommandControllerResult = when (outcome) {
        is SlmOutcome.Success -> {
            if (outcome.value.finishReason == FinishReason.GRAMMAR_REJECTED) {
                CommandControllerResult.Failure.InvalidOutput("The model started an invalid answer, so nothing was changed.")
            } else {
                val result = process(outcome.value.text)
                if (result is CommandControllerResult.Failure.InvalidOutput &&
                    outcome.value.finishReason == FinishReason.MAX_TOKENS
                ) {
                    CommandControllerResult.Failure.InvalidOutput(
                        result.message + " The answer was cut off at the token limit (raise SlmConfig.maxNewTokens).",
                    )
                } else {
                    result
                }
            }
        }
        is SlmOutcome.Failure -> CommandControllerResult.Failure.ModelFailed(
            "SLM inference failed: ${outcome.message}",
        )
    }

    fun process(modelOutput: String): CommandControllerResult {
        val commands = when (val validation = CommandValidator.validate(modelOutput)) {
            is ValidationResult.Valid -> validation.commands
            is ValidationResult.Invalid -> return CommandControllerResult.Failure.InvalidOutput(validation.reason)
        }
        if (commands.isEmpty()) return CommandControllerResult.NoAction

        val completed = ArrayList<CommandExecution>()
        var index = 0
        while (index < commands.size) {
            val command = commands[index]
            val saleGroup: List<Command.MakeSale>
            if (command is Command.MakeSale) {
                val grouped = ArrayList<Command.MakeSale>()
                var next = index
                while (next < commands.size) {
                    val candidate = commands[next] as? Command.MakeSale ?: break
                    if (candidate.customer != command.customer) break
                    grouped += candidate
                    next++
                }
                saleGroup = grouped
            } else {
                saleGroup = emptyList()
            }

            val result: RepoResult<Any?> = try {
                if (saleGroup.isNotEmpty()) {
                    repository.makeSale(
                        saleGroup.map { MakeSaleItem(it.product, it.quantity, it.unit) },
                        saleGroup.first().customer,
                    )
                } else {
                    execute(command)
                }
            } catch (e: Exception) {
                return CommandControllerResult.Failure.ExecutionFailed(
                    message = "Command '${command.name}' failed: ${userFacingError(e, "The action could not be completed.")}",
                    failedCommand = command.name,
                    error = RepoError.DATABASE_ERROR,
                    candidates = emptyList(),
                    completed = completed.toList(),
                )
            }
            when (result) {
                is RepoResult.Success -> completed += CommandExecution(command.name, result.data)
                is RepoResult.Failure -> return CommandControllerResult.Failure.ExecutionFailed(
                    message = result.message,
                    failedCommand = command.name,
                    error = result.error,
                    candidates = result.candidates,
                    completed = completed.toList(),
                )
            }
            index += if (saleGroup.isNotEmpty()) saleGroup.size else 1
        }
        return CommandControllerResult.Success(completed.toList())
    }

    private fun execute(command: Command): RepoResult<Any?> = when (command) {
        is Command.MakeSale -> repository.makeSale(command.product, command.quantity, command.unit, command.customer)
        is Command.AddProduct -> repository.addProduct(
            command.product, command.unit, command.sellPrice, command.costPrice, command.quantity,
        )
        is Command.CheckStock -> repository.checkStock(command.product)
        is Command.CheckBalance -> repository.checkBalance(command.customer)
        is Command.RecordPayment -> repository.recordPayment(command.customer, command.amount)
        is Command.AddStock -> repository.addStock(command.product, command.quantity, command.unit)
        is Command.SalesReport -> repository.salesReport(command.period)
    }

    // ------------------------------------------------------------------ logging

    private fun writeLog(
        command: String,
        outcome: SlmOutcome<SlmResult>,
        result: CommandControllerResult,
        controllerMs: Long,
    ) {
        val log = aiLog ?: return
        val slm = (outcome as? SlmOutcome.Success)?.value

        val executed: List<CommandExecution> = when (result) {
            is CommandControllerResult.Success -> result.executions
            is CommandControllerResult.Failure.ExecutionFailed -> result.completed
            else -> emptyList()
        }
        val intents = when (result) {
            is CommandControllerResult.Failure.ExecutionFailed ->
                (result.completed.map { it.commandName } + result.failedCommand).joinToString(",")
            else -> executed.joinToString(",") { it.commandName }
        }.takeIf { it.isNotEmpty() }

        val statusAndError: Pair<AiLogStatus, String?> = when (result) {
            is CommandControllerResult.Success -> AiLogStatus.SUCCESS to null
            is CommandControllerResult.NoAction ->
                AiLogStatus.VALIDATION_FAILED to "The model returned no supported action."
            is CommandControllerResult.Failure.ModelFailed -> AiLogStatus.PARSE_ERROR to result.message
            is CommandControllerResult.Failure.InvalidOutput -> AiLogStatus.PARSE_ERROR to result.message
            is CommandControllerResult.Failure.ExecutionFailed -> AiLogStatus.VALIDATION_FAILED to result.message
        }

        val transactionId = executed.firstNotNullOfOrNull { exec ->
            (exec.data as? SaleOutcome)?.let { sale -> sale.transaction.header.id }
        }

        log.record(
            AiLogEntry(
                rawCommand = command,
                status = statusAndError.first,
                modelName = modelName,
                modelOutput = slm?.text,
                parsedIntent = intents,
                errorMessage = statusAndError.second,
                inferenceLatencyMs = slm?.inferenceMs,
                totalLatencyMs = slm?.let { it.inferenceMs + controllerMs },
                transactionId = transactionId,
            ),
        )
    }
}

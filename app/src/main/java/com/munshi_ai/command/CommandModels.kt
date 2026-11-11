package com.munshi_ai.command

import com.munshi_ai.data.repository.Candidate
import com.munshi_ai.data.repository.RepoError

internal const val INTENT_MAKE_SALE = "make_sale"
internal const val INTENT_ADD_PRODUCT = "add_product"
internal const val INTENT_CHECK_STOCK = "check_stock"
internal const val INTENT_CHECK_BALANCE = "check_balance"
internal const val INTENT_RECORD_PAYMENT = "record_payment"
internal const val INTENT_ADD_STOCK = "add_stock"
internal const val INTENT_SALES_REPORT = "sales_report"

/** The only values the model may use for sales_report's "period". */
internal val REPORT_PERIODS = listOf("today", "yesterday", "this_week", "last_week", "this_month")

/** One command from the model's JSON array, after the format check. Only CommandValidator creates these. */
internal sealed class Command {
    abstract val name: String

    data class MakeSale(
        val product: String,
        val quantity: Double,
        val unit: String,
        val customer: String?,
    ) : Command() {
        override val name: String = INTENT_MAKE_SALE
    }

    data class AddProduct(
        val product: String,
        val unit: String,
        val sellPrice: Double,
        val costPrice: Double,
        val quantity: Double,
    ) : Command() {
        override val name: String = INTENT_ADD_PRODUCT
    }

    data class CheckStock(val product: String) : Command() {
        override val name: String = INTENT_CHECK_STOCK
    }

    data class CheckBalance(val customer: String) : Command() {
        override val name: String = INTENT_CHECK_BALANCE
    }

    data class RecordPayment(val customer: String, val amount: Double) : Command() {
        override val name: String = INTENT_RECORD_PAYMENT
    }

    data class AddStock(val product: String, val quantity: Double, val unit: String) : Command() {
        override val name: String = INTENT_ADD_STOCK
    }

    data class SalesReport(val period: String) : Command() {
        override val name: String = INTENT_SALES_REPORT
    }
}

/**
 * What one command did. [data] is the repository's own result object, for the UI to show:
 *   make_sale -> SaleOutcome, add_product -> ProductInfo, check_stock -> StockInfo, check_balance -> BalanceInfo,
 *   record_payment -> PaymentResult, add_stock -> StockAddResult, sales_report -> Report (SalesReport...).
 */
data class CommandExecution(
    val commandName: String,
    val data: Any?,
)

sealed class CommandControllerResult {

    data class Information(val title: String, val lines: List<String>) : CommandControllerResult()

    /** Every command in the model's output ran. */
    data class Success(val executions: List<CommandExecution>) : CommandControllerResult()

    /** The model returned [] : no supported action, or information was missing. Nothing ran. */
    object NoAction : CommandControllerResult()

    sealed class Failure : CommandControllerResult() {
        abstract val message: String

        /** The model could not run (not loaded, prompt too long...). */
        data class ModelFailed(override val message: String) : Failure()

        /** The model's output is not in the required format. Nothing ran. */
        data class InvalidOutput(override val message: String) : Failure()

        /**
         * The output was valid but a command could not be carried out (unknown product, unit mismatch...).
         * Commands before it already ran and are listed in [completed]; later ones were not run.
         * For ambiguous names [candidates] lists the possible matches.
         */
        data class ExecutionFailed(
            override val message: String,
            val failedCommand: String,
            val error: RepoError,
            val candidates: List<Candidate>,
            val completed: List<CommandExecution>,
        ) : Failure()
    }
}

/** Receives the controller's result for each command. Called on a background thread. */
fun interface CommandResultListener {
    fun onCommandResult(command: String, result: CommandControllerResult)
}

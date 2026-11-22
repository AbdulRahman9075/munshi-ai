package com.munshi_ai.data.repository

import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.data.db.Where
import com.munshi_ai.data.db.double
import com.munshi_ai.data.db.doubleOrNull
import com.munshi_ai.data.db.long
import com.munshi_ai.data.db.string
import com.munshi_ai.data.db.stringOrNull

/** Values allowed by the LedgerEntry.paymentMethod CHECK constraint. Anything else is stored as OTHER. */
private val ALLOWED_PAYMENT_METHODS = setOf("CASH", "EASYPAISA", "JAZZCASH", "BANK", "OTHER")

/**
 * Customer khata (credit ledger). Balance = sum of ledger entries: positive = customer owes the shop.
 *  - recordPayment -> PAYMENT intent
 *  - checkBalance  -> BALANCE_CHECK intent
 * Credit given at sale time is written by SalesRepository.recordCreditSale.
 */
class LedgerRepository internal constructor(
    private val db: MunshiDatabase,
    private val resolver: EntityResolver,
) {

    // ============================================================ AI intents

    /** PAYMENT: customer pays money against their khata. Paying more than owed leaves a negative (advance) balance. */
    fun recordPayment(request: PaymentRequest): RepoResult<PaymentResult> = guarded { doRecordPayment(request) }

    fun recordPaymentAt(request: PaymentRequest, timestamp: String) =
        guarded {
            doRecordPayment(request, timestamp)
        }
    /** BALANCE_CHECK: what a customer owes, with their last few ledger entries. */
    fun checkBalance(customer: CustomerRef): RepoResult<BalanceInfo> = guarded {
        when (val r = resolver.resolveCustomer(customer)) {
            is RepoResult.Success -> {
                val row = r.data
                val id = row.long("id")
                ok(
                    BalanceInfo(
                        customerId = id,
                        customerName = row.string("name"),
                        phone = row.stringOrNull("phone"),
                        balance = db.customerBalance(id),
                        creditLimit = row.doubleOrNull("creditLimit"),
                        recentEntries = getLedger(id, limit = 5),
                    ),
                )
            }
            is RepoResult.Failure -> r
        }
    }



    // ====================================================== manual / UI

    /** Ledger entries of one customer, newest first. */
    fun getLedger(customerId: Long, limit: Int = 50, offset: Int = 0): List<LedgerEntryInfo> =
        db.query(
            "LedgerEntry",
            Where.eq("customerId" to customerId),
            orderBy = "timestamp DESC, id DESC",
            limit = limit.coerceIn(1, 1000),
            offset = offset.coerceAtLeast(0),
        ).map { it.toLedgerEntry() }

    /**
     * Manual correction of a customer's balance. [amount] is signed: positive = customer owes more,
     * negative = customer owes less. A note explaining why is required.
     */
    fun addAdjustment(customerId: Long, amount: Double, note: String): RepoResult<Long> = guarded {
        val value = amount.round2()
        val reason = note.clean()
        when {
            !amount.isFinite() -> fail(RepoError.INVALID_INPUT, "Adjustment amount is not a valid number")
            value == 0.0 -> fail(RepoError.INVALID_INPUT, "Adjustment amount cannot be zero")
            reason == null -> fail(RepoError.INVALID_INPUT, "A note explaining the adjustment is required")
            !db.exists("Customer", Where.id(customerId)) -> fail(RepoError.NOT_FOUND, "Customer $customerId not found")
            else -> ok(
                db.insert(
                    "LedgerEntry",
                    mapOf(
                        "customerId" to customerId,
                        "entryType" to "ADJUSTMENT",
                        "amount" to value,
                        "note" to reason,
                        "source" to InputSource.MANUAL.name,
                    ),
                ),
            )
        }
    }

    /** Customers with their balances, biggest debt first. */
    fun listBalances(onlyOwing: Boolean = true, limit: Int? = null): List<CustomerBalanceRow> {
        val sql = "SELECT customerId, name, phone, creditLimit, balance FROM v_CustomerBalance" +
            (if (onlyOwing) " WHERE balance > 0" else "") +
            " ORDER BY balance DESC" +
            (if (limit != null) " LIMIT ${limit.coerceIn(1, 10_000)}" else "")
        return db.rawQuery(sql).map {
            CustomerBalanceRow(
                customerId = it.long("customerId"),
                name = it.string("name"),
                phone = it.stringOrNull("phone"),
                creditLimit = it.doubleOrNull("creditLimit"),
                balance = it.double("balance"),
            )
        }
    }

    /** Total money customers owe the shop. */
    fun totalOutstanding(): Double =
        db.rawQueryOne("SELECT COALESCE(ROUND(SUM(balance), 2), 0) AS t FROM v_CustomerBalance WHERE balance > 0")
            ?.double("t") ?: 0.0

    /** Sum of every customer's balance: money owed to the shop minus advances paid by customers. */
    fun netBalance(): Double =
        db.rawQueryOne("SELECT COALESCE(ROUND(SUM(balance), 2), 0) AS t FROM v_CustomerBalance")
            ?.double("t") ?: 0.0

    // ------------------------------------------------------------ internals

    private fun doRecordPayment(req: PaymentRequest,
                                timestamp: String? = null): RepoResult<PaymentResult> {
        // NaN/Infinity would be stored as NULL and violate NOT NULL, so reject them up front.
        if (!req.amount.isFinite()) return fail(RepoError.INVALID_INPUT, "Payment amount is not a valid number")
        val amount = req.amount.round2()
        if (amount <= 0.0) return fail(RepoError.INVALID_INPUT, "Payment amount must be greater than zero")

        val customer = when (val r = resolver.resolveCustomer(req.customer)) {
            is RepoResult.Success -> r.data
            is RepoResult.Failure -> return r
        }
        val customerId = customer.long("id")
        val previous = db.customerBalance(customerId)

        // A payment method the CHECK constraint does not know would crash the insert.
        val method = req.method.name.takeIf { it in ALLOWED_PAYMENT_METHODS } ?: "OTHER"

        val entryId = db.transaction {
//            val id = db.insert(
//                "LedgerEntry",
//                mapOf(
//                    "customerId" to customerId,
//                    "entryType" to "PAYMENT",
//                    "amount" to -amount,
//                    "paymentMethod" to method,
//                    "note" to req.notes.clean(),
//                    "source" to req.source.name,
//                ),
//            )

            val id = db.insert(
                "LedgerEntry",
                linkedMapOf<String, Any?>(
                    "customerId" to customerId,
                    "entryType" to "PAYMENT",
                    "amount" to -amount,
                    "paymentMethod" to method,
                    "note" to req.notes.clean(),
                    "source" to req.source.name,
                ).apply {
                    timestamp?.let { put("timestamp", it) }
                },
            )

            var remaining = amount

            // ROUND() so a sale whose amountPaid is 1e-14 short of totalAmount is not treated as open.
            val outstandingSales = db.rawQuery(
                """
                SELECT id, totalAmount, amountPaid
                FROM StoreTransaction
                WHERE customerId = ?
                  AND type = 'SALE'
                  AND ROUND(totalAmount - amountPaid, 2) > 0
                ORDER BY timestamp ASC, id ASC
                """.trimIndent(),
                listOf(customerId),
            )

            for (sale in outstandingSales) {
                if (remaining <= 0.0) break

                val transactionId = sale.long("id")
                val outstanding = (sale.double("totalAmount") - sale.double("amountPaid")).round2()
                val allocated = minOf(remaining, outstanding).round2()
                if (allocated <= 0.0) continue

                db.insert(
                    "LedgerPaymentAllocation",
                    mapOf(
                        "paymentEntryId" to id,
                        "transactionId" to transactionId,
                        "amount" to allocated,
                    ),
                )
                remaining = (remaining - allocated).round2()
            }

            id
        }
        return ok(
            PaymentResult(
                entryId = entryId,
                customerId = customerId,
                customerName = customer.string("name"),
                amountPaid = amount,
                previousBalance = previous,
                newBalance = db.customerBalance(customerId),
            ),
        )
    }
}

package com.munshi_ai.data.repository

import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.data.db.Row
import com.munshi_ai.data.db.double
import com.munshi_ai.data.db.doubleOrNull
import com.munshi_ai.data.db.long

/**
 * Sales and transaction history.
 *  - recordSale       -> SALE intent        (paid in full)
 *  - recordCreditSale -> CREDIT_SALE intent (customer takes goods on khata, fully or partly unpaid)
 *
 * One sale writes, inside a single database transaction: the StoreTransaction, its TransactionItems,
 * one SALE InventoryMovement per item (stock goes down) and, if money is owed, a CREDIT LedgerEntry.
 * Everything is validated before anything is written, so a failed sale leaves no trace.
 */
class SalesRepository internal constructor(
    private val db: MunshiDatabase,
    private val resolver: EntityResolver,
) {

    // ============================================================ AI intents

    /**
     * SALE: items sold and paid in full. A customer may be named (for history); [SaleRequest.amountPaid] is ignored.
     */
    fun recordSale(request: SaleRequest): RepoResult<SaleOutcome> = guarded { processSale(request, credit = false) }

    /**
     * CREDIT_SALE: items given on khata. Needs a customer. [SaleRequest.amountPaid] is the part paid now
     * (default 0) and must be less than the total. Checks the customer's credit limit unless
     * [SaleRequest.overrideCreditLimit] is true.
     */
    fun recordCreditSale(request: SaleRequest): RepoResult<SaleOutcome> = guarded { processSale(request, credit = true) }

    fun recordSaleAt(request: SaleRequest, timestamp: String) =
        guarded {
            processSale(request, credit = false, timestamp = timestamp)
        }

    fun recordCreditSaleAt(request: SaleRequest, timestamp: String) =
        guarded {
            processSale(request, credit = true, timestamp = timestamp)
        }
    // ====================================================== manual / UI

    fun getTransactionDetail(id: Long): RepoResult<TransactionDetail> = guarded {
        val detail = db.loadTransaction(id)
        if (detail == null) fail(RepoError.NOT_FOUND, "Transaction $id not found") else ok(detail)
    }

    /** Everything a receipt needs: shop name, currency symbol, and the transaction. */
    fun getReceipt(transactionId: Long): RepoResult<Receipt> = guarded {
        val detail = db.loadTransaction(transactionId)
        if (detail == null) {
            fail(RepoError.NOT_FOUND, "Transaction $transactionId not found")
        } else {
            ok(
                Receipt(
                    shopName = db.setting("shopName") ?: "",
                    currencySymbol = db.setting("currencySymbol") ?: "Rs",
                    detail = detail,
                ),
            )
        }
    }

    /** Transaction history (headers only), newest first. Dates are local 'yyyy-MM-dd'. */
    fun listTransactions(filter: TransactionFilter = TransactionFilter()): List<TransactionHeader> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<Any?>()

        val from = filter.fromDate
        if (from != null) {
            require(db.normalizeDate(from) != null) { "Invalid fromDate '$from', expected yyyy-MM-dd" }
            clauses += "date(t.timestamp, 'localtime') >= ?"
            args += from
        }
        val to = filter.toDate
        if (to != null) {
            require(db.normalizeDate(to) != null) { "Invalid toDate '$to', expected yyyy-MM-dd" }
            clauses += "date(t.timestamp, 'localtime') <= ?"
            args += to
        }
        val customerId = filter.customerId
        if (customerId != null) {
            clauses += "t.customerId = ?"
            args += customerId
        }
        val type = filter.type
        if (type != null) {
            clauses += "t.type = ?"
            args += type
        }
        if (filter.onlyUnpaid) clauses += "t.type = 'SALE' AND t.amountPaid < t.totalAmount"

        val sql = "SELECT t.*, c.name AS customerName FROM v_StoreTransaction t " +
            "LEFT JOIN Customer c ON c.id = t.customerId" +
            (if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ")) +
            " ORDER BY t.timestamp DESC, t.id DESC LIMIT ? OFFSET ?"
        args += filter.limit
        args += filter.offset
        return db.rawQuery(sql, args).map { it.toTransactionHeader() }
    }

    // ------------------------------------------------------------ internals

    private class ResolvedLine(
        val productId: Long,
        val unitCost: Double,
        val quantity: Double,
        val unitPrice: Double,
        val lineTotal: Double,
    )

    private fun processSale(req: SaleRequest, credit: Boolean,
                            timestamp: String? = null): RepoResult<SaleOutcome> {
        // ---- 1. validate and resolve everything BEFORE writing anything
        if (req.items.isEmpty()) return fail(RepoError.INVALID_INPUT, "A sale needs at least one item")
        if (req.discount < 0.0) return fail(RepoError.INVALID_INPUT, "Discount cannot be negative")

        val lines = ArrayList<ResolvedLine>()
        for ((index, item) in req.items.withIndex()) {
            if (item.quantity <= 0.0) {
                return fail(RepoError.INVALID_INPUT, "Item ${index + 1}: quantity must be greater than zero")
            }
            val priceOverride = item.unitPrice
            if (priceOverride != null && priceOverride < 0.0) {
                return fail(RepoError.INVALID_INPUT, "Item ${index + 1}: price cannot be negative")
            }
            val product = when (val r = resolver.resolveProduct(item.product)) {
                is RepoResult.Success -> r.data
                is RepoResult.Failure -> return r
            }
            val unitPrice = (priceOverride ?: product.double("sellingPrice")).round2()
            lines += ResolvedLine(
                productId = product.long("id"),
                unitCost = product.double("costPrice"),
                quantity = item.quantity,
                unitPrice = unitPrice,
                lineTotal = (item.quantity * unitPrice).round2(),
            )
        }

        val subtotal = lines.sumOf { it.lineTotal }.round2()
        val discount = req.discount.round2()
        if (discount > subtotal) {
            return fail(RepoError.INVALID_INPUT, "Discount (${discount.fmt()}) is more than the sale amount (${subtotal.fmt()})")
        }
        val total = (subtotal - discount).round2()

        // ---- 2. customer
        var customerRow: Row? = null
        var newCustomerName: String? = null
        val customerRef = req.customer
        if (customerRef != null && (customerRef.id != null || customerRef.name.clean() != null)) {
            when (val r = resolver.resolveCustomer(customerRef)) {
                is RepoResult.Success -> customerRow = r.data
                is RepoResult.Failure -> {
                    val canCreate = r.error == RepoError.CUSTOMER_NOT_FOUND &&
                        req.createCustomerIfMissing &&
                        customerRef.id == null
                    if (canCreate) newCustomerName = customerRef.name.clean() else return r
                }
            }
        }
        val existingCustomer: Row? = customerRow
        val customerToCreate: String? = newCustomerName
        if (credit && existingCustomer == null && customerToCreate == null) {
            return fail(RepoError.INVALID_INPUT, "A credit sale needs a customer")
        }

        // ---- 3. payment and credit limit
        val amountPaid = if (credit) (req.amountPaid ?: 0.0).round2() else total
        if (credit) {
            if (amountPaid < 0.0) return fail(RepoError.INVALID_INPUT, "Amount paid cannot be negative")
            if (amountPaid >= total) {
                return fail(
                    RepoError.INVALID_INPUT,
                    "Amount paid (${amountPaid.fmt()}) covers the whole sale (${total.fmt()}); record it as a normal sale",
                )
            }
        }
        val dueNow = (total - amountPaid).round2()
        if (dueNow > 0.0 && existingCustomer != null && !req.overrideCreditLimit) {
            val limit = existingCustomer.doubleOrNull("creditLimit")
            if (limit != null) {
                val newBalance = db.customerBalance(existingCustomer.long("id")) + dueNow
                if (newBalance > limit) {
                    return fail(
                        RepoError.CREDIT_LIMIT_EXCEEDED,
                        "Credit limit exceeded: balance would be ${newBalance.fmt()} but the limit is ${limit.fmt()}",
                    )
                }
            }
        }

        // ---- 4. write everything atomically
        val transactionId = db.transaction {
            val customerId: Long? = existingCustomer?.long("id")
                ?: customerToCreate?.let { db.insert("Customer", mapOf("name" to it)) }

//            val txnId = db.insert(
//                "StoreTransaction",
//                mapOf(
//                    "type" to "SALE",
//                    "customerId" to customerId,
//                    "discount" to discount,
//                    "totalAmount" to total,
//                    "amountPaid" to amountPaid,
//                    "source" to req.source.name,
//                    "notes" to req.notes.clean(),
//                ),
//            )
            val txnId = db.insert(
                "StoreTransaction",
                linkedMapOf<String, Any?>(
                    "type" to "SALE",
                    "customerId" to customerId,
                    "discount" to discount,
                    "totalAmount" to total,
                    "amountPaid" to amountPaid,
                    "source" to req.source.name,
                    "notes" to req.notes.clean(),
                ).apply {
                    timestamp?.let { put("timestamp", it) }
                },
            )
            db.updateById("StoreTransaction", txnId, mapOf("receiptNo" to receiptNumber(txnId)))

            for (line in lines) {
                db.insert(
                    "TransactionItem",
                    mapOf(
                        "transactionId" to txnId,
                        "productId" to line.productId,
                        "quantity" to line.quantity,
                        "unitPrice" to line.unitPrice,
                        "unitCost" to line.unitCost,
                    ),
                )

            }


            txnId
        }

        // ---- 5. build the result
        val detail = db.loadTransaction(transactionId)
            ?: return fail(RepoError.DATABASE_ERROR, "Sale was saved but could not be read back")
        val customerBalance = detail.header.customerId?.let { db.customerBalance(it) }
        val warnings = db.stockWarnings(lines.map { it.productId })
        return ok(SaleOutcome(detail, customerBalance, warnings))
    }

    private fun receiptNumber(transactionId: Long): String = "R-" + transactionId.toString().padStart(6, '0')
}

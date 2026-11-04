package com.munshi_ai.data.repository

import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.data.db.double
import com.munshi_ai.data.db.long
import com.munshi_ai.data.db.stringOrNull

/** Stock received between two dates. [value] uses each product's current cost price (stock receipts do not store a price). */
data class PurchaseSummary(
    val entries: Long,
    val unitsReceived: Double,
    val value: Double,
)

/** What the stock on the shelves is worth. Products with negative stock count as zero. */
data class InventoryValuation(
    val activeProducts: Long,
    val unitsInStock: Double,
    val costValue: Double,
    val retailValue: Double,
) {
    val potentialMargin: Double get() = (retailValue - costValue).round2()
}

/** A ledger entry plus the receipt number of the sale it belongs to (if any). */
data class LedgerLine(
    val entry: LedgerEntryInfo,
    val receiptNo: String?,
)

/**
 * Read-only aggregates and searches used by the dashboard, reports and ledger screens.
 * It only reads existing tables; it never writes and adds nothing to the schema.
 * All functions are blocking: call them off the main thread.
 */
class SummaryRepository internal constructor(private val db: MunshiDatabase) {

    /** Stock purchases (InventoryMovement type PURCHASE) between two local dates, inclusive. */
    fun purchaseSummary(fromDate: String, toDate: String): PurchaseSummary {
        val row = db.rawQueryOne(
            "SELECT COUNT(*) AS n, " +
                "COALESCE(SUM(m.quantity), 0) AS units, " +
                "COALESCE(ROUND(SUM(m.quantity * p.costPrice), 2), 0) AS total " +
                "FROM InventoryMovement m JOIN Product p ON p.id = m.productId " +
                "WHERE m.movementType = 'PURCHASE' AND date(m.timestamp, 'localtime') BETWEEN ? AND ?",
            listOf(fromDate, toDate),
        ) ?: return PurchaseSummary(0, 0.0, 0.0)
        return PurchaseSummary(
            entries = row.long("n"),
            unitsReceived = row.double("units").round3(),
            value = row.double("total"),
        )
    }

    fun inventoryValuation(): InventoryValuation {
        val row = db.rawQueryOne(
            "SELECT COUNT(*) AS n, " +
                "COALESCE(SUM(MAX(stockQuantity, 0)), 0) AS units, " +
                "COALESCE(ROUND(SUM(MAX(stockQuantity, 0) * costPrice), 2), 0) AS costValue, " +
                "COALESCE(ROUND(SUM(MAX(stockQuantity, 0) * sellingPrice), 2), 0) AS retailValue " +
                "FROM Product WHERE isActive = 1",
        ) ?: return InventoryValuation(0, 0.0, 0.0, 0.0)
        return InventoryValuation(
            activeProducts = row.long("n"),
            unitsInStock = row.double("units").round3(),
            costValue = row.double("costValue"),
            retailValue = row.double("retailValue"),
        )
    }

    /**
     * Ledger of one customer, newest first. [search] matches note, entry type, payment method,
     * receipt number and date. [entryType] is CREDIT, PAYMENT or ADJUSTMENT (null = all).
     */
    fun ledgerLines(
        customerId: Long,
        search: String? = null,
        entryType: String? = null,
        limit: Int = 30,
        offset: Int = 0,
    ): List<LedgerLine> {
        val clauses = mutableListOf("l.customerId = ?")
        val args = mutableListOf<Any?>(customerId)
        if (entryType != null) {
            clauses += "l.entryType = ?"
            args += entryType
        }
        val term = search.clean()
        if (term != null) {
            val pattern = likePattern(term)
            clauses += "(l.note LIKE ? ESCAPE '\\' OR l.entryType LIKE ? ESCAPE '\\' OR " +
                "l.paymentMethod LIKE ? ESCAPE '\\' OR t.receiptNo LIKE ? ESCAPE '\\' OR " +
                "date(l.timestamp, 'localtime') LIKE ? ESCAPE '\\')"
            repeat(5) { args += pattern }
        }
        args += limit
        args += offset
        val sql = "SELECT l.*, t.receiptNo AS receiptNo FROM LedgerEntry l " +
            "LEFT JOIN StoreTransaction t ON t.id = l.transactionId " +
            "WHERE " + clauses.joinToString(" AND ") +
            " ORDER BY l.timestamp DESC, l.id DESC LIMIT ? OFFSET ?"
        return db.rawQuery(sql, args).map { LedgerLine(it.toLedgerEntry(), it.stringOrNull("receiptNo")) }
    }
}

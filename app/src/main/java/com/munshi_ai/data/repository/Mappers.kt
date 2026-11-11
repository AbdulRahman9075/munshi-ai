package com.munshi_ai.data.repository

import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.data.db.Row
import com.munshi_ai.data.db.Where
import com.munshi_ai.data.db.bool
import com.munshi_ai.data.db.double
import com.munshi_ai.data.db.doubleOrNull
import com.munshi_ai.data.db.long
import com.munshi_ai.data.db.longOrNull
import com.munshi_ai.data.db.string
import com.munshi_ai.data.db.stringOrNull

// =====================================================================
// Row -> model mappers
// =====================================================================

internal fun Row.toStockInfo() = StockInfo(
    productId = long("id"),
    name = string("name"),
    unit = string("unit"),
    stockQuantity = double("stockQuantity").round3(),
    lowStockThreshold = double("lowStockThreshold"),
    sellingPrice = double("sellingPrice"),
    isLow = double("stockQuantity") <= double("lowStockThreshold"),
)

internal fun Row.toProductInfo(aliases: List<String> = emptyList()) = ProductInfo(
    id = long("id"),
    name = string("name"),
    nameUrdu = stringOrNull("nameUrdu"),
    categoryId = longOrNull("categoryId"),
    categoryName = this["categoryName"] as String?,
    unit = string("unit"),
    sellingPrice = double("sellingPrice"),
    costPrice = double("costPrice"),
    stockQuantity = double("stockQuantity").round3(),
    lowStockThreshold = double("lowStockThreshold"),
    isActive = bool("isActive"),
    isLowStock = double("stockQuantity") <= double("lowStockThreshold"),
    aliases = aliases,
)

internal fun Row.toCustomerInfo(aliases: List<String> = emptyList()) = CustomerInfo(
    id = long("id"),
    name = string("name"),
    nameUrdu = stringOrNull("nameUrdu"),
    phone = stringOrNull("phone"),
    address = stringOrNull("address"),
    creditLimit = doubleOrNull("creditLimit"),
    isActive = bool("isActive"),
    balance = ((this["balance"] as Number?)?.toDouble() ?: 0.0).round2(),
    aliases = aliases,
)

internal fun Row.toLedgerEntry() = LedgerEntryInfo(
    id = long("id"),
    entryType = string("entryType"),
    amount = double("amount"),
    transactionId = longOrNull("transactionId"),
    paymentMethod = stringOrNull("paymentMethod"),
    note = stringOrNull("note"),
    source = string("source"),
    timestamp = string("timestamp"),
)

internal fun Row.toMovement() = MovementInfo(
    id = long("id"),
    productId = long("productId"),
    productName = string("productName"),
    unit = string("unit"),
    movementType = string("movementType"),
    quantity = double("quantity"),
    referenceTransactionId = longOrNull("referenceTransactionId"),
    note = stringOrNull("note"),
    timestamp = string("timestamp"),
)

/** Expects a row from v_StoreTransaction (has subtotal and paymentStatus) plus an optional customerName. */
internal fun Row.toTransactionHeader(): TransactionHeader {
    val total = double("totalAmount")
    val paid = double("amountPaid")
    return TransactionHeader(
        id = long("id"),
        receiptNo = stringOrNull("receiptNo"),
        type = string("type"),
        customerId = longOrNull("customerId"),
        customerName = this["customerName"] as String?,
        subtotal = double("subtotal"),
        discount = double("discount"),
        totalAmount = total,
        amountPaid = paid,
        balanceDue = (total - paid - ((this["refundedDebt"] as? Number)?.toDouble() ?: 0.0)).round2().coerceAtLeast(0.0),
        paymentStatus = string("paymentStatus"),
        source = string("source"),
        notes = stringOrNull("notes"),
        timestamp = string("timestamp"),
    )
}

internal fun Row.toTransactionLine() = TransactionLine(
    productId = long("productId"),
    productName = string("productName"),
    unit = string("unit"),
    quantity = double("quantity"),
    unitPrice = double("unitPrice"),
    unitCost = double("unitCost"),
    lineTotal = double("lineTotal"),
)

// =====================================================================
// Shared queries
// =====================================================================

/** Khata balance of one customer: +ve = customer owes the shop. */
internal fun MunshiDatabase.customerBalance(customerId: Long): Double =
    rawQueryOne(
        "SELECT COALESCE(ROUND(SUM(amount), 2), 0) AS b FROM LedgerEntry WHERE customerId = ?",
        listOf(customerId),
    )?.double("b") ?: 0.0

/** Products (from the given ids) that are now at/below their low-stock threshold or negative. */
internal fun MunshiDatabase.stockWarnings(productIds: Collection<Long>): List<StockWarning> {
    val ids = productIds.distinct()
    if (ids.isEmpty()) return emptyList()
    val sql = "SELECT id, name, unit, stockQuantity, lowStockThreshold FROM Product " +
        "WHERE id IN (${ids.joinToString(", ") { "?" }}) AND stockQuantity <= lowStockThreshold ORDER BY name"
    return rawQuery(sql, ids).map {
        StockWarning(
            productId = it.long("id"),
            productName = it.string("name"),
            unit = it.string("unit"),
            stockQuantity = it.double("stockQuantity").round3(),
            lowStockThreshold = it.double("lowStockThreshold"),
            isNegative = it.double("stockQuantity") < 0.0,
        )
    }
}

/** Loads a transaction header + lines, or null if the id does not exist. */
internal fun MunshiDatabase.loadTransaction(id: Long): TransactionDetail? {
    val header = rawQueryOne(
        "SELECT t.*, c.name AS customerName FROM v_StoreTransaction t " +
            "LEFT JOIN Customer c ON c.id = t.customerId WHERE t.id = ?",
        listOf(id),
    ) ?: return null
    val lines = rawQuery(
        "SELECT i.productId AS productId, p.name AS productName, p.unit AS unit, i.quantity AS quantity, " +
            "i.unitPrice AS unitPrice, i.unitCost AS unitCost, ROUND(i.quantity * i.unitPrice, 2) AS lineTotal " +
            "FROM TransactionItem i JOIN Product p ON p.id = i.productId " +
            "WHERE i.transactionId = ? ORDER BY i.id",
        listOf(id),
    )
    return TransactionDetail(header.toTransactionHeader(), lines.map { it.toTransactionLine() })
}

/** Today's date in the phone's local time, 'yyyy-MM-dd'. */
internal fun MunshiDatabase.today(): String =
    rawQueryOne("SELECT date('now', 'localtime') AS d")!!.string("d")

/** Returns the date normalised to 'yyyy-MM-dd', or null if it is not a valid date. */
internal fun MunshiDatabase.normalizeDate(date: String): String? =
    rawQueryOne("SELECT date(?) AS d", listOf(date.trim()))?.get("d") as String?

internal fun MunshiDatabase.setting(key: String): String? =
    queryOne("AppSetting", Where.eq("key" to key))?.string("value")

package com.munshi_ai.analytics

import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.data.db.double
import com.munshi_ai.data.db.long
import com.munshi_ai.data.db.longOrNull
import com.munshi_ai.data.db.string
import com.munshi_ai.data.db.stringOrNull

/** Thrown inside the analytics package and turned into [AnalyticsResult.Failure] by [AnalyticsService]. */
internal class AnalyticsException(val error: AnalyticsError, message: String) : Exception(message)

internal class ProductInfo(
    val id: Long,
    val name: String,
    val unit: String,
    val categoryId: Long?,
    val categoryName: String?,
    val sellingPrice: Double,
    val costPrice: Double,
    val stock: Double,
    val minStock: Double,
    val isActive: Boolean,
    /** Epoch day the product record was created (local date). */
    val createdDay: Long?,
) {
    fun stockStatus(): StockStatus = when {
        !isActive -> StockStatus.NOT_STOCKED
        stock <= 0.0 -> StockStatus.OUT_OF_STOCK
        stock <= minStock -> StockStatus.LOW_STOCK
        else -> StockStatus.IN_STOCK
    }
}

/**
 * Daily sales per product, zero-filled. Every array covers [startDay]..[today] inclusive, so index
 * `size - 1` is today (an incomplete day) and `size - 2` is yesterday, the last complete day.
 * Quantity, revenue and profit are net of returns. [discount] is the header discount per day (shop level).
 */
internal class History(
    val today: Long,
    val startDay: Long,
    val qty: Map<Long, DoubleArray>,
    val revenue: Map<Long, DoubleArray>,
    val profit: Map<Long, DoubleArray>,
    val discount: DoubleArray,
) {
    val size: Int get() = discount.size

    /** Index of yesterday, the last complete day. */
    val lastComplete: Int get() = size - 2

    fun dayOf(index: Int): Long = startDay + index

    fun qtyOf(id: Long): DoubleArray = qty[id] ?: DoubleArray(size)
    fun revenueOf(id: Long): DoubleArray = revenue[id] ?: DoubleArray(size)
    fun profitOf(id: Long): DoubleArray = profit[id] ?: DoubleArray(size)

    private fun firstSale(id: Long): Int {
        val q = qty[id] ?: return -1
        val r = revenue[id]
        for (i in q.indices) if (q[i] != 0.0 || (r != null && r[i] != 0.0)) return i
        return -1
    }

    /**
     * First index at which the product's history counts: the earlier of its creation day and its first sale
     * (clamped into the loaded range). Days before that are not "zero demand", the product did not exist yet.
     */
    fun startIndex(p: ProductInfo): Int {
        val created = p.createdDay?.let { (it - startDay).coerceIn(0L, (size - 1).toLong()).toInt() }
        val sale = firstSale(p.id)
        return when {
            created != null && sale >= 0 -> minOf(created, sale)
            created != null -> created
            sale >= 0 -> sale
            else -> size - 1
        }
    }

    /** First index with any sale in the whole shop, or -1. */
    fun shopStartIndex(): Int {
        var best = -1
        for (id in qty.keys) {
            val s = firstSale(id)
            if (s >= 0 && (best < 0 || s < best)) best = s
        }
        return best
    }
}

/** A sales basket: the set of distinct product ids bought together. */
internal class Basket(val items: Set<Long>)

/** All database reads used by analytics. Blocking: call from a background thread. */
internal class AnalyticsDataSource(private val db: MunshiDatabase) {

    fun today(): Long {
        val row = db.rawQueryOne("SELECT date('now', 'localtime') AS d")
            ?: throw AnalyticsException(AnalyticsError.DATABASE_ERROR, "Could not read the current date")
        return DateUtil.toEpochDay(row.string("d"))
            ?: throw AnalyticsException(AnalyticsError.DATABASE_ERROR, "Unexpected date format from database")
    }

    fun loadProducts(): List<ProductInfo> =
        db.rawQuery(
            """
            SELECT p.id AS id, p.name AS name, p.unit AS unit, p.categoryId AS categoryId, c.name AS categoryName,
                   p.sellingPrice AS sellingPrice, p.costPrice AS costPrice, p.stockQuantity AS stockQuantity,
                   p.lowStockThreshold AS lowStockThreshold, p.isActive AS isActive,
                   date(p.createdAt, 'localtime') AS createdDay
            FROM Product p LEFT JOIN Category c ON c.id = p.categoryId
            ORDER BY p.name
            """.trimIndent(),
        ).map {
            ProductInfo(
                id = it.long("id"),
                name = it.string("name"),
                unit = it.string("unit"),
                categoryId = it.longOrNull("categoryId"),
                categoryName = it.stringOrNull("categoryName"),
                sellingPrice = it.double("sellingPrice"),
                costPrice = it.double("costPrice"),
                stock = it.double("stockQuantity"),
                minStock = it.double("lowStockThreshold"),
                isActive = it.long("isActive") != 0L,
                createdDay = it.stringOrNull("createdDay")?.let { d -> DateUtil.toEpochDay(d) },
            )
        }

    fun categoryName(categoryId: Long): String? =
        db.rawQueryOne("SELECT name FROM Category WHERE id = ?", listOf(categoryId))?.string("name")

    /** Loads [historyDays] days ending today (so arrays have exactly [historyDays] entries). */
    fun loadHistory(historyDays: Int = HISTORY_DAYS): History {
        val today = today()
        val startDay = today - (historyDays - 1)
        val from = DateUtil.format(startDay)
        val to = DateUtil.format(today)

        val qty = HashMap<Long, DoubleArray>()
        val revenue = HashMap<Long, DoubleArray>()
        val profit = HashMap<Long, DoubleArray>()

        val lines = db.rawQuery(
            """
            SELECT date(t.timestamp, 'localtime') AS day, i.productId AS productId,
                   SUM(CASE t.type WHEN 'SALE' THEN i.quantity WHEN 'RETURN' THEN -i.quantity ELSE 0 END) AS qty,
                   SUM(CASE t.type WHEN 'SALE' THEN i.quantity * i.unitPrice
                                   WHEN 'RETURN' THEN -i.quantity * i.unitPrice ELSE 0 END) AS revenue,
                   SUM(CASE t.type WHEN 'SALE' THEN i.quantity * (i.unitPrice - i.unitCost)
                                   WHEN 'RETURN' THEN -i.quantity * (i.unitPrice - i.unitCost) ELSE 0 END) AS profit
            FROM TransactionItem i
            JOIN StoreTransaction t ON t.id = i.transactionId
            WHERE t.type IN ('SALE', 'RETURN') AND date(t.timestamp, 'localtime') BETWEEN ? AND ?
            GROUP BY date(t.timestamp, 'localtime'), i.productId
            """.trimIndent(),
            listOf(from, to),
        )
        for (row in lines) {
            val day = DateUtil.toEpochDay(row.string("day")) ?: continue
            val index = (day - startDay).toInt()
            if (index < 0 || index >= historyDays) continue
            val id = row.long("productId")
            qty.getOrPut(id) { DoubleArray(historyDays) }[index] = row.double("qty")
            revenue.getOrPut(id) { DoubleArray(historyDays) }[index] = row.double("revenue")
            profit.getOrPut(id) { DoubleArray(historyDays) }[index] = row.double("profit")
        }

        val discount = DoubleArray(historyDays)
        val discounts = db.rawQuery(
            """
            SELECT date(timestamp, 'localtime') AS day,
                   SUM(CASE type WHEN 'SALE' THEN discount WHEN 'RETURN' THEN -discount ELSE 0 END) AS d
            FROM StoreTransaction
            WHERE type IN ('SALE', 'RETURN') AND date(timestamp, 'localtime') BETWEEN ? AND ?
            GROUP BY date(timestamp, 'localtime')
            """.trimIndent(),
            listOf(from, to),
        )
        for (row in discounts) {
            val day = DateUtil.toEpochDay(row.string("day")) ?: continue
            val index = (day - startDay).toInt()
            if (index in 0 until historyDays) discount[index] = row.double("d")
        }
        return History(today, startDay, qty, revenue, profit, discount)
    }

    /**
     * Sales baskets of the last [days] days. When [mergeSameCustomerSameDay] is true, single-item sales by the
     * same named customer on the same day are combined into one basket (a shopkeeper often rings items up separately).
     */
    fun loadBaskets(today: Long, days: Int, mergeSameCustomerSameDay: Boolean): List<Basket> {
        val from = DateUtil.format(today - days)
        val rows = db.rawQuery(
            """
            SELECT t.id AS tid, t.customerId AS customerId, date(t.timestamp, 'localtime') AS day, i.productId AS productId
            FROM StoreTransaction t
            JOIN TransactionItem i ON i.transactionId = t.id
            WHERE t.type = 'SALE' AND date(t.timestamp, 'localtime') >= ?
            GROUP BY t.id, i.productId
            ORDER BY t.id
            """.trimIndent(),
            listOf(from),
        )
        class Raw(val customerId: Long?, val day: String, val items: MutableSet<Long> = LinkedHashSet())

        val byTransaction = LinkedHashMap<Long, Raw>()
        for (row in rows) {
            val raw = byTransaction.getOrPut(row.long("tid")) { Raw(row.longOrNull("customerId"), row.string("day")) }
            raw.items += row.long("productId")
        }

        val baskets = ArrayList<Basket>()
        val merged = LinkedHashMap<String, MutableSet<Long>>()
        for (raw in byTransaction.values) {
            val canMerge = mergeSameCustomerSameDay && raw.customerId != null && raw.items.size == 1
            if (canMerge) {
                merged.getOrPut("${raw.customerId}|${raw.day}") { LinkedHashSet() } += raw.items
            } else {
                baskets += Basket(raw.items)
            }
        }
        for (items in merged.values) baskets += Basket(items)
        return baskets
    }

    companion object {
        /** 366 days: one year of complete days plus today. */
        const val HISTORY_DAYS = 366
    }
}

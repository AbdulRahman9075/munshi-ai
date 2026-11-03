package com.munshi_ai.data.repository

import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.data.db.Where
import com.munshi_ai.data.db.double
import com.munshi_ai.data.db.long
import com.munshi_ai.data.db.string
import com.munshi_ai.data.db.stringOrNull

/**
 * Reports.
 *  - getReport -> REPORT intent
 * The other functions feed dashboards and screens directly. Dates are local 'yyyy-MM-dd'.
 *
 * Crash fixes vs. the previous version:
 *  - no more `rawQueryOne(...)!!` (a null row crashed the dashboard/report screens)
 *  - LIMIT values are coerced Ints written into the SQL instead of bound as text parameters
 *  - weekStart()/monthStart() no longer read a NULL date as a non-null string
 */
class ReportRepository internal constructor(
    private val db: MunshiDatabase,
    private val ledger: LedgerRepository,
) {

    // ============================================================ AI intent

    /** REPORT: daily / weekly sales, top products, customer balances or low stock. */
    fun getReport(request: ReportRequest): RepoResult<Report> = guarded { doReport(request) }

    // ====================================================== manual / UI

    /** Sales totals between two local dates, inclusive. */
    fun salesSummary(fromDate: String, toDate: String): SalesSummary {
        val totals = db.rawQueryOne(
            "SELECT COUNT(*) AS n, " +
                    "COALESCE(ROUND(SUM(totalAmount), 2), 0) AS totalSales, " +
                    "COALESCE(ROUND(SUM(totalAmount - amountPaid), 2), 0) AS creditGiven, " +
                    "COALESCE(ROUND(SUM(discount), 2), 0) AS totalDiscount " +
                    "FROM StoreTransaction " +
                    "WHERE type = 'SALE' AND date(timestamp, 'localtime') BETWEEN ? AND ?",
            listOf(fromDate, toDate),
        )

        val cashCollected = db.rawQueryOne(
            """
            SELECT COALESCE(ROUND(SUM(cashCollected), 2), 0) AS cashCollected
            FROM v_DailySales
            WHERE day BETWEEN ? AND ?
            """.trimIndent(),
            listOf(fromDate, toDate),
        )?.double("cashCollected") ?: 0.0

        val gross = db.rawQueryOne(
            "SELECT COALESCE(ROUND(SUM(CASE " +
                    "WHEN t.type = 'SALE' THEN i.quantity * (i.unitPrice - i.unitCost) " +
                    "WHEN t.type = 'RETURN' THEN -i.quantity * (i.unitPrice - i.unitCost) " +
                    "ELSE 0 END), 2), 0) AS gross " +
                    "FROM TransactionItem i JOIN StoreTransaction t ON t.id = i.transactionId " +
                    "WHERE t.type IN ('SALE', 'RETURN') AND date(t.timestamp, 'localtime') BETWEEN ? AND ?",
            listOf(fromDate, toDate),
        )?.double("gross") ?: 0.0

        val discount = totals?.double("totalDiscount") ?: 0.0

        return SalesSummary(
            transactionCount = totals?.long("n") ?: 0L,
            totalSales = totals?.double("totalSales") ?: 0.0,
            cashCollected = cashCollected,
            creditGiven = totals?.double("creditGiven") ?: 0.0,
            totalDiscount = discount,
            profit = (gross - discount).round2(),
        )
    }

    /** One row per day that had sales. */
    fun dailySales(fromDate: String, toDate: String): List<DailySales> =
        db.query("v_DailySales", Where.raw("day BETWEEN ? AND ?", fromDate, toDate), orderBy = "day").map {
            DailySales(
                day = it.string("day"),
                transactionCount = it.long("transactionCount"),
                totalSales = it.double("totalSales"),
                cashCollected = it.double("cashCollected"),
                creditGiven = it.double("creditGiven"),
            )
        }

    /** Best sellers by revenue between two local dates. */
    fun topProducts(fromDate: String, toDate: String, limit: Int = 10): List<ProductSalesRow> =
        db.rawQuery(
            "SELECT i.productId AS productId, p.name AS name, p.unit AS unit, " +
                    "SUM(CASE WHEN t.type = 'SALE' THEN i.quantity WHEN t.type = 'RETURN' THEN -i.quantity ELSE 0 END) AS unitsSold, " +
                    "ROUND(SUM(CASE WHEN t.type = 'SALE' THEN i.quantity * i.unitPrice WHEN t.type = 'RETURN' THEN -i.quantity * i.unitPrice ELSE 0 END), 2) AS revenue " +
                    "FROM TransactionItem i " +
                    "JOIN StoreTransaction t ON t.id = i.transactionId " +
                    "JOIN Product p ON p.id = i.productId " +
                    "WHERE t.type IN ('SALE', 'RETURN') AND date(t.timestamp, 'localtime') BETWEEN ? AND ? " +
                    "GROUP BY i.productId ORDER BY revenue DESC LIMIT ${limit.coerceIn(1, 1000)}",
            listOf(fromDate, toDate),
        ).map {
            ProductSalesRow(
                productId = it.long("productId"),
                name = it.string("name"),
                unit = it.string("unit"),
                unitsSold = it.double("unitsSold").round3(),
                revenue = it.double("revenue"),
            )
        }

    /** Numbers for a home screen: today's sales, low-stock count, money owed to the shop. */
    fun dashboard(): DashboardSummary {
        val day = db.today()
        return DashboardSummary(
            today = salesSummary(day, day),
            lowStockCount = db.count("Product", Where.raw("isActive = 1 AND stockQuantity <= lowStockThreshold")),
            totalOutstanding = ledger.totalOutstanding(),
            netBalance = ledger.netBalance(),
            customersOwing = db.rawQueryOne("SELECT COUNT(*) AS n FROM v_CustomerBalance WHERE balance > 0")?.long("n") ?: 0L,
            activeProducts = db.count("Product", Where.eq("isActive" to 1)),
        )
    }

    // ------------------------------------------------------------ internals

    private fun doReport(req: ReportRequest): RepoResult<Report> {
        val limit = req.limit.coerceIn(1, 100)
        return when (req.type) {
            ReportType.DAILY_SALES -> {
                val day = resolveDate(req.date) ?: return badDate(req.date)
                ok(salesReport(day, day, limit))
            }
            ReportType.WEEKLY_SALES -> {
                val end = resolveDate(req.date) ?: return badDate(req.date)
                ok(salesReport(weekStart(end), end, limit))
            }
            ReportType.MONTHLY_SALES -> {
                val end = resolveDate(req.date) ?: return badDate(req.date)
                ok(salesReport(monthStart(end), end, limit))
            }
            ReportType.TOP_PRODUCTS -> {
                val end = resolveDate(req.date) ?: return badDate(req.date)
                val start = weekStart(end)
                ok(TopProductsReport(start, end, topProducts(start, end, limit)))
            }
            ReportType.CUSTOMER_BALANCES -> {
                ok(CustomerBalancesReport(ledger.listBalances(onlyOwing = true, limit = limit), ledger.totalOutstanding()))
            }
            ReportType.LOW_STOCK -> {
                val products = db.query("Product", Where.raw("isActive = 1 AND stockQuantity <= lowStockThreshold"), orderBy = "name")
                ok(LowStockReport(products.map { it.toStockInfo() }))
            }
        }
    }

    private fun salesReport(from: String, to: String, topLimit: Int) = SalesReport(
        fromDate = from,
        toDate = to,
        summary = salesSummary(from, to),
        daily = dailySales(from, to),
        topProducts = topProducts(from, to, topLimit),
    )

    /** Null/blank -> today. Otherwise the normalized date, or null when it is not a valid date. */
    private fun resolveDate(date: String?): String? {
        val text = date.clean() ?: return db.today()
        return db.normalizeDate(text)
    }

    private fun weekStart(end: String): String =
        db.rawQueryOne("SELECT date(?, '-6 days') AS d", listOf(end))?.stringOrNull("d") ?: end

    private fun monthStart(end: String): String =
        db.rawQueryOne("SELECT date(?, 'start of month') AS d", listOf(end))?.stringOrNull("d") ?: end

    private fun badDate(date: String?): RepoResult.Failure =
        fail(RepoError.INVALID_INPUT, "Invalid date '$date', expected yyyy-MM-dd")
}

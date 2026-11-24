package com.munshi_ai.financial

import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.data.db.double
import com.munshi_ai.data.db.long
import com.munshi_ai.data.db.string
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max

data class ShopExpense(
    val id: Long,
    val date: String,
    val category: String,
    val description: String,
    val amount: Double,
    val paymentMethod: String,
)

data class ShopAsset(
    val id: Long,
    val name: String,
    val purchaseDate: String,
    val cost: Double,
    val residualValue: Double,
    val usefulLifeMonths: Int,
    val paymentMethod: String,
)

data class ProfitLossStatement(
    val fromDate: String,
    val toDate: String,
    val netSales: Double,
    val costOfGoodsSold: Double,
    val grossProfit: Double,
    val operatingExpenses: Double,
    val depreciation: Double,
    val netProfit: Double,
)

data class BalanceSheet(
    val asOfDate: String,
    val cash: Double,
    val receivables: Double,
    val inventory: Double,
    val fixedAssets: Double,
    val totalAssets: Double,
    val accountsPayable: Double,
    val customerAdvances: Double,
    val bankOverdraft: Double,
    val totalLiabilities: Double,
    val ownersEquity: Double,
)

data class CashFlowStatement(
    val fromDate: String,
    val toDate: String,
    val beginningCash: Double,
    val salesCollected: Double,
    val customerPayments: Double,
    val customerRefunds: Double,
    val supplierPayments: Double,
    val operatingExpensesPaid: Double,
    val assetPurchases: Double,
    val operatingCashFlow: Double,
    val investingCashFlow: Double,
    val netChange: Double,
    val endingCash: Double,
)

data class FinancialStatementBundle(
    val profitLoss: ProfitLossStatement,
    val balanceSheet: BalanceSheet,
    val cashFlow: CashFlowStatement,
    val expenses: List<ShopExpense>,
    val assets: List<ShopAsset>,
)

/** Financial records and statement calculations backed by tables declared in schema.sql. */
class FinancialStatementsRepository(private val db: MunshiDatabase) {

    fun addExpense(date: String, category: String, description: String, amount: Double, paymentMethod: String) {
        db.insert(
            "ShopExpense",
            mapOf(
                "expenseDate" to validDate(date), "category" to required(category, "Category"),
                "description" to required(description, "Description"), "amount" to money(amount, positive = true),
                "paymentMethod" to method(paymentMethod),
            ),
        )
    }

    fun addAsset(name: String, date: String, cost: Double, residualValue: Double, usefulLifeMonths: Int, paymentMethod: String) {
        val totalCost = money(cost, positive = true)
        val residual = money(residualValue)
        require(residual <= totalCost) { "Residual value cannot exceed asset cost" }
        require(usefulLifeMonths > 0) { "Useful life must be more than zero months" }
        db.insert(
            "ShopAsset",
            mapOf(
                "name" to required(name, "Asset name"), "purchaseDate" to validDate(date), "cost" to totalCost,
                "residualValue" to residual, "usefulLifeMonths" to usefulLifeMonths, "paymentMethod" to method(paymentMethod),
            ),
        )
    }

    fun statements(fromDate: String, toDate: String): FinancialStatementBundle {
        val from = validDate(fromDate)
        val to = validDate(toDate)
        require(from <= to) { "Start date must not be after end date" }
        val expenses = expenses(from, to)
        val assets = assets(to)
        val netSales = sum(
            "SELECT COALESCE(SUM(CASE WHEN type='SALE' THEN totalAmount WHEN type='RETURN' THEN -totalAmount ELSE 0 END),0) AS value " +
                "FROM StoreTransaction WHERE date(timestamp,'localtime') BETWEEN ? AND ?",
            from, to,
        )
        val cogs = sum(
            "SELECT COALESCE(SUM(CASE WHEN t.type='SALE' THEN i.quantity*i.unitCost WHEN t.type='RETURN' THEN -i.quantity*i.unitCost ELSE 0 END),0) AS value " +
                "FROM TransactionItem i JOIN StoreTransaction t ON t.id=i.transactionId " +
                "WHERE t.type IN ('SALE','RETURN') AND date(t.timestamp,'localtime') BETWEEN ? AND ?",
            from, to,
        )
        val operatingExpenses = expenses.sumOf { it.amount }.roundMoney()
        val depreciation = depreciationBetween(assets, from, to)
        val grossProfit = (netSales - cogs).roundMoney()
        val pl = ProfitLossStatement(
            from, to, netSales.roundMoney(), cogs.roundMoney(), grossProfit, operatingExpenses, depreciation,
            (grossProfit - operatingExpenses - depreciation).roundMoney(),
        )
        val payable = sum(
            "SELECT COALESCE(SUM(totalAmount-amountPaid),0) AS value FROM StoreTransaction WHERE type='PURCHASE' AND date(timestamp,'localtime') <= ?",
            to,
        )
        return FinancialStatementBundle(pl, balanceSheet(to, payable, assets), cashFlow(from, to), expenses, assets)
    }

    fun expenses(fromDate: String, toDate: String): List<ShopExpense> = db.rawQuery(
        "SELECT * FROM ShopExpense WHERE expenseDate BETWEEN ? AND ? ORDER BY expenseDate DESC, id DESC",
        listOf(validDate(fromDate), validDate(toDate)),
    ).map {
        ShopExpense(it.long("id"), it.string("expenseDate"), it.string("category"), it.string("description"), it.double("amount"), it.string("paymentMethod"))
    }

    private fun assets(asOfDate: String): List<ShopAsset> = db.rawQuery(
        "SELECT * FROM ShopAsset WHERE purchaseDate <= ? ORDER BY purchaseDate DESC, id DESC",
        listOf(asOfDate),
    ).map { row ->
        ShopAsset(row.long("id"), row.string("name"), row.string("purchaseDate"), row.double("cost"), row.double("residualValue"), row.long("usefulLifeMonths").toInt(), row.string("paymentMethod"))
    }

    private fun balanceSheet(day: String, payable: Double, assets: List<ShopAsset>): BalanceSheet {
        val cashPosition = cashAt(day)
        val cash = max(0.0, cashPosition).roundMoney()
        val overdraft = max(0.0, -cashPosition).roundMoney()
        val ar = db.rawQueryOne(
            """SELECT COALESCE(SUM(CASE WHEN balance>0 THEN balance ELSE 0 END),0) AS receivables,
                COALESCE(SUM(CASE WHEN balance<0 THEN -balance ELSE 0 END),0) AS advances
                FROM (SELECT customerId, SUM(amount) AS balance FROM LedgerEntry
                    WHERE date(timestamp,'localtime') <= ? GROUP BY customerId) AS customerBalances""".trimIndent(),
            listOf(day),
        )!!
        val receivables = ar.double("receivables").roundMoney()
        val advances = ar.double("advances").roundMoney()
        val inventory = db.rawQueryOne(
            """SELECT COALESCE(SUM(MAX(0,COALESCE(m.qty,0))*p.costPrice),0) AS value FROM Product p
                LEFT JOIN (SELECT productId, SUM(quantity) AS qty FROM InventoryMovement
                    WHERE date(timestamp,'localtime') <= ? GROUP BY productId) m ON m.productId=p.id""".trimIndent(),
            listOf(day),
        )!!.double("value").roundMoney()
        val fixedAssets = assets.sumOf { (it.cost - depreciationToDate(it, day)).coerceAtLeast(it.residualValue) }.roundMoney()
        val totalAssets = (cash + receivables + inventory + fixedAssets).roundMoney()
        val accountsPayable = max(0.0, payable).roundMoney()
        val totalLiabilities = (accountsPayable + advances + overdraft).roundMoney()
        return BalanceSheet(day, cash, receivables, inventory, fixedAssets, totalAssets, accountsPayable, advances, overdraft, totalLiabilities, (totalAssets - totalLiabilities).roundMoney())
    }

    private fun cashFlow(from: String, to: String): CashFlowStatement {
        val beginning = cashAt(shiftDate(from, -1)).roundMoney()
        fun transactionPaid(type: String) = sum(
            "SELECT COALESCE(SUM(amountPaid),0) AS value FROM StoreTransaction WHERE type=? AND date(timestamp,'localtime') BETWEEN ? AND ?",
            type, from, to,
        )
        val sales = transactionPaid("SALE")
        val refunds = transactionPaid("RETURN")
        val suppliers = transactionPaid("PURCHASE")
        val customerPayments = sum(
            "SELECT COALESCE(SUM(-amount),0) AS value FROM LedgerEntry WHERE entryType='PAYMENT' AND date(timestamp,'localtime') BETWEEN ? AND ?",
            from, to,
        )
        val expensesPaid = sum("SELECT COALESCE(SUM(amount),0) AS value FROM ShopExpense WHERE expenseDate BETWEEN ? AND ?", from, to)
        val assetsBought = sum("SELECT COALESCE(SUM(cost),0) AS value FROM ShopAsset WHERE purchaseDate BETWEEN ? AND ?", from, to)
        val operating = (sales + customerPayments - refunds - suppliers - expensesPaid).roundMoney()
        val investing = -assetsBought
        val change = (operating + investing).roundMoney()
        return CashFlowStatement(
            from, to, beginning, sales.roundMoney(), customerPayments.roundMoney(), refunds.roundMoney(), suppliers.roundMoney(),
            expensesPaid.roundMoney(), assetsBought.roundMoney(), operating, investing, change, (beginning + change).roundMoney(),
        )
    }

    /** The schema has no opening cash balance; this is the net of flows recorded by the app. */
    private fun cashAt(day: String): Double {
        val transactions = db.rawQueryOne(
            "SELECT COALESCE(SUM(CASE type WHEN 'SALE' THEN amountPaid WHEN 'PURCHASE' THEN -amountPaid WHEN 'RETURN' THEN -amountPaid ELSE 0 END),0) AS value " +
                "FROM StoreTransaction WHERE date(timestamp,'localtime') <= ?",
            listOf(day),
        )!!.double("value")
        val customerPayments = sum("SELECT COALESCE(SUM(-amount),0) AS value FROM LedgerEntry WHERE entryType='PAYMENT' AND date(timestamp,'localtime') <= ?", day)
        val expenses = sum("SELECT COALESCE(SUM(amount),0) AS value FROM ShopExpense WHERE expenseDate <= ?", day)
        val assets = sum("SELECT COALESCE(SUM(cost),0) AS value FROM ShopAsset WHERE purchaseDate <= ?", day)
        return transactions + customerPayments - expenses - assets
    }

    private fun sum(sql: String, vararg args: String): Double = db.rawQueryOne(sql, args.toList())!!.double("value")

    private fun depreciationBetween(assets: List<ShopAsset>, from: String, to: String): Double =
        assets.sumOf { depreciationToDate(it, to) - depreciationToDate(it, shiftDate(from, -1)) }.coerceAtLeast(0.0).roundMoney()

    private fun depreciationToDate(asset: ShopAsset, date: String): Double {
        val start = millis(asset.purchaseDate)
        val end = millis(date)
        if (end < start) return 0.0
        val lifeDays = asset.usefulLifeMonths * (365.2425 / 12.0)
        val elapsed = (((end - start) / MILLIS_PER_DAY) + 1).toDouble().coerceAtMost(lifeDays)
        return ((asset.cost - asset.residualValue) * elapsed / lifeDays).coerceAtMost(asset.cost - asset.residualValue).roundMoney()
    }

    private fun shiftDate(date: String, days: Int): String {
        val formatter = dateFormat()
        return formatter.format(Date(millis(date) + days * MILLIS_PER_DAY))
    }

    private fun millis(date: String): Long = dateFormat().parse(validDate(date))!!.time

    private fun validDate(value: String): String {
        require(value.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) { "Date must use yyyy-MM-dd" }
        val formatter = dateFormat()
        val parsed = formatter.parse(value) ?: throw IllegalArgumentException("Invalid date")
        require(formatter.format(parsed) == value) { "Invalid date" }
        return value
    }

    private fun dateFormat() = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("UTC")
    }

    private fun required(value: String, label: String): String = value.trim().also { require(it.isNotEmpty()) { "$label is required" } }
    private fun money(value: Double, positive: Boolean = false): Double {
        require(value.isFinite() && value >= 0.0 && (!positive || value > 0.0)) { "Enter a valid amount" }
        return value.roundMoney()
    }
    private fun method(value: String): String = value.uppercase(Locale.US).also {
        require(it in setOf("CASH", "BANK", "OTHER")) { "Payment method must be CASH, BANK, or OTHER" }
    }
    private fun Double.roundMoney() = Math.round(this * 100.0) / 100.0

    companion object { private const val MILLIS_PER_DAY = 86_400_000L }
}

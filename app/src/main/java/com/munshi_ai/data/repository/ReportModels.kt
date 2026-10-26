package com.munshi_ai.data.repository

enum class ReportType {
    DAILY_SALES,        // one day: summary + top products
    WEEKLY_SALES,       // 7 days ending on the date: summary + per-day rows + top products
    MONTHLY_SALES,      // first day of the date's month up to the date: summary + per-day rows + top products
    TOP_PRODUCTS,       // top sellers over the 7 days ending on the date
    CUSTOMER_BALANCES,  // who owes what
    LOW_STOCK,          // products at or below their threshold
}

/** [date] is local 'yyyy-MM-dd'; null = today. For weekly/top-products it is the LAST day of the period. */
data class ReportRequest(
    val type: ReportType,
    val date: String? = null,
    val limit: Int = 10,
)

data class SalesSummary(
    val transactionCount: Long,
    val totalSales: Double,
    val cashCollected: Double,
    val creditGiven: Double,
    val totalDiscount: Double,
    val profit: Double,             // sum of (price - cost) x qty, minus discounts
)

data class DailySales(
    val day: String,
    val transactionCount: Long,
    val totalSales: Double,
    val cashCollected: Double,
    val creditGiven: Double,
)

data class ProductSalesRow(
    val productId: Long,
    val name: String,
    val unit: String,
    val unitsSold: Double,
    val revenue: Double,
)

sealed interface Report

data class SalesReport(
    val fromDate: String,
    val toDate: String,
    val summary: SalesSummary,
    val daily: List<DailySales>,
    val topProducts: List<ProductSalesRow>,
) : Report

data class TopProductsReport(
    val fromDate: String,
    val toDate: String,
    val products: List<ProductSalesRow>,
) : Report

data class CustomerBalancesReport(
    val customers: List<CustomerBalanceRow>,
    val totalOutstanding: Double,
) : Report

data class LowStockReport(val products: List<StockInfo>) : Report

data class DashboardSummary(
    val today: SalesSummary,
    val lowStockCount: Long,
    val totalOutstanding: Double,   // money customers owe (positive balances only)
    val netBalance: Double,         // all balances added up (advances paid by customers reduce it)
    val customersOwing: Long,
    val activeProducts: Long,
)

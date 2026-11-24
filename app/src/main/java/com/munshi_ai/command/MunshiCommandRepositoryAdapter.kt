package com.munshi_ai.command

import com.munshi_ai.data.repository.CustomerRef
import com.munshi_ai.data.repository.InputSource
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.NewProduct
import com.munshi_ai.data.repository.ProductRef
import com.munshi_ai.data.repository.RepoError
import com.munshi_ai.data.repository.RepoResult
import com.munshi_ai.data.repository.ReportRequest
import com.munshi_ai.data.repository.ReportType
import com.munshi_ai.data.repository.SaleItemInput
import com.munshi_ai.data.repository.SaleRequest
import com.munshi_ai.data.repository.StockAddRequest

/**
 * Connects each model intent to the repository layer:
 *
 *   make_sale       -> repo.sales.recordSale / recordCreditSale
 *   add_product     -> repo.products.createProduct
 *   check_stock     -> repo.inventory.checkStock
 *   check_balance   -> repo.ledger.checkBalance
 *   record_payment  -> repo.ledger.recordPayment
 *   add_stock       -> repo.inventory.addStock
 *   sales_report    -> repo.reports.getReport
 *
 * @param saleWithCustomerIsCredit make_sale has no "amount paid" argument. true (default): a sale that names a
 *   customer goes on that customer's khata (credit sale, nothing paid). false: it is recorded as paid and the
 *   customer is only noted. A sale without a customer is always a cash sale.
 */
class MunshiCommandRepositoryAdapter(
    private val repo: MunshiRepository,
    private val source: InputSource = InputSource.AI_TEXT,
    private val saleWithCustomerIsCredit: Boolean = true,
) : CommandRepositoryAdapter {

    override fun makeSale(product: String, quantity: Double, unit: String, customer: String?): RepoResult<Any?> =
        makeSale(listOf(MakeSaleItem(product, quantity, unit)), customer)

    override fun makeSale(items: List<MakeSaleItem>, customer: String?): RepoResult<Any?> {
        if (items.isEmpty()) {
            return RepoResult.Failure(RepoError.INVALID_INPUT, "A sale needs at least one item.")
        }

        val saleItems = ArrayList<SaleItemInput>(items.size)
        for (item in items) {
            val stock = when (val result = repo.inventory.checkStock(ProductRef(name = item.product))) {
                is RepoResult.Success -> result.data
                is RepoResult.Failure -> return result
            }
            val qty = UnitConverter.convert(item.quantity, item.unit, stock.unit)
                ?: return unitMismatch(stock.name, stock.unit, item.unit)
            saleItems += SaleItemInput(ProductRef(id = stock.productId), qty)
        }

        val request = SaleRequest(
            items = saleItems,
            customer = customer?.let { CustomerRef(name = it) },
            source = source,
        )
        return if (customer != null && saleWithCustomerIsCredit) {
            repo.sales.recordCreditSale(request)
        } else {
            repo.sales.recordSale(request)
        }
    }

    override fun addProduct(
        product: String,
        unit: String,
        sellPrice: Double,
        costPrice: Double,
        quantity: Double,
    ): RepoResult<Any?> {
        val created = repo.products.createProduct(
            NewProduct(
                name = product,
                sellingPrice = sellPrice,
                unit = UnitConverter.canonical(unit),
                costPrice = costPrice,
                openingStock = quantity,
            ),
        )
        return when (created) {
            is RepoResult.Success -> repo.products.getProduct(created.data)
            is RepoResult.Failure -> created
        }
    }

    override fun checkStock(product: String): RepoResult<Any?> =
        repo.inventory.checkStock(ProductRef(name = product))

    override fun checkBalance(customer: String): RepoResult<Any?> =
        repo.ledger.checkBalance(CustomerRef(name = customer))

    override fun recordPayment(customer: String, amount: Double): RepoResult<Any?> =
        repo.ledger.recordPayment(
            com.munshi_ai.data.repository.PaymentRequest(
                customer = CustomerRef(name = customer),
                amount = amount,
                source = source,
            ),
        )

    override fun addStock(product: String, quantity: Double, unit: String): RepoResult<Any?> {
        val stock = when (val r = repo.inventory.checkStock(ProductRef(name = product))) {
            is RepoResult.Success -> r.data
            is RepoResult.Failure -> return r
        }
        val qty = UnitConverter.convert(quantity, unit, stock.unit) ?: return unitMismatch(stock.name, stock.unit, unit)
        return repo.inventory.addStock(StockAddRequest(product = ProductRef(id = stock.productId), quantity = qty))
    }

    override fun salesReport(period: String): RepoResult<Any?> {
        val request = ReportPeriods.requestFor(period)
            ?: return RepoResult.Failure(
                RepoError.INVALID_INPUT,
                "Unsupported report period '$period'. Supported: ${ReportPeriods.SUPPORTED}.",
            )
        return repo.reports.getReport(request)
    }

    private fun unitMismatch(productName: String, productUnit: String, requestedUnit: String) =
        RepoResult.Failure(
            RepoError.INVALID_INPUT,
            "'$productName' is counted in $productUnit, but the command used '$requestedUnit'.",
        )
}

/**
 * Turns the model's "period" word into a report request (dates are the phone's local dates):
 *   today      -> today
 *   yesterday  -> yesterday
 *   this_week  -> the last 7 days, ending today
 *   last_week  -> the 7 days before those (ending 7 days ago)
 *   this_month -> the 1st of this month up to today
 */
internal object ReportPeriods {
    val SUPPORTED: String = listOf("today", "yesterday", "this_week", "last_week", "this_month").joinToString()

    private val PERIOD_MAP: Map<String, String> = mapOf(
        "today" to "today", "aaj" to "today",
        "yesterday" to "yesterday", "kal" to "yesterday", "guzishta kal" to "yesterday",
        "this_week" to "this_week", "is hafte" to "this_week", "haftay" to "this_week", "is hafta" to "this_week",
        "last_week" to "last_week", "pichle hafte" to "last_week", "pichla hafte" to "last_week",
        "this_month" to "this_month", "is mahine" to "this_month", "is mahina" to "this_month",
    )

    fun requestFor(period: String): ReportRequest? = when (PERIOD_MAP[period.trim().lowercase()]) {
        "today" -> ReportRequest(ReportType.DAILY_SALES)
        "yesterday" -> ReportRequest(ReportType.DAILY_SALES, date = daysAgo(1))
        "this_week" -> ReportRequest(ReportType.WEEKLY_SALES)
        "last_week" -> ReportRequest(ReportType.WEEKLY_SALES, date = daysAgo(7))
        "this_month" -> ReportRequest(ReportType.MONTHLY_SALES)
        else -> null
    }

    private fun daysAgo(days: Int): String {
        val calendar = java.util.Calendar.getInstance()
        calendar.add(java.util.Calendar.DAY_OF_YEAR, -days)
        return java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(calendar.time)
    }
}

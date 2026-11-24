package com.munshi_ai.data.repository

import android.content.Context
import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.financial.FinancialStatementsRepository

/**
 * Single entry point to the repository layer.
 *
 *   val repo = MunshiRepository.getInstance(context)
 *   val result = repo.sales.recordSale(SaleRequest(items = listOf(SaleItemInput("doodh", 2.0))))
 *
 * The model's intents, called by the command controller through MunshiCommandRepositoryAdapter:
 *
 *   make_sale       repo.sales.recordSale / recordCreditSale
 *   add_product     repo.products.createProduct
 *   check_stock     repo.inventory.checkStock
 *   check_balance   repo.ledger.checkBalance
 *   record_payment  repo.ledger.recordPayment
 *   add_stock       repo.inventory.addStock
 *   sales_report    repo.reports.getReport
 *
 * Products and customers are referenced by id (manual UI) or by name (AI); names are matched against
 * the product/customer name, Urdu name and aliases.
 *
 * All functions are blocking: call them off the main thread (e.g. withContext(Dispatchers.IO)).
 * Business failures come back as RepoResult.Failure, not exceptions.
 */
class MunshiRepository(db: MunshiDatabase) {

    private val resolver = EntityResolver(db)

    val settings = SettingsRepository(db)
    val products = ProductRepository(db)
    val customers = CustomerRepository(db)
    val inventory = InventoryRepository(db, resolver)
    val ledger = LedgerRepository(db, resolver)
    val sales = SalesRepository(db, resolver)
    val reports = ReportRepository(db, ledger)
    val aiLog = AiLogRepository(db)
    val summaries = SummaryRepository(db)
    val financialStatements = FinancialStatementsRepository(db)

    companion object {
        @Volatile private var instance: MunshiRepository? = null

        fun getInstance(context: Context): MunshiRepository =
            instance ?: synchronized(this) {
                instance ?: MunshiRepository(MunshiDatabase.getInstance(context)).also { instance = it }
            }
    }
}

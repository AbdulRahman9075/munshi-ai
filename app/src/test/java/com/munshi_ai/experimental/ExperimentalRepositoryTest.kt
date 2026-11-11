package com.munshi_ai.experimental

import android.content.Context
import com.munshi_ai.data.db.*
import com.munshi_ai.data.repository.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class ExperimentalRepositoryTest {
    private lateinit var db: MunshiDatabase
    private lateinit var repo: MunshiRepository
    private lateinit var contract: V4Contract
    private var eggs = 0L
    private var rice = 0L
    @Before fun createShop() {
        val context: Context = RuntimeEnvironment.getApplication()
        db=MunshiDatabase(DatabaseHelper(context,null,mapOf("schema.sql" to asset("schema.sql"),"experimental_schema.sql" to asset("experimental_schema.sql"))))
        repo=MunshiRepository(db); contract=V4Contract(JSONObject(asset("slm/v4.schema.json")))
        ExperimentalOptions.all.forEach { take(repo.settings.set(it.key,"true")) }
        eggs=take(repo.products.createProduct(NewProduct("ande",40.0,unit="pcs",costPrice=30.0,openingStock=100.0)))
        rice=take(repo.products.createProduct(NewProduct("chawal",200.0,unit="kg",costPrice=140.0,openingStock=100.0)))
        take(repo.customers.createCustomer(NewCustomer("Ali")));take(repo.customers.createCustomer(NewCustomer("Sara")))
    }
    private fun <T> take(r: RepoResult<T>): T = when(r) { is RepoResult.Success -> r.data; is RepoResult.Failure -> error(r.message) }
    private fun prepare(calls:String): ExperimentalPreview = (repo.experimental.prepare("""{"schema_version":"4.0","status":"preview","calls":$calls,"draft_calls":[],"issues":[],"reason":"none"}""",contract) as ExperimentalPreparation.Ready).preview
    private fun commit(calls:String): ExperimentalOutcome = take(repo.experimental.commit(prepare(calls).token))
    private fun cashSale() = """[{"name":"make_sale","arguments":{"items":[{"product":"ande","quantity":12,"unit":"piece"}],"payment":{"mode":"cash"}}}]"""
    private fun refund(ref:String,scope:String,method:String="cash") = """[{"name":"refund_sale","arguments":{"original_sale":{"receipt":"$ref"},"scope":$scope,"settlement":{"method":"$method"}}}]"""
    private fun balance() = take(repo.ledger.checkBalance(CustomerRef(name="Ali"))).balance

    @Test fun previewRollsBackAndDoubleConfirmationIsIdempotent() {
        val p=prepare(cashSale());assertEquals(100.0,take(repo.inventory.checkStock(ProductRef(id=eggs))).stockQuantity,0.001)
        assertEquals(0L,db.count("StoreTransaction"))
        take(repo.experimental.commit(p.token));take(repo.experimental.commit(p.token))
        assertEquals(88.0,take(repo.inventory.checkStock(ProductRef(id=eggs))).stockQuantity,0.001)
        assertEquals(1L,db.count("StoreTransaction"))
    }
    @Test fun laterCustomerFailureDoesNotCommitEarlierSale() {
        val calls="""[{"name":"make_sale","arguments":{"items":[{"product":"ande","quantity":2,"unit":"piece"}],"payment":{"mode":"cash"}}},{"name":"record_payment","arguments":{"customer":"Unknown Person","amount":500}}]"""
        try {prepare(calls);fail("Should reject unknown customer")}catch(_:IllegalStateException){}
        assertEquals(0L,db.count("StoreTransaction"));assertEquals(100.0,db.getById("Product",eggs)!!.double("stockQuantity"),0.001)
    }
    @Test fun namedCashAndMixedCreditPostToCorrectAccounts() {
        commit("""[{"name":"make_sale","arguments":{"customer":"Ali","items":[{"product":"ande","quantity":12,"unit":"piece","line_total":600}],"total_amount":600,"payment":{"mode":"mixed","paid_amount":400,"credit_amount":200}}}]""")
        assertEquals(200.0,balance(),0.001)
        commit("""[{"name":"make_sale","arguments":{"customer":"Ali","items":[{"product":"chawal","quantity":0.5,"unit":"kg"}],"payment":{"mode":"cash"}}}]""")
        assertEquals(200.0,balance(),0.001)
    }
    @Test fun fullUnpaidCreditReturnReducesDebtWithoutCash() {
        commit("""[{"name":"make_sale","arguments":{"customer":"Ali","items":[{"product":"ande","quantity":12,"unit":"piece"}],"payment":{"mode":"credit"}}}]""")
        commit(refund("R-000001","""{"kind":"full","inventory_disposition":"saleable"}""","reduce_debt"))
        assertEquals(0.0,balance(),0.001)
        assertEquals(100.0,db.getById("Product",eggs)!!.double("stockQuantity"),0.001)
        assertEquals(0.0,db.query("ExperimentalReturn").single().double("cashAmount"),0.001)
        assertTrue(repo.sales.listTransactions(TransactionFilter(onlyUnpaid=true)).isEmpty())
    }
    @Test fun damagedReturnDoesNotIncreaseSaleableStock() {
        commit(cashSale())
        commit(refund("R-000001","""{"kind":"lines","items":[{"product":"ande","quantity":2,"unit":"piece","inventory_disposition":"quarantine"}]}"""))
        assertEquals(88.0,db.getById("Product",eggs)!!.double("stockQuantity"),0.001)
        assertEquals(1L,db.count("ExperimentalReturnLine"))
    }
    @Test fun cumulativeReturnsCannotExceedOriginalQuantity() {
        commit(cashSale())
        commit(refund("R-000001","""{"kind":"lines","items":[{"product":"ande","quantity":10,"unit":"piece","inventory_disposition":"saleable"}]}"""))
        try {prepare(refund("R-000001","""{"kind":"lines","items":[{"product":"ande","quantity":3,"unit":"piece","inventory_disposition":"saleable"}]}"""));fail("Over-return accepted")}catch(_:IllegalArgumentException){}
        assertEquals(1L,db.count("ExperimentalReturn"))
    }
    @Test fun moneyOnlyAdjustmentHasNoInventoryEffectAndReducesSales() {
        commit(cashSale());commit(refund("R-000001","""{"kind":"amount","amount":100,"inventory_disposition":"no_goods"}"""))
        assertEquals(88.0,db.getById("Product",eggs)!!.double("stockQuantity"),0.001)
        val today=db.today();assertEquals(380.0,repo.reports.salesSummary(today,today).totalSales,0.001)
        assertEquals(380.0,repo.reports.topProducts(today,today).single().revenue,0.001)
    }
    @Test fun paymentReversalRestoresDebtAndOutstandingAllocation() {
        commit("""[{"name":"make_sale","arguments":{"customer":"Ali","items":[{"product":"ande","quantity":12,"unit":"piece"}],"payment":{"mode":"credit"}}},{"name":"record_payment","arguments":{"customer":"Ali","amount":200}}]""")
        val id=db.query("LedgerEntry",Where.eq("entryType" to "PAYMENT")).single().long("id")
        commit("""[{"name":"reverse_payment","arguments":{"payment_reference":{"payment_id":"$id"}}}]""")
        assertEquals(480.0,balance(),0.001);assertEquals(0.0,db.getById("StoreTransaction",1)!!.double("amountPaid"),0.001)
    }
    @Test fun aChangedPriceInvalidatesThePreview() {
        val p=prepare(cashSale());take(repo.products.updateProduct(eggs,mapOf("sellingPrice" to 50)))
        assertTrue(repo.experimental.commit(p.token) is RepoResult.Failure);assertEquals(0L,db.count("StoreTransaction"))
    }
    @Test fun disablingAFeatureAfterPreviewPreventsCommit() {
        val p=prepare("""[{"name":"set_price","arguments":{"product":"ande","unit":"piece","sellPrice":50}}]""")
        take(repo.settings.set(ExperimentalOptions.PRICES,"false"))
        assertTrue(repo.experimental.commit(p.token) is RepoResult.Failure)
        assertEquals(40.0,db.getById("Product",eggs)!!.double("sellingPrice"),0.001)
    }
    @Test fun salePricesAreSnapshotsAndUndoUsesExactSessionTarget() {
        commit("""[{"name":"make_sale","arguments":{"items":[{"product":"ande","quantity":12,"unit":"piece","sellPrice":50,"costPrice":35}],"payment":{"mode":"cash"}}}]""")
        assertEquals(40.0,db.getById("Product",eggs)!!.double("sellingPrice"),0.001)
        assertTrue(repo.experimental.sessionContext().getBoolean("undo_available"))
        commit("""[{"name":"undo_last","arguments":{}}]""")
        assertEquals(100.0,db.getById("Product",eggs)!!.double("stockQuantity"),0.001)
        assertFalse(repo.experimental.sessionContext().getBoolean("undo_available"))
    }
    @Test fun fractionalUnitRatePreservesExactLineTotal() {
        commit("""[{"name":"make_sale","arguments":{"items":[{"product":"ande","quantity":12,"unit":"ande","line_total":500}],"payment":{"mode":"cash"}}}]""")
        val d=take(repo.sales.getTransactionDetail(1))
        assertEquals(500.0,d.header.totalAmount,0.001)
        assertEquals(500.0,d.lines.single().lineTotal,0.001)
    }
    @Test fun exchangeFailureRollsBackTheReturn() {
        commit(cashSale())
        val calls="""[{"name":"exchange_sale","arguments":{"return":{"original_sale":{"receipt":"R-000001"},"scope":{"kind":"full","inventory_disposition":"saleable"},"settlement":{"method":"cash"}},"replacement":{"items":[{"product":"Missing product","quantity":1,"unit":"piece"}],"payment":{"mode":"cash"}}}}]"""
        try {prepare(calls);fail("Missing replacement should block exchange")}catch(_:IllegalStateException){}
        assertEquals(0L,db.count("ExperimentalReturn"));assertEquals(88.0,db.getById("Product",eggs)!!.double("stockQuantity"),0.001)
    }
    @Test fun refundDebtIsNotCollectedAgain() {
        commit("""[{"name":"make_sale","arguments":{"customer":"Ali","items":[{"product":"ande","quantity":12,"unit":"piece"}],"payment":{"mode":"credit"}}}]""")
        commit(refund("R-000001","""{"kind":"lines","items":[{"product":"ande","quantity":2,"unit":"piece","inventory_disposition":"saleable"}]}""","reduce_debt"))
        commit("""[{"name":"record_payment","arguments":{"customer":"Ali","amount":400}}]""")
        assertEquals(0.0,balance(),0.001)
        assertTrue(repo.sales.listTransactions(TransactionFilter(onlyUnpaid=true)).isEmpty())
    }
    @Test fun aliasRemappingInvalidatesPreviewInsteadOfSellingAnotherProduct() {
        val soap=take(repo.products.createProduct(NewProduct("soap",40.0,unit="pcs",openingStock=100.0)))
        take(repo.products.addAlias(eggs,"egg"))
        val p=prepare("""[{"name":"make_sale","arguments":{"items":[{"product":"egg","quantity":1,"unit":"piece"}],"payment":{"mode":"cash"}}}]""")
        take(repo.products.removeAlias(eggs,"egg"));take(repo.products.addAlias(soap,"egg"))
        assertTrue(repo.experimental.commit(p.token) is RepoResult.Failure)
        assertEquals(0L,db.count("StoreTransaction"))
    }
    @Test fun loggingDoesNotInvalidateEligibleUndo() {
        commit(cashSale())
        take(repo.aiLog.record(AiLogEntry(rawCommand="sale",status=AiLogStatus.SUCCESS)))
        assertTrue(repo.experimental.sessionContext().getBoolean("undo_available"))
    }
}

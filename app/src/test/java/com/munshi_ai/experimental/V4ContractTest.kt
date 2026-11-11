package com.munshi_ai.experimental

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

internal fun asset(name: String): String = sequenceOf(File("src/main/assets/$name"), File("app/src/main/assets/$name"))
    .first { it.isFile }.readText()

class V4ContractTest {
    private val contract = V4Contract(JSONObject(asset("slm/v4.schema.json")))
    private fun envelope(calls: String) = """{"schema_version":"4.0","status":"preview","calls":$calls,"draft_calls":[],"issues":[],"reason":"none"}"""
    private fun rejects(text: String) { try { contract.parse(text); fail("Invalid output was accepted") } catch (_: IllegalArgumentException) {} }

    @Test fun acceptsNamedCashBasketAndBothPrices() {
        val p = contract.parse(envelope("""[{"name":"make_sale","arguments":{"customer":"Ali","items":[{"product":"ande","quantity":12,"unit":"piece","costPrice":30,"sellPrice":40}],"payment":{"mode":"cash"}}}]"""))
        assertEquals("preview",p.getString("status"))
    }
    @Test fun rejectsDuplicateKeysEvenWithSameValue() {
        rejects(envelope("""[{"name":"check_balance","name":"check_balance","arguments":{"customer":"Ali"}}]"""))
    }
    @Test fun rejectsNumericStringsBooleansAndSubPaisaPayments() {
        for (value in listOf("\"500\"","true","0","-1","0.001","NaN")) rejects(envelope("""[{"name":"record_payment","arguments":{"customer":"Ali","amount":$value}}]"""))
    }
    @Test fun requiresCreditCustomerAndBothMixedAmounts() {
        rejects(envelope("""[{"name":"make_sale","arguments":{"items":[{"product":"cheeni","quantity":1,"unit":"kg"}],"payment":{"mode":"credit"}}}]"""))
        rejects(envelope("""[{"name":"make_sale","arguments":{"customer":"Ali","items":[{"product":"cheeni","quantity":1,"unit":"kg"}],"payment":{"mode":"mixed","paid_amount":100}}}]"""))
    }
    @Test fun amountOnlyRefundCannotRestock() {
        rejects(envelope("""[{"name":"refund_sale","arguments":{"original_sale":{"receipt":"123"},"scope":{"kind":"amount","amount":100,"inventory_disposition":"saleable"},"settlement":{"method":"cash"}}}]"""))
    }
    @Test fun rejectsExtraArgumentsAndUnknownTools() {
        rejects(envelope("""[{"name":"record_payment","arguments":{"customer":"Ali","amount":100,"product":"ande"}}]"""))
        rejects(envelope("""[{"name":"drop_table","arguments":{}}]"""))
        rejects("[]"); rejects(envelope("[]")); rejects(envelope("[]")+" trailing")
    }
    @Test fun allAuthoritativeRegressionTargetsParse() {
        val resource = javaClass.classLoader!!.getResourceAsStream("v4_examples.jsonl")!!
        val lines = resource.bufferedReader().readLines()
        assertEquals(38,lines.size)
        lines.forEach { contract.parse(JSONObject(it).getJSONObject("output").toString()) }
    }
    @Test fun allNewFeaturesDefaultOff() {
        assertFalse(ExperimentalFeatures.from(emptyMap()).modelEnabled)
        ExperimentalOptions.all.forEach { assertFalse(ExperimentalFeatures.from(emptyMap()).enabled(it.key)) }
    }
    @Test fun excessiveNestingFailsBeforeStackOverflow() {
        rejects("[".repeat(80) + "0" + "]".repeat(80))
    }
}

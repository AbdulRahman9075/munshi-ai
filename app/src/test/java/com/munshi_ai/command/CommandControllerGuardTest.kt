package com.munshi_ai.command

import com.munshi_ai.data.repository.RepoResult
import com.munshi_ai.slm.FinishReason
import com.munshi_ai.slm.SlmOutcome
import com.munshi_ai.slm.SlmResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandControllerGuardTest {
    @Test
    fun rejectedCompletePrefixCannotExecuteACommand() {
        var calls = 0
        fun unexpected(): RepoResult<Any?> {
            calls++
            throw AssertionError("A rejected output must never execute")
        }
        val repository = object : CommandRepositoryAdapter {
            override fun makeSale(product: String, quantity: Double, unit: String, customer: String?) = unexpected()
            override fun addProduct(product: String, unit: String, sellPrice: Double, costPrice: Double, quantity: Double) = unexpected()
            override fun checkStock(product: String) = unexpected()
            override fun checkBalance(customer: String) = unexpected()
            override fun recordPayment(customer: String, amount: Double) = unexpected()
            override fun addStock(product: String, quantity: Double, unit: String) = unexpected()
            override fun salesReport(period: String) = unexpected()
        }
        val output = SlmResult(
            text = """[{"name":"record_payment","arguments":{"customer":"Ali","amount":100}}]""",
            promptTokens = 10,
            generatedTokens = 10,
            promptEvalMs = 1,
            generationMs = 1,
            finishReason = FinishReason.GRAMMAR_REJECTED,
        )

        val result = CommandController(repository).process(SlmOutcome.Success(output))

        assertTrue(result is CommandControllerResult.Failure.InvalidOutput)
        assertEquals(0, calls)
    }
}

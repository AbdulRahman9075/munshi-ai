package com.munshi_ai.data.seed

import com.munshi_ai.data.repository.CustomerRef
import com.munshi_ai.data.repository.InputSource
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.PaymentMethod
import com.munshi_ai.data.repository.PaymentRequest
import com.munshi_ai.data.repository.ProductRef
import com.munshi_ai.data.repository.SaleItemInput
import com.munshi_ai.data.repository.SaleRequest

object TransactionSeeder {
    fun seedIfEmpty(repo: MunshiRepository) {
        if (repo.sales.listTransactions().isNotEmpty()) return

        val products = repo.products.listProducts()
        val customers = repo.customers.listCustomers()
        if (products.isEmpty() || customers.isEmpty()) return

        val quantities = listOf(1.0, 2.0, 3.0, 1.0, 2.0)

        for (i in 0 until 20) {
            val product = products[i % products.size]
            val customer = customers[i % customers.size]
            val qty = quantities[i % quantities.size]

            val item = SaleItemInput(product = ProductRef(id = product.id), quantity = qty)
            val request = SaleRequest(
                items = listOf(item),
                customer = CustomerRef(id = customer.id),
                source = InputSource.MANUAL,
            )

            if (i % 2 == 0) {
                repo.sales.recordSale(request)
            } else {
                repo.sales.recordCreditSale(request.copy(amountPaid = 0.0))
            }
        }

        // Create some payment ledger entries.
        for (i in 0 until 10) {
            val customer = customers[i % customers.size]
            repo.ledger.recordPayment(
                PaymentRequest(
                    customer = CustomerRef(id = customer.id),
                    amount = 100.0,
                    method = PaymentMethod.CASH,
                    source = InputSource.MANUAL,
                ),
            )
        }
    }
}
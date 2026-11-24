//package com.munshi_ai.data.seed
//
//import com.munshi_ai.data.repository.CustomerRef
//import com.munshi_ai.data.repository.InputSource
//import com.munshi_ai.data.repository.MunshiRepository
//import com.munshi_ai.data.repository.PaymentMethod
//import com.munshi_ai.data.repository.PaymentRequest
//import com.munshi_ai.data.repository.ProductRef
//import com.munshi_ai.data.repository.SaleItemInput
//import com.munshi_ai.data.repository.SaleRequest
//
//object TransactionSeeder {
//    fun seedIfEmpty(repo: MunshiRepository) {
//        if (repo.sales.listTransactions().isNotEmpty()) return
//
//        val products = repo.products.listProducts()
//        val customers = repo.customers.listCustomers()
//        if (products.isEmpty() || customers.isEmpty()) return
//
//        val quantities = listOf(1.0, 2.0, 3.0, 1.0, 2.0)
//
//        for (i in 0 until 20) {
//            val product = products[i % products.size]
//            val customer = customers[i % customers.size]
//            val qty = quantities[i % quantities.size]
//
//            val item = SaleItemInput(product = ProductRef(id = product.id), quantity = qty)
//            val request = SaleRequest(
//                items = listOf(item),
//                customer = CustomerRef(id = customer.id),
//                source = InputSource.MANUAL,
//            )
//
//            if (i % 2 == 0) {
//                repo.sales.recordSale(request)
//            } else {
//                repo.sales.recordCreditSale(request.copy(amountPaid = 0.0))
//            }
//        }
//
//        // Create some payment ledger entries.
//        for (i in 0 until 10) {
//            val customer = customers[i % customers.size]
//            repo.ledger.recordPayment(
//                PaymentRequest(
//                    customer = CustomerRef(id = customer.id),
//                    amount = 100.0,
//                    method = PaymentMethod.CASH,
//                    source = InputSource.MANUAL,
//                ),
//            )
//        }
//    }
//}



package com.munshi_ai.data.seed

import com.munshi_ai.data.repository.CustomerRef
import com.munshi_ai.data.repository.InputSource
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.PaymentMethod
import com.munshi_ai.data.repository.PaymentRequest
import com.munshi_ai.data.repository.ProductRef
import com.munshi_ai.data.repository.SaleItemInput
import com.munshi_ai.data.repository.SaleRequest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.random.Random

object TransactionSeeder {

    private const val SALES_COUNT = 600
    private const val PAYMENT_COUNT = 50
    private const val DATE_RANGE_DAYS = 180
    private const val MIN_PRODUCTS_PER_RECEIPT = 2
    private const val MAX_PRODUCTS_PER_RECEIPT = 8

    private val quantities = listOf(1.0, 2.0, 3.0, 1.0, 2.0)

    fun seedIfEmpty(repo: MunshiRepository) {
        if (repo.sales.listTransactions().isNotEmpty()) return

        val products = repo.products.listProducts()
        val customers = repo.customers.listCustomers()

        if (products.size < 2 || customers.isEmpty()) return

        val now = System.currentTimeMillis()
        val start = now - DATE_RANGE_DAYS * 24L * 60 * 60 * 1000

        val dateFormat = SimpleDateFormat(
            "yyyy-MM-dd HH:mm:ss",
            Locale.US
        ).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        fun randomTimestamp(): String {
            val time = Random.nextLong(start, now + 1)
            return dateFormat.format(Date(time))
        }

        for (i in 0 until SALES_COUNT) {
            val customer = customers[i % customers.size]
            val productCountRange = MAX_PRODUCTS_PER_RECEIPT - MIN_PRODUCTS_PER_RECEIPT + 1
            val itemCount = MIN_PRODUCTS_PER_RECEIPT + (i % productCountRange)
            val items = (0 until itemCount).map { offset ->
                val product = products[(i + offset) % products.size]
                SaleItemInput(
                    product = ProductRef(id = product.id),
                    quantity = quantities[(i + offset) % quantities.size],
                )
            }

            val request = SaleRequest(
                items = items,
                customer = CustomerRef(id = customer.id),
                source = InputSource.MANUAL
            )

            val timestamp = randomTimestamp()

            if (i % 2 == 0) {
                repo.sales.recordSaleAt(request, timestamp)
            } else {
                repo.sales.recordCreditSaleAt(
                    request.copy(amountPaid = 0.0),
                    timestamp
                )
            }
        }

        for (i in 0 until PAYMENT_COUNT) {
            val customer = customers[i % customers.size]

            repo.ledger.recordPaymentAt(
                PaymentRequest(
                    customer = CustomerRef(id = customer.id),
                    amount = 100.0,
                    method = PaymentMethod.CASH,
                    source = InputSource.MANUAL
                ),
                randomTimestamp()
            )
        }
    }
}

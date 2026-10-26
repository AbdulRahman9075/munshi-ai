package com.munshi_ai.command

import com.munshi_ai.data.repository.RepoResult

/**
 * The controller's only way into the app's data: one function per intent. Arguments are already
 * format-checked. Each function returns the repository's result (Success data goes to the UI as-is).
 * The real implementation is MunshiCommandRepositoryAdapter.
 */
interface CommandRepositoryAdapter {

    /** [customer] null = cash sale. */
    fun makeSale(product: String, quantity: Double, unit: String, customer: String?): RepoResult<Any?>

    /** Creates a new product with an opening stock of [quantity]. */
    fun addProduct(product: String, unit: String, sellPrice: Double, costPrice: Double, quantity: Double): RepoResult<Any?>

    fun checkStock(product: String): RepoResult<Any?>

    fun checkBalance(customer: String): RepoResult<Any?>

    fun recordPayment(customer: String, amount: Double): RepoResult<Any?>

    fun addStock(product: String, quantity: Double, unit: String): RepoResult<Any?>

    fun salesReport(period: String): RepoResult<Any?>
}

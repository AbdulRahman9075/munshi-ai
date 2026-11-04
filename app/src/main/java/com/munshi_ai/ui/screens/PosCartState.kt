package com.munshi_ai.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.munshi_ai.data.repository.CustomerInfo
import com.munshi_ai.data.repository.ProductInfo

/** One product in the cart. [product] is the copy read from the database when it was added. */
data class CartLine(val product: ProductInfo, val quantity: Double) {
    val lineTotal: Double get() = Math.round(product.sellingPrice * quantity * 100.0) / 100.0
}

enum class PaymentMode { CASH, CREDIT }

/**
 * The sale being built. It lives in the app shell, so the cart is kept when the user
 * switches to another tab and comes back.
 */
class PosCartState {
    var lines by mutableStateOf(listOf<CartLine>())
        private set
    var customer by mutableStateOf<CustomerInfo?>(null)
    var mode by mutableStateOf(PaymentMode.CASH)
    var discountText by mutableStateOf("")
    var amountPaidText by mutableStateOf("")

    val itemCount: Int get() = lines.size
    val subtotal: Double get() = Math.round(lines.sumOf { it.lineTotal } * 100.0) / 100.0

    fun quantityOf(productId: Long): Double = lines.firstOrNull { it.product.id == productId }?.quantity ?: 0.0

    /** Adds one more unit (or [step]) of the product, never going above the stock on hand. Returns false if stock does not allow it. */
    fun add(product: ProductInfo, step: Double = 1.0): Boolean {
        val existing = lines.firstOrNull { it.product.id == product.id }
        val newQuantity = (existing?.quantity ?: 0.0) + step
        if (newQuantity > product.stockQuantity) return false
        lines = if (existing == null) {
            lines + CartLine(product, newQuantity)
        } else {
            lines.map { if (it.product.id == product.id) CartLine(product, newQuantity) else it }
        }
        return true
    }

    fun setQuantity(productId: Long, quantity: Double) {
        lines = if (quantity <= 0.0) {
            lines.filter { it.product.id != productId }
        } else {
            lines.map { if (it.product.id == productId) it.copy(quantity = quantity) else it }
        }
    }

    fun remove(productId: Long) {
        lines = lines.filter { it.product.id != productId }
    }

    fun clear() {
        lines = emptyList()
        customer = null
        mode = PaymentMode.CASH
        discountText = ""
        amountPaidText = ""
    }
}

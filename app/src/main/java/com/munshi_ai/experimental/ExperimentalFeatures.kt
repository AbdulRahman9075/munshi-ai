package com.munshi_ai.experimental

data class ExperimentalFeature(val key: String, val title: String, val description: String)

object ExperimentalOptions {
    const val MODEL = "experimental.v4.enabled"
    const val BASKETS = "experimental.v4.baskets"
    const val CUSTOMERS = "experimental.v4.multipleCustomers"
    const val MIXED = "experimental.v4.mixedPayments"
    const val PRICES = "experimental.v4.prices"
    const val QUOTES = "experimental.v4.quotes"
    const val REFUNDS = "experimental.v4.refunds"
    const val EXCHANGES = "experimental.v4.exchanges"
    const val REVERSALS = "experimental.v4.reversals"
    const val UNDO = "experimental.v4.undo"
    val all = listOf(
        ExperimentalFeature(MODEL, "New v4 model", "Use the new model and its structured clarification and preview responses."),
        ExperimentalFeature(BASKETS, "Multi-item bills and totals", "Keep several products and a shared total on one bill."),
        ExperimentalFeature(CUSTOMERS, "Multiple customers", "Handle separate customer transactions in one command."),
        ExperimentalFeature(MIXED, "Cash and credit together", "Record a bill paid partly now and partly on khata."),
        ExperimentalFeature(PRICES, "Selling and cost prices", "Change catalog prices or explicitly override sale-line prices."),
        ExperimentalFeature(QUOTES, "Money-based quotes", "Calculate what a stated budget buys without recording a sale."),
        ExperimentalFeature(REFUNDS, "Full and partial refunds", "Return original receipt items or make a money-only adjustment."),
        ExperimentalFeature(EXCHANGES, "Exchanges", "Link a return and replacement sale in one transaction."),
        ExperimentalFeature(REVERSALS, "Void and payment reversal", "Reverse an eligible posted sale or debt payment."),
        ExperimentalFeature(UNDO, "Undo recent changes", "Preview reversal of the last eligible change in this assistant session."),
    )
}

data class ExperimentalFeatures(val values: Map<String, Boolean>) {
    val modelEnabled get() = enabled(ExperimentalOptions.MODEL)
    fun enabled(key: String) = values[key] == true
    fun require(key: String) {
        require(modelEnabled && enabled(key)) {
            "Turn on '${ExperimentalOptions.all.first { it.key == key }.title}' in Settings → Experimental."
        }
    }
    companion object {
        fun from(values: Map<String, String>) = ExperimentalFeatures(
            ExperimentalOptions.all.associate { it.key to (values[it.key] == "true") },
        )
    }
}

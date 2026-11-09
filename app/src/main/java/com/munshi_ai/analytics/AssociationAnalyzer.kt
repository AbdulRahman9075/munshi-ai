package com.munshi_ai.analytics

import kotlin.math.ceil
import kotlin.math.max

/**
 * "Bought together" suggestions from FP-Growth. Refuses to guess when there is too little purchase history:
 * [Associations.Insufficient] carries the message the UI should show instead of recommendations.
 */
internal object AssociationAnalyzer {

    private const val MAX_SUGGESTIONS = 30

    fun relatedProducts(baskets: List<Basket>, products: List<ProductInfo>, cfg: AnalyticsConfig): Associations<RelatedProduct> {
        val sets = baskets.map { it.items }.filter { it.isNotEmpty() }
        insufficiency(sets, cfg)?.let { return it }

        val byId = products.associateBy { it.id }
        val mined = mine(sets, cfg)
        val best = HashMap<Int, Rule>()
        for (rule in mined.rules) {
            val current = best[rule.consequent]
            if (current == null || rule.lift > current.lift || (rule.lift == current.lift && rule.confidence > current.confidence)) {
                best[rule.consequent] = rule
            }
        }

        val suggestions = best.values.mapNotNull { rule ->
            val product = byId[mined.ids[rule.consequent]] ?: return@mapNotNull null
            val status = product.stockStatus()
            RelatedProduct(
                productId = product.id,
                name = product.name,
                stockStatus = status,
                boughtWith = rule.antecedent.mapNotNull { byId[mined.ids[it]]?.name },
                support = rule.support.r3(),
                confidence = rule.confidence.r3(),
                lift = rule.lift.r2(),
                worthStocking = status != StockStatus.IN_STOCK,
            )
        }.sortedWith(
            compareByDescending<RelatedProduct> { it.worthStocking }.thenByDescending { it.lift }.thenByDescending { it.confidence }.thenBy { it.name },
        ).take(MAX_SUGGESTIONS)

        return Associations.Available(suggestions, sets.size)
    }

    fun relatedCategories(
        baskets: List<Basket>,
        products: List<ProductInfo>,
        categoryNames: Map<Long, String>,
        cfg: AnalyticsConfig,
    ): Associations<RelatedCategory> {
        val categoryOf = products.filter { it.categoryId != null }.associate { it.id to it.categoryId!! }
        val sets = baskets
            .map { b -> b.items.mapNotNull { categoryOf[it] }.toSet() }
            .filter { it.isNotEmpty() }
        insufficiency(sets, cfg)?.let { return it }
        if (categoryOf.values.toSet().size < 2) {
            return Associations.Insufficient(
                "Insufficient purchasing data: at least two product categories are needed to find related categories.",
                sets.size, sets.count { it.size >= 2 },
            )
        }

        val mined = mine(sets, cfg)
        val best = HashMap<Int, Rule>()
        for (rule in mined.rules) {
            val current = best[rule.consequent]
            if (current == null || rule.lift > current.lift || (rule.lift == current.lift && rule.confidence > current.confidence)) {
                best[rule.consequent] = rule
            }
        }

        val suggestions = best.values.mapNotNull { rule ->
            val categoryId = mined.ids[rule.consequent]
            val name = categoryNames[categoryId] ?: return@mapNotNull null
            val members = products.filter { it.categoryId == categoryId && it.isActive }
            RelatedCategory(
                categoryId = categoryId,
                name = name,
                boughtWith = rule.antecedent.mapNotNull { categoryNames[mined.ids[it]] },
                support = rule.support.r3(),
                confidence = rule.confidence.r3(),
                lift = rule.lift.r2(),
                activeProducts = members.size,
                productsLowOrOut = members.count { it.stockStatus() != StockStatus.IN_STOCK },
            )
        }.sortedWith(compareByDescending<RelatedCategory> { it.lift }.thenByDescending { it.confidence }.thenBy { it.name })
            .take(MAX_SUGGESTIONS)

        return Associations.Available(suggestions, sets.size)
    }

    // ------------------------------------------------------------ internals

    private class Mined(val ids: List<Long>, val rules: List<Rule>)

    private fun insufficiency(sets: List<Set<Long>>, cfg: AnalyticsConfig): Associations.Insufficient? {
        val multi = sets.count { it.size >= 2 }
        if (sets.size >= cfg.minBaskets && multi >= cfg.minMultiItemBaskets) return null
        return Associations.Insufficient(
            "Insufficient purchasing data: ${sets.size} sale(s) in the last ${cfg.basketHistoryDays} days, $multi with two or more " +
                "different items. At least ${cfg.minBaskets} sales, ${cfg.minMultiItemBaskets} of them with two or more items, are " +
                "needed before related products can be suggested.",
            sets.size, multi,
        )
    }

    private fun mine(sets: List<Set<Long>>, cfg: AnalyticsConfig): Mined {
        val ids = sets.flatten().distinct().sorted()
        val index = HashMap<Long, Int>()
        ids.forEachIndexed { i, id -> index[id] = i }
        val baskets = sets.map { s -> s.map { index.getValue(it) }.toIntArray() }
        val minCount = max(2, ceil(cfg.minSupportFraction * baskets.size).toInt())
        val itemsets = FpGrowth.mine(baskets, minCount, maxLen = 3)
        return Mined(ids, Rules.from(itemsets, cfg.minConfidence, cfg.minLift))
    }
}

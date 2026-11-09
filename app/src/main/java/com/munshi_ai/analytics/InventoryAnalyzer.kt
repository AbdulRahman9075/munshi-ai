package com.munshi_ai.analytics

import kotlin.math.ceil
import kotlin.math.max

/**
 * Reorder point + safety stock, per active product.
 *
 *   demand over lead time   D_L  = forecast total for the next L days            (L = lead time)
 *   statistical safety      SS   = z(serviceLevel) x forecast error over L days
 *   safety stock            max(SS, shopkeeper's minimum stock)
 *   reorder point           ROP  = D_L + safety stock
 *   order-up-to level       ROP + max(D_R, minimum stock)                        (R = review period)
 *   recommended quantity    order-up-to level - current stock, rounded up to the unit
 *   stockout date           first day on which cumulative expected demand reaches the current stock
 *
 * Demand comes from [ForecastEngine] (ETS, or Croston/SBA for sparse products).
 */
internal object InventoryAnalyzer {

    /** Units sold in fractions; everything else is ordered in whole numbers. */
    private val FRACTIONAL_UNITS = setOf("kg", "litre", "liter", "l", "meter", "metre", "yard")

    fun analyze(h: History, products: List<ProductInfo>, cfg: AnalyticsConfig): InventoryIntelligence {
        val lead = cfg.leadTimeDays.coerceAtLeast(1)
        val review = cfg.reviewPeriodDays.coerceAtLeast(1)
        val searchDays = cfg.stockoutHorizonDays.coerceAtLeast(1)
        val horizon = max(searchDays, lead + review)
        val z = Normal.inverseCdf(cfg.serviceLevel.coerceIn(0.5, 0.999))
        val last = h.lastComplete

        val items = ArrayList<ReplenishmentItem>()
        for (p in products) {
            if (!p.isActive) continue
            val start = h.startIndex(p)
            val y: DoubleArray
            if (last < 0 || start > last) {
                y = DoubleArray(0)
            } else {
                val from = max(start, last - ForecastBuilder.BULK_HISTORY_CAP + 1)
                val q = h.qtyOf(p.id)
                y = DoubleArray(last - from + 1) { max(0.0, q[from + it]) }
            }
            val f = ForecastEngine.forecast(y, horizon, cfg, allowIntermittent = true)

            val demandLead = f.sum(0, lead - 1)
            val demandReview = f.sum(lead, lead + review - 1)
            val statisticalSafety = z * f.sdOfSum(0, lead - 1)
            val safety = max(statisticalSafety, p.minStock)
            val reorderPoint = demandLead + safety
            val orderUpTo = reorderPoint + max(demandReview, p.minStock)
            val avgDaily = f.sum(0, lead + review - 1) / (lead + review)

            val stockoutDay = stockoutDay(p.stock, f.mean, searchDays, avgDaily)
            val urgency = urgency(p, avgDaily, reorderPoint, demandReview, stockoutDay)
            val quantity = if (urgency == Urgency.OUT_OF_STOCK || urgency == Urgency.ORDER_NOW || urgency == Urgency.ORDER_SOON) {
                roundUpQuantity(orderUpTo - p.stock, p.unit)
            } else {
                0.0
            }

            items += ReplenishmentItem(
                productId = p.id,
                name = p.name,
                unit = p.unit,
                categoryName = p.categoryName,
                currentStock = p.stock.r3(),
                minStock = p.minStock.r3(),
                averageDailyDemand = avgDaily.r3(),
                demandMethod = f.method,
                confidence = f.confidence,
                leadTimeDays = lead,
                safetyStock = safety.r3(),
                reorderPoint = reorderPoint.r3(),
                orderUpToLevel = orderUpTo.r3(),
                recommendedOrderQuantity = quantity,
                daysOfCover = if (avgDaily > 0.0) (p.stock / avgDaily).r2() else null,
                estimatedStockoutDate = stockoutDay?.let { DateUtil.format(h.today + it) },
                daysUntilStockout = stockoutDay,
                urgency = urgency,
            )
        }

        val sorted = items.sortedWith(
            compareBy<ReplenishmentItem> { it.urgency.ordinal }
                .thenBy { it.daysUntilStockout ?: Int.MAX_VALUE }
                .thenBy { it.name },
        )
        val toOrder = sorted.filter {
            (it.urgency == Urgency.OUT_OF_STOCK || it.urgency == Urgency.ORDER_NOW || it.urgency == Urgency.ORDER_SOON) &&
                it.recommendedOrderQuantity > 0.0
        }

        return InventoryIntelligence(
            asOfDate = DateUtil.format(h.today),
            leadTimeDays = lead,
            reviewPeriodDays = review,
            serviceLevel = cfg.serviceLevel,
            items = sorted,
            stockoutPredictions = sorted.filter { it.estimatedStockoutDate != null }
                .sortedWith(compareBy<ReplenishmentItem> { it.daysUntilStockout }.thenBy { it.name }),
            lowStock = sorted.filter { it.currentStock <= it.minStock },
            reorderRecommendations = toOrder,
            categories = categories(sorted, toOrder, products.filter { it.categoryName != null && it.categoryId != null }.associate { it.categoryName!! to it.categoryId!! }),
        )
    }

    // ------------------------------------------------------------ internals

    /** Days from today until the stock is used up (0 = today), or null if not within [searchDays] or no demand. */
    private fun stockoutDay(stock: Double, mean: DoubleArray, searchDays: Int, avgDaily: Double): Int? {
        if (avgDaily <= 0.0) return null
        if (stock <= 0.0) return 0
        var cumulative = 0.0
        for (d in 0 until minOf(searchDays, mean.size)) {
            cumulative += mean[d]
            if (cumulative >= stock) return d
        }
        return null
    }

    private fun urgency(p: ProductInfo, avgDaily: Double, reorderPoint: Double, demandReview: Double, stockoutDay: Int?): Urgency = when {
        p.stock <= 0.0 -> if (avgDaily > 0.0 || p.minStock > 0.0) Urgency.OUT_OF_STOCK else Urgency.OK
        avgDaily <= 0.0 && p.minStock <= 0.0 -> Urgency.OK
        p.stock <= reorderPoint -> Urgency.ORDER_NOW
        p.stock <= reorderPoint + demandReview -> Urgency.ORDER_SOON
        stockoutDay != null -> Urgency.WATCH
        else -> Urgency.OK
    }

    private fun roundUpQuantity(quantity: Double, unit: String): Double {
        if (quantity <= 0.0) return 0.0
        val step = if (unit.trim().lowercase() in FRACTIONAL_UNITS) 0.1 else 1.0
        return (ceil(quantity / step - 1e-9) * step).r3()
    }

    private fun categories(
        items: List<ReplenishmentItem>,
        toOrder: List<ReplenishmentItem>,
        idByName: Map<String, Long>,
    ): List<CategoryReplenishment> {
        val orderIds = toOrder.map { it.productId }.toSet()
        return items.groupBy { it.categoryName }
            .map { (category, members) ->
                CategoryReplenishment(
                    categoryId = category?.let { idByName[it] },
                    name = category ?: "Uncategorized",
                    activeProducts = members.size,
                    productsToReplenish = members.count { it.productId in orderIds },
                    urgentProducts = members.count { it.urgency == Urgency.OUT_OF_STOCK || it.urgency == Urgency.ORDER_NOW },
                )
            }
            .sortedWith(compareByDescending<CategoryReplenishment> { it.urgentProducts }.thenByDescending { it.productsToReplenish }.thenBy { it.name })
    }
}

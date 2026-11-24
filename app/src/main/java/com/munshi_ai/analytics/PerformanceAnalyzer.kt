package com.munshi_ai.analytics

import kotlin.math.max
import kotlin.math.min

/**
 * Best / worst products and categories, slow movers, declining demand and ABC-XYZ.
 *
 * All figures use complete days only (up to yesterday). Active products only; returns are netted off.
 * Revenue and profit are line totals (header discounts are not spread over products).
 */
internal object PerformanceAnalyzer {

    private const val MIN_WEEKS_FOR_XYZ = 4
    private const val MIN_PREVIOUS_SALES_DAYS_FOR_DECLINE = 3

    /** One product or category with its daily arrays, before ABC/XYZ and shares are known. */
    private class Raw(
        val id: Long?,
        val name: String,
        val categoryName: String?,
        val unit: String?,
        val stock: Double?,
        val start: Int,
        val qty: DoubleArray?,
        val rev: DoubleArray,
        val prof: DoubleArray,
    ) {
        var quantity: Double? = if (qty != null) 0.0 else null
        var revenue = 0.0
        var profit = 0.0
        var salesDays = 0
        var frequency = 0.0
        var salesDays30 = 0
        var recentQty: Double? = if (qty != null) 0.0 else null
        var previousQty: Double? = if (qty != null) 0.0 else null
        var previousSalesDays = 0
        var qtyGrowth: Double? = null
        var revGrowth: Double? = null
        var xyz: XyzClass? = null
        var abc: AbcClass = AbcClass.C
        var movement: MovementClass = MovementClass.NONE
        var ageDays = 0
    }

    fun analyze(h: History, products: List<ProductInfo>, cfg: AnalyticsConfig): PerformanceReport {
        val end = h.lastComplete
        if (end < 0) throw AnalyticsException(AnalyticsError.NO_SALES_HISTORY, "There is no sales history yet.")
        val shopStart = h.shopStartIndex()
        if (shopStart < 0 || shopStart > end) {
            throw AnalyticsException(AnalyticsError.NO_SALES_HISTORY, "There is no sales history yet.")
        }

        val window = cfg.performanceWindowDays.coerceIn(7, end + 1)
        val effectiveWindow = min(window, end - shopStart + 1)
        val windowStart = end - effectiveWindow + 1

        val active = products.filter { it.isActive }
        val productRaws = active.mapNotNull { p ->
            val start = h.startIndex(p)
            if (start > end) null
            else Raw(p.id, p.name, p.categoryName, p.unit, p.stock, start, h.qtyOf(p.id), h.revenueOf(p.id), h.profitOf(p.id))
        }

        // categories: sum the arrays of their active products (id null = uncategorized)
        val categoryRaws = ArrayList<Raw>()
        val byCategory = LinkedHashMap<Long?, MutableList<Pair<ProductInfo, Raw>>>()
        val infoById = active.associateBy { it.id }
        for (raw in productRaws) {
            val info = infoById.getValue(raw.id!!)
            byCategory.getOrPut(info.categoryId) { mutableListOf() } += info to raw
        }
        for ((categoryId, members) in byCategory) {
            val len = h.size
            val r = DoubleArray(len)
            val g = DoubleArray(len)
            var start = Int.MAX_VALUE
            for ((_, m) in members) {
                for (i in 0 until len) { r[i] += m.rev[i]; g[i] += m.prof[i] }
                start = min(start, m.start)
            }
            val name = members.first().first.categoryName ?: "Uncategorized"
            // Categories combine different product units, so only monetary series are aggregated.
            categoryRaws += Raw(categoryId, name, null, null, null, start, null, r, g)
        }

        for (raw in productRaws) measure(raw, end, windowStart, cfg)
        for (raw in categoryRaws) measure(raw, end, windowStart, cfg)
        assignAbc(productRaws, cfg)
        assignAbc(categoryRaws, cfg)

        val productItems = toItems(productRaws)
        val categoryItems = toItems(categoryRaws)

        val grace = cfg.newProductGraceDays
        val productByKey = productRaws.zip(productItems)
        val categoryByKey = categoryRaws.zip(categoryItems)

        fun eligible(pairs: List<Pair<Raw, PerformanceItem>>) = pairs.filter { it.first.ageDays >= grace }.map { it.second }

        val slow = productByKey
            .filter { (raw, item) -> raw.ageDays >= grace && (item.movement == MovementClass.SLOW || item.movement == MovementClass.NONE) }
            .map { it.second }
            .sortedWith(compareBy<PerformanceItem> { it.salesFrequency }.thenByDescending { it.currentStock ?: 0.0 }.thenBy { it.name })

        fun declining(pairs: List<Pair<Raw, PerformanceItem>>) = pairs
            .filter { (raw, item) ->
                val g = item.revenueGrowthPercent
                g != null && g <= cfg.decliningThresholdPercent && raw.previousSalesDays >= MIN_PREVIOUS_SALES_DAYS_FOR_DECLINE
            }
            .map { it.second }
            .sortedBy { it.revenueGrowthPercent }

        return PerformanceReport(
            fromDate = DateUtil.format(h.dayOf(windowStart)),
            toDate = DateUtil.format(h.dayOf(end)),
            windowDays = effectiveWindow,
            products = productItems.sortedByDescending { it.revenue },
            categories = categoryItems.sortedByDescending { it.revenue },
            bestProducts = best(productItems, cfg.topN),
            worstProducts = worst(eligible(productByKey), cfg.topN),
            bestCategories = best(categoryItems, cfg.topN),
            worstCategories = worst(eligible(categoryByKey), cfg.topN),
            slowMovingProducts = slow,
            decliningProducts = declining(productByKey),
            decliningCategories = declining(categoryByKey),
            abcXyzProducts = matrix(productRaws),
            abcXyzCategories = matrix(categoryRaws),
        )
    }

    // ------------------------------------------------------------ measuring

    private fun measure(raw: Raw, end: Int, windowStart: Int, cfg: AnalyticsConfig) {
        raw.ageDays = max(0, end - raw.start + 1)
        val ws = max(windowStart, raw.start)

        val qty = raw.qty
        for (i in ws..end) {
            if (qty != null) raw.quantity = (raw.quantity ?: 0.0) + qty[i]
            raw.revenue += raw.rev[i]
            raw.profit += raw.prof[i]
            val sold = if (qty != null) qty[i] > 0.0 else raw.rev[i] > 0.0 || raw.prof[i] != 0.0
            if (sold) raw.salesDays++
        }

        // frequency over the last 30 days (or the product's age when younger)
        val from30 = max(end - 29, raw.start)
        for (i in from30..end) {
            val sold = if (qty != null) qty[i] > 0.0 else raw.rev[i] > 0.0 || raw.prof[i] != 0.0
            if (sold) raw.salesDays30++
        }
        val span30 = max(1, end - from30 + 1)
        raw.frequency = raw.salesDays30.toDouble() / span30
        raw.movement = when {
            raw.salesDays30 == 0 -> MovementClass.NONE
            raw.frequency >= 0.5 -> MovementClass.FAST
            raw.frequency <= 0.2 -> MovementClass.SLOW
            else -> MovementClass.NORMAL
        }

        // growth: last trendWindow days vs the trendWindow days before (needs a full 2x window of age)
        val tw = cfg.trendWindowDays.coerceAtLeast(7)
        if (qty != null) {
            for (i in max(end - tw + 1, raw.start)..end) raw.recentQty = (raw.recentQty ?: 0.0) + qty[i]
        }
        if (raw.ageDays >= 2 * tw) {
            var recentRev = 0.0
            var previousRev = 0.0
            for (i in end - tw + 1..end) recentRev += raw.rev[i]
            for (i in end - 2 * tw + 1..end - tw) {
                if (qty != null) raw.previousQty = (raw.previousQty ?: 0.0) + qty[i]
                previousRev += raw.rev[i]
                val sold = if (qty != null) qty[i] > 0.0 else raw.rev[i] > 0.0 || raw.prof[i] != 0.0
                if (sold) raw.previousSalesDays++
            }
            if (qty != null) raw.qtyGrowth = growth(raw.recentQty ?: 0.0, raw.previousQty ?: 0.0)
            raw.revGrowth = growth(recentRev, previousRev)
        }

        raw.xyz = xyzOf(qty ?: raw.rev, ws, end, cfg)
    }

    private fun growth(recent: Double, previous: Double): Double? =
        if (previous > 0.0) ((recent - previous) / previous * 100.0).r2() else null

    /** Coefficient of variation of weekly demand: X steady, Y variable, Z erratic. Null with under 4 full weeks. */
    private fun xyzOf(qty: DoubleArray, from: Int, end: Int, cfg: AnalyticsConfig): XyzClass? {
        val weeks = (end - from + 1) / 7
        if (weeks < MIN_WEEKS_FOR_XYZ) return null
        val totals = DoubleArray(weeks) { k ->
            var s = 0.0
            val blockEnd = end - 7 * k
            for (i in blockEnd - 6..blockEnd) s += max(0.0, qty[i])
            s
        }
        val mean = Stats.mean(totals)
        if (mean <= 0.0) return XyzClass.Z
        val cv = Stats.stdev(totals) / mean
        return when {
            cv <= cfg.xyzXMax -> XyzClass.X
            cv <= cfg.xyzYMax -> XyzClass.Y
            else -> XyzClass.Z
        }
    }

    // ------------------------------------------------------------ ABC

    /** A: items making the first 80% of revenue, B: the next 15%, C: the rest (and everything with no revenue). */
    private fun assignAbc(raws: List<Raw>, cfg: AnalyticsConfig) {
        val total = raws.sumOf { max(0.0, it.revenue) }
        var cumulativeBefore = 0.0
        for (raw in raws.sortedWith(compareByDescending<Raw> { it.revenue }.thenBy { it.name })) {
            val r = max(0.0, raw.revenue)
            raw.abc = when {
                total <= 0.0 || r <= 0.0 -> AbcClass.C
                cumulativeBefore / total < cfg.abcAThreshold -> AbcClass.A
                cumulativeBefore / total < cfg.abcBThreshold -> AbcClass.B
                else -> AbcClass.C
            }
            cumulativeBefore += r
        }
    }

    private fun matrix(raws: List<Raw>): List<AbcXyzCell> {
        val cells = ArrayList<AbcXyzCell>()
        for (abc in AbcClass.values()) {
            for (xyz in listOf<XyzClass?>(XyzClass.X, XyzClass.Y, XyzClass.Z, null)) {
                val members = raws.filter { it.abc == abc && it.xyz == xyz }
                if (members.isEmpty() && xyz == null) continue   // the "not enough data" column only when used
                cells += AbcXyzCell(abc, xyz, members.size, members.mapNotNull { it.id })
            }
        }
        return cells
    }

    // ------------------------------------------------------------ assembling

    private fun toItems(raws: List<Raw>): List<PerformanceItem> {
        val totalRevenue = raws.sumOf { max(0.0, it.revenue) }
        val totalProfit = raws.sumOf { max(0.0, it.profit) }
        return raws.map { raw ->
            PerformanceItem(
                id = raw.id,
                name = raw.name,
                categoryName = raw.categoryName,
                unit = raw.unit,
                quantity = raw.quantity?.r3(),
                revenue = raw.revenue.r2(),
                grossProfit = raw.profit.r2(),
                marginPercent = if (raw.revenue > 0.0) (raw.profit / raw.revenue * 100.0).r2() else null,
                revenueSharePercent = if (totalRevenue > 0.0) (max(0.0, raw.revenue) / totalRevenue * 100.0).r2() else 0.0,
                profitSharePercent = if (totalProfit > 0.0) (max(0.0, raw.profit) / totalProfit * 100.0).r2() else 0.0,
                salesDays = raw.salesDays,
                salesFrequency = raw.frequency.r3(),
                recentQuantity = raw.recentQty?.r3(),
                previousQuantity = raw.previousQty?.r3(),
                quantityGrowthPercent = raw.qtyGrowth,
                revenueGrowthPercent = raw.revGrowth,
                abc = raw.abc,
                xyz = raw.xyz,
                movement = raw.movement,
                currentStock = raw.stock?.r3(),
            )
        }
    }

    /** Top sellers by revenue and gross profit. */
    private fun best(items: List<PerformanceItem>, n: Int): RankedLists {
        val sold = items.filter { (it.quantity ?: it.revenue) > 0.0 }
        return RankedLists(
            byRevenue = sold.sortedWith(compareByDescending<PerformanceItem> { it.revenue }.thenBy { it.name }).take(n),
            byGrossProfit = sold.sortedWith(compareByDescending<PerformanceItem> { it.grossProfit }.thenBy { it.name }).take(n),
        )
    }

    /** Weakest items among those old enough to judge; ties are broken by the most stock sitting unsold. */
    private fun worst(items: List<PerformanceItem>, n: Int): RankedLists {
        fun ranked(key: (PerformanceItem) -> Double) = items
            .sortedWith(compareBy<PerformanceItem> { key(it) }.thenByDescending { it.currentStock ?: 0.0 }.thenBy { it.name })
            .take(n)
        return RankedLists(
            byRevenue = ranked { it.revenue },
            byGrossProfit = ranked { it.grossProfit },
        )
    }
}

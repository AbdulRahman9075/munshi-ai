package com.munshi_ai.analytics

import com.munshi_ai.data.db.MunshiDatabase
import kotlin.math.max

/**
 * The single entry point for the frontend. Every call is blocking (database reads plus model fitting), so run it
 * off the main thread, e.g. `withContext(Dispatchers.Default) { service.inventory() }`. It never throws: failures
 * come back as [AnalyticsResult.Failure].
 *
 *   val analytics = AnalyticsService(MunshiDatabase.getInstance(context))
 *
 * Page 1  - Sales forecast ........ salesForecast(), productForecast(), categoryForecast()
 *         - Product performance ... performance()
 * Page 2  - Inventory intelligence  inventory()
 *         - Business recommendations recommendations()
 *
 * The three heavy results are independent, so a screen that shows several can compute each once and pass them on:
 * `recommendations(inventory = inv, performance = perf)` reuses them instead of recomputing.
 */
class AnalyticsService(
    db: MunshiDatabase,
    private val config: AnalyticsConfig = AnalyticsConfig(),
) {
    private val source = AnalyticsDataSource(db)

    // ================================================================ 1. sales forecast

    /** Whole-shop expected quantity, revenue and gross profit for [period], with charts and a weekly/monthly breakdown. */
    fun salesForecast(period: ForecastPeriod = ForecastPeriod.NextWeek): AnalyticsResult<SalesForecast> = guarded {
        ForecastBuilder.shop(source.loadHistory(), period, config)
    }

    /** Expected demand, revenue and profit of one product. Sparse sellers use Croston/SBA, see [DemandForecast.method]. */
    fun productForecast(productId: Long, period: ForecastPeriod = ForecastPeriod.NextMonth): AnalyticsResult<DemandForecast> = guarded {
        val product = source.loadProducts().firstOrNull { it.id == productId }
            ?: throw AnalyticsException(AnalyticsError.NOT_FOUND, "Product $productId not found")
        val h = source.loadHistory()
        val last = h.lastComplete
        val start = h.startIndex(product)
        val usable = last >= 0 && start <= last
        fun slice(a: DoubleArray) = if (usable) a.copyOfRange(start, last + 1) else DoubleArray(0)
        ForecastBuilder.demand(
            target = TargetType.PRODUCT,
            id = product.id,
            name = product.name,
            unit = product.unit,
            qtyFull = slice(h.qtyOf(product.id)),
            revFull = slice(h.revenueOf(product.id)),
            profFull = slice(h.profitOf(product.id)),
            endDay = h.dayOf(max(last, 0)),
            today = h.today,
            period = period,
            cfg = config,
            historyCap = ForecastBuilder.HISTORY_CAP_SINGLE,
            fallbackUnitRevenue = product.sellingPrice,
            fallbackUnitProfit = product.sellingPrice - product.costPrice,
        )
    }

    /** Expected demand of a category (its products' units added together, so mixed units) with revenue and profit. */
    fun categoryForecast(categoryId: Long, period: ForecastPeriod = ForecastPeriod.NextMonth): AnalyticsResult<DemandForecast> = guarded {
        val name = source.categoryName(categoryId)
            ?: throw AnalyticsException(AnalyticsError.NOT_FOUND, "Category $categoryId not found")
        val members = source.loadProducts().filter { it.categoryId == categoryId }
        val h = source.loadHistory()
        val last = h.lastComplete
        val start = members.minOfOrNull { h.startIndex(it) } ?: Int.MAX_VALUE
        val usable = last >= 0 && start <= last
        fun total(get: (ProductInfo) -> DoubleArray): DoubleArray {
            if (!usable) return DoubleArray(0)
            val out = DoubleArray(last - start + 1)
            for (m in members) {
                val a = get(m)
                for (i in out.indices) out[i] += a[start + i]
            }
            return out
        }
        val active = members.filter { it.isActive }.ifEmpty { members }
        ForecastBuilder.demand(
            target = TargetType.CATEGORY,
            id = categoryId,
            name = name,
            unit = null,
            qtyFull = total { h.qtyOf(it.id) },
            revFull = total { h.revenueOf(it.id) },
            profFull = total { h.profitOf(it.id) },
            endDay = h.dayOf(max(last, 0)),
            today = h.today,
            period = period,
            cfg = config,
            historyCap = ForecastBuilder.HISTORY_CAP_SINGLE,
            fallbackUnitRevenue = if (active.isEmpty()) 0.0 else active.map { it.sellingPrice }.average(),
            fallbackUnitProfit = if (active.isEmpty()) 0.0 else active.map { it.sellingPrice - it.costPrice }.average(),
        )
    }

    // ================================================================ 2. product performance

    /** Best/worst products and categories, slow movers, declining demand and ABC-XYZ, over the configured window. */
    fun performance(): AnalyticsResult<PerformanceReport> = guarded {
        PerformanceAnalyzer.analyze(source.loadHistory(), source.loadProducts(), config)
    }

    // ================================================================ 3. inventory intelligence

    /** Reorder points, safety stock, recommended quantities, stockout dates and urgency for every active product. */
    fun inventory(): AnalyticsResult<InventoryIntelligence> = guarded {
        InventoryAnalyzer.analyze(source.loadHistory(), source.loadProducts(), config)
    }

    // ================================================================ 4. business recommendations

    /**
     * What to replenish, related products/categories (or "insufficient purchasing data"), declining demand and
     * overstock. Pass results you already computed to avoid recomputing them.
     */
    fun recommendations(
        inventory: InventoryIntelligence? = null,
        performance: PerformanceReport? = null,
    ): AnalyticsResult<BusinessRecommendations> = guarded {
        val products = source.loadProducts()
        val h = source.loadHistory()

        val perf = performance ?: try {
            PerformanceAnalyzer.analyze(h, products, config)
        } catch (e: AnalyticsException) {
            if (e.error == AnalyticsError.NO_SALES_HISTORY) null else throw e
        }
        val inv = inventory ?: InventoryAnalyzer.analyze(h, products, config)

        val baskets = source.loadBaskets(h.today, config.basketHistoryDays, config.mergeSameCustomerSameDay)
        val categoryNames = products.filter { it.categoryId != null && it.categoryName != null }
            .associate { it.categoryId!! to it.categoryName!! }

        BusinessRecommendations(
            asOfDate = DateUtil.format(h.today),
            replenishProducts = inv.reorderRecommendations,
            replenishCategories = inv.categories.filter { it.productsToReplenish > 0 },
            relatedProducts = AssociationAnalyzer.relatedProducts(baskets, products, config),
            relatedCategories = AssociationAnalyzer.relatedCategories(baskets, products, categoryNames, config),
            decliningDemand = RecommendationBuilder.decliningAlerts(perf),
            overstock = RecommendationBuilder.overstock(inv, perf, config),
        )
    }

    private inline fun <T> guarded(block: () -> T): AnalyticsResult<T> = try {
        AnalyticsResult.Success(block())
    } catch (e: AnalyticsException) {
        AnalyticsResult.Failure(e.error, e.message ?: e.error.name)
    } catch (e: Exception) {
        AnalyticsResult.Failure(AnalyticsError.DATABASE_ERROR, "Analytics failed: ${e.message ?: e.javaClass.simpleName}")
    }
}

/** Declining-demand and overstock rules shared by [AnalyticsService.recommendations]. */
internal object RecommendationBuilder {

    fun decliningAlerts(perf: PerformanceReport?): List<DecliningAlert> {
        if (perf == null) return emptyList()
        fun alert(item: PerformanceItem, isCategory: Boolean) = DecliningAlert(
            id = item.id,
            name = item.name,
            isCategory = isCategory,
            recentQuantity = item.recentQuantity,
            previousQuantity = item.previousQuantity,
            quantityGrowthPercent = item.quantityGrowthPercent ?: 0.0,
            revenueGrowthPercent = item.revenueGrowthPercent,
        )
        return (perf.decliningProducts.map { alert(it, false) } + perf.decliningCategories.map { alert(it, true) })
            .sortedBy { it.quantityGrowthPercent }
    }

    /**
     * Two kinds of overstock: stock covering more than cfg.overstockCoverDays of expected demand, and stock of
     * a product (old enough to judge) that did not sell at all in the performance window.
     */
    fun overstock(inv: InventoryIntelligence, perf: PerformanceReport?, cfg: AnalyticsConfig): List<OverstockWarning> {
        val out = ArrayList<OverstockWarning>()
        val seen = HashSet<Long>()

        for (item in inv.items) {
            val cover = item.daysOfCover ?: continue
            if (item.currentStock > 0.0 && cover > cfg.overstockCoverDays && item.confidence != Confidence.INSUFFICIENT_DATA) {
                val excess = item.currentStock - item.averageDailyDemand * cfg.overstockCoverDays
                out += OverstockWarning(
                    productId = item.productId,
                    name = item.name,
                    unit = item.unit,
                    currentStock = item.currentStock,
                    averageDailyDemand = item.averageDailyDemand,
                    daysOfCover = item.daysOfCover,
                    excessQuantity = excess.r3(),
                    reason = "Stock covers about ${cover.toInt()} days of expected demand (more than ${cfg.overstockCoverDays}).",
                )
                seen += item.productId
            }
        }

        if (perf != null) {
            for (item in perf.slowMovingProducts) {
                val id = item.id ?: continue
                val stock = item.currentStock ?: continue
                if (item.salesDays == 0 && stock > 0.0 && id !in seen) {
                    out += OverstockWarning(
                        productId = id,
                        name = item.name,
                        unit = item.unit ?: "",
                        currentStock = stock,
                        averageDailyDemand = 0.0,
                        daysOfCover = null,
                        excessQuantity = stock,
                        reason = "No sales in the last ${perf.windowDays} days.",
                    )
                }
            }
        }
        // no-sales items first (infinite cover), then the longest cover
        return out.sortedWith(compareByDescending<OverstockWarning> { it.daysOfCover ?: Double.MAX_VALUE }.thenBy { it.name })
    }
}

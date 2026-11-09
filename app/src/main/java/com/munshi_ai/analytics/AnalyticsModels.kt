package com.munshi_ai.analytics

// =====================================================================
// Everything the frontend needs: configuration, result wrapper, enums and result classes.
// All dates are local 'yyyy-MM-dd' strings. Money is in the shop currency (AppSetting currency).
// =====================================================================

/** Tunable settings. The defaults suit a small kiryana shop. */
data class AnalyticsConfig(
    // ---- inventory
    /** Days between placing an order and receiving stock. */
    val leadTimeDays: Int = 3,
    /** Days of demand one order should cover (how often the shopkeeper restocks). */
    val reviewPeriodDays: Int = 7,
    /** Probability of NOT running out during the lead time (drives safety stock). */
    val serviceLevel: Double = 0.95,
    /** How far ahead stockout dates are searched. */
    val stockoutHorizonDays: Int = 60,
    /** Stock that covers more days of expected demand than this is flagged as overstock. */
    val overstockCoverDays: Int = 60,

    // ---- performance
    /** History window used for rankings and ABC-XYZ. */
    val performanceWindowDays: Int = 90,
    /** Recent vs previous window used for growth/decline (needs 2x this many days of history). */
    val trendWindowDays: Int = 28,
    /** Quantity growth at or below this percentage counts as declining demand. */
    val decliningThresholdPercent: Double = -25.0,
    /** Products younger than this are not listed as worst performers. */
    val newProductGraceDays: Int = 14,
    val topN: Int = 10,
    /** ABC: cumulative revenue share limits for class A and class B. */
    val abcAThreshold: Double = 0.80,
    val abcBThreshold: Double = 0.95,
    /** XYZ: coefficient of variation of weekly demand limits for class X and class Y. */
    val xyzXMax: Double = 0.5,
    val xyzYMax: Double = 1.0,

    // ---- forecasting
    /** Fewer days of history than this gives only a simple average, flagged INSUFFICIENT_DATA. */
    val minHistoryDays: Int = 14,
    /** Syntetos-Boylan thresholds: average demand interval and squared coefficient of variation. */
    val intermittentAdi: Double = 1.32,
    val lumpyCv2: Double = 0.49,
    /** Croston/SBA is only used when at least this share of days have zero demand. */
    val intermittentZeroShare: Double = 0.5,

    // ---- related products (FP-Growth)
    val basketHistoryDays: Int = 180,
    val minBaskets: Int = 30,
    val minMultiItemBaskets: Int = 15,
    val minSupportFraction: Double = 0.02,
    val minConfidence: Double = 0.3,
    val minLift: Double = 1.1,
    /** Single-item sales by the same named customer on the same day are treated as one basket. */
    val mergeSameCustomerSameDay: Boolean = true,
)

enum class AnalyticsError { INVALID_INPUT, NOT_FOUND, NO_SALES_HISTORY, DATABASE_ERROR }

sealed class AnalyticsResult<out T> {
    data class Success<out T>(val value: T) : AnalyticsResult<T>()
    data class Failure(val error: AnalyticsError, val message: String) : AnalyticsResult<Nothing>()
}

// ---------------------------------------------------------------- enums

enum class ForecastMethod { ETS, CROSTON_SBA, MEAN_FALLBACK }

/** Syntetos-Boylan demand classes. INTERMITTENT and LUMPY (with many zero days) use Croston/SBA. */
enum class DemandPattern { SMOOTH, ERRATIC, INTERMITTENT, LUMPY, INSUFFICIENT_DATA }

enum class Confidence { HIGH, MEDIUM, LOW, INSUFFICIENT_DATA }

enum class TargetType { SHOP, PRODUCT, CATEGORY }

enum class AbcClass { A, B, C }

enum class XyzClass { X, Y, Z }

/** How often a product sold in the last 30 days: FAST >= half the days, SLOW <= one day in five, NONE = no sale. */
enum class MovementClass { FAST, NORMAL, SLOW, NONE }

/** Declared in priority order. */
enum class Urgency { OUT_OF_STOCK, ORDER_NOW, ORDER_SOON, WATCH, OK }

enum class StockStatus { NOT_STOCKED, OUT_OF_STOCK, LOW_STOCK, IN_STOCK }

// ---------------------------------------------------------------- forecast period

sealed class ForecastPeriod {
    /** The next 7 days, starting today. */
    object NextWeek : ForecastPeriod()

    /** The next 30 days. */
    object NextMonth : ForecastPeriod()

    /** The next 365 days. */
    object NextYear : ForecastPeriod()

    data class NextDays(val days: Int) : ForecastPeriod()

    /** Inclusive local dates, 'yyyy-MM-dd'. The start must not be before today. */
    data class DateRange(val startDate: String, val endDate: String) : ForecastPeriod()
}

// ---------------------------------------------------------------- shared pieces

/** Expected value with an 80% range. */
data class RangeEstimate(val expected: Double, val lower: Double, val upper: Double)

/**
 * One point of a "historical vs predicted" chart. History days have [actual] (and [fitted], the model's own
 * one-step estimate); future days have [forecast] with [lower]/[upper].
 */
data class ChartPoint(
    val date: String,
    val actual: Double? = null,
    val fitted: Double? = null,
    val forecast: Double? = null,
    val lower: Double? = null,
    val upper: Double? = null,
)

/** Expected totals for a slice of the forecast period (a week, or a calendar month for long periods). */
data class PeriodBucket(
    val label: String,
    val startDate: String,
    val endDate: String,
    val quantity: Double,
    val revenue: Double,
    val grossProfit: Double,
)

/** Croston/SBA components for sparse products. */
data class IntermittentStats(
    val averageDemandSize: Double,
    val averageIntervalDays: Double,
    val expectedDemandPerDay: Double,
    val usesSbaCorrection: Boolean,
)

// ---------------------------------------------------------------- 1. sales forecast

/** Whole-shop forecast. Quantity adds up all units sold (mixed units), so use revenue/profit for money questions. */
data class SalesForecast(
    val startDate: String,
    val endDate: String,
    val days: Int,
    val quantity: RangeEstimate,
    val revenue: RangeEstimate,
    val grossProfit: RangeEstimate,
    val breakdown: List<PeriodBucket>,
    val quantitySeries: List<ChartPoint>,
    val revenueSeries: List<ChartPoint>,
    val grossProfitSeries: List<ChartPoint>,
    val method: ForecastMethod,
    val confidence: Confidence,
    val historyDays: Int,
    val notes: List<String>,
)

/** Forecast for one product or one category. A category's quantity adds up its products' units. */
data class DemandForecast(
    val target: TargetType,
    val id: Long?,
    val name: String,
    val unit: String?,
    val startDate: String,
    val endDate: String,
    val days: Int,
    val quantity: RangeEstimate,
    val revenue: RangeEstimate,
    val grossProfit: RangeEstimate,
    val averageDailyDemand: Double,
    val method: ForecastMethod,
    val demandPattern: DemandPattern,
    val intermittent: IntermittentStats?,
    val confidence: Confidence,
    val historyDays: Int,
    val series: List<ChartPoint>,
    val notes: List<String>,
)

// ---------------------------------------------------------------- 2. product performance

/** One product (or category when [id] is a category id) over the performance window. */
data class PerformanceItem(
    val id: Long?,
    val name: String,
    val categoryName: String?,
    val unit: String?,
    val quantity: Double,
    val revenue: Double,
    val grossProfit: Double,
    val marginPercent: Double?,
    val revenueSharePercent: Double,
    val profitSharePercent: Double,
    val salesDays: Int,
    /** Share of the last 30 days (or of the product's age if younger) on which it sold. */
    val salesFrequency: Double,
    val recentQuantity: Double,
    val previousQuantity: Double,
    val quantityGrowthPercent: Double?,
    val revenueGrowthPercent: Double?,
    val abc: AbcClass,
    val xyz: XyzClass?,
    val movement: MovementClass,
    val currentStock: Double?,
)

/** Three separate rankings, as revenue, quantity and profit can disagree. */
data class RankedLists(
    val byRevenue: List<PerformanceItem>,
    val byQuantity: List<PerformanceItem>,
    val byGrossProfit: List<PerformanceItem>,
)

data class AbcXyzCell(
    val abc: AbcClass,
    /** Null when there are fewer than 4 full weeks of data to judge variability. */
    val xyz: XyzClass?,
    val count: Int,
    val itemIds: List<Long>,
)

data class PerformanceReport(
    val fromDate: String,
    val toDate: String,
    val windowDays: Int,
    val products: List<PerformanceItem>,
    val categories: List<PerformanceItem>,
    val bestProducts: RankedLists,
    val worstProducts: RankedLists,
    val bestCategories: RankedLists,
    val worstCategories: RankedLists,
    val slowMovingProducts: List<PerformanceItem>,
    val decliningProducts: List<PerformanceItem>,
    val decliningCategories: List<PerformanceItem>,
    val abcXyzProducts: List<AbcXyzCell>,
    val abcXyzCategories: List<AbcXyzCell>,
)

// ---------------------------------------------------------------- 3. inventory intelligence

data class ReplenishmentItem(
    val productId: Long,
    val name: String,
    val unit: String,
    val categoryName: String?,
    val currentStock: Double,
    /** The shopkeeper's own minimum stock level (Product.lowStockThreshold). */
    val minStock: Double,
    val averageDailyDemand: Double,
    val demandMethod: ForecastMethod,
    val confidence: Confidence,
    val leadTimeDays: Int,
    /** Larger of the statistical safety stock and [minStock]. */
    val safetyStock: Double,
    val reorderPoint: Double,
    /** Stock level an order should bring the product up to. */
    val orderUpToLevel: Double,
    val recommendedOrderQuantity: Double,
    val daysOfCover: Double?,
    /** Null if no stockout is expected within the search horizon. */
    val estimatedStockoutDate: String?,
    val daysUntilStockout: Int?,
    val urgency: Urgency,
)

data class CategoryReplenishment(
    val categoryId: Long?,
    val name: String,
    val activeProducts: Int,
    val productsToReplenish: Int,
    val urgentProducts: Int,
)

data class InventoryIntelligence(
    val asOfDate: String,
    val leadTimeDays: Int,
    val reviewPeriodDays: Int,
    val serviceLevel: Double,
    /** Every active product, most urgent first. */
    val items: List<ReplenishmentItem>,
    /** Products expected to run out, soonest first. */
    val stockoutPredictions: List<ReplenishmentItem>,
    /** Products at or below the shopkeeper's minimum stock. */
    val lowStock: List<ReplenishmentItem>,
    /** Products to order now or soon, with quantities. */
    val reorderRecommendations: List<ReplenishmentItem>,
    val categories: List<CategoryReplenishment>,
)

// ---------------------------------------------------------------- 4. business recommendations

data class DecliningAlert(
    val id: Long?,
    val name: String,
    val isCategory: Boolean,
    val recentQuantity: Double,
    val previousQuantity: Double,
    val quantityGrowthPercent: Double,
    val revenueGrowthPercent: Double?,
)

data class OverstockWarning(
    val productId: Long,
    val name: String,
    val unit: String,
    val currentStock: Double,
    val averageDailyDemand: Double,
    val daysOfCover: Double?,
    val excessQuantity: Double,
    val reason: String,
)

data class RelatedProduct(
    val productId: Long,
    val name: String,
    val stockStatus: StockStatus,
    /** The products it is often bought together with. */
    val boughtWith: List<String>,
    val support: Double,
    val confidence: Double,
    val lift: Double,
    /** True when it is out of stock, low, or no longer stocked. */
    val worthStocking: Boolean,
)

data class RelatedCategory(
    val categoryId: Long,
    val name: String,
    val boughtWith: List<String>,
    val support: Double,
    val confidence: Double,
    val lift: Double,
    val activeProducts: Int,
    val productsLowOrOut: Int,
)

/** Either enough purchase history to find combinations, or the reason there is not. */
sealed class Associations<out T> {
    data class Available<out T>(val suggestions: List<T>, val basketCount: Int) : Associations<T>()

    /** Show this message instead of recommendations ("insufficient purchasing data"). */
    data class Insufficient(
        val message: String,
        val basketCount: Int,
        val multiItemBaskets: Int,
    ) : Associations<Nothing>()
}

data class BusinessRecommendations(
    val asOfDate: String,
    val replenishProducts: List<ReplenishmentItem>,
    val replenishCategories: List<CategoryReplenishment>,
    val relatedProducts: Associations<RelatedProduct>,
    val relatedCategories: Associations<RelatedCategory>,
    val decliningDemand: List<DecliningAlert>,
    val overstock: List<OverstockWarning>,
)

package com.munshi_ai.ui.screens.analytics

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.munshi_ai.analytics.AnalyticsError
import com.munshi_ai.analytics.AnalyticsResult
import com.munshi_ai.analytics.AnalyticsService
import com.munshi_ai.analytics.BusinessRecommendations
import com.munshi_ai.analytics.DemandForecast
import com.munshi_ai.analytics.ForecastPeriod
import com.munshi_ai.analytics.InventoryIntelligence
import com.munshi_ai.analytics.PerformanceReport
import com.munshi_ai.analytics.SalesForecast
import com.munshi_ai.data.db.MunshiDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The state of one analytics result: not asked for yet, being calculated, ready, or failed with the backend's message. */
sealed interface Load<out T> {
    data object Idle : Load<Nothing>
    data object Loading : Load<Nothing>
    data class Ready<out T>(val value: T) : Load<T>
    data class Failed(val error: AnalyticsError, val message: String) : Load<Nothing>
}

/** Runs one blocking AnalyticsService call off the main thread and turns its result into a [Load]. */
private suspend fun <T> compute(block: () -> AnalyticsResult<T>): Load<T> =
    withContext(Dispatchers.Default) {
        when (val result = block()) {
            is AnalyticsResult.Success -> Load.Ready(result.value)
            is AnalyticsResult.Failure -> Load.Failed(result.error, result.message)
        }
    }

/**
 * Holds the results of the analytics backend for all analytics screens, so each heavy calculation is done once
 * and shared (the backend recommends this: `recommendations(inventory, performance)` reuses them).
 * The store only calls [AnalyticsService]; it does no analytics of its own.
 */
class AnalyticsStore(val service: AnalyticsService) {

    var weekForecast by mutableStateOf<Load<SalesForecast>>(Load.Idle)
        private set
    var monthForecast by mutableStateOf<Load<SalesForecast>>(Load.Idle)
        private set
    var inventory by mutableStateOf<Load<InventoryIntelligence>>(Load.Idle)
        private set
    var performance by mutableStateOf<Load<PerformanceReport>>(Load.Idle)
        private set
    var recommendations by mutableStateOf<Load<BusinessRecommendations>>(Load.Idle)
        private set

    /** When everything was last calculated (epoch millis); 0 = never. */
    var lastLoadedAt by mutableLongStateOf(0L)
        private set

    // Forecasts picked on the Forecast screen are remembered until the next refresh.
    private val shopForecasts = HashMap<String, SalesForecast>()
    private val demandForecasts = HashMap<String, DemandForecast>()

    /** Recalculates everything. Forecasts, inventory and performance run side by side; recommendations reuse them. */
    suspend fun loadAll() {
        shopForecasts.clear()
        demandForecasts.clear()
        weekForecast = Load.Loading
        monthForecast = Load.Loading
        inventory = Load.Loading
        performance = Load.Loading
        recommendations = Load.Loading
        coroutineScope {
            launch { weekForecast = compute { service.salesForecast(ForecastPeriod.NextWeek) } }
            launch { monthForecast = compute { service.salesForecast(ForecastPeriod.NextMonth) } }
            launch { inventory = compute { service.inventory() } }
            launch { performance = compute { service.performance() } }
        }
        val inventoryResult = (inventory as? Load.Ready)?.value
        val performanceResult = (performance as? Load.Ready)?.value
        recommendations = compute { service.recommendations(inventoryResult, performanceResult) }
        lastLoadedAt = System.currentTimeMillis()
    }

    /** Recalculates only when nothing was calculated yet or the numbers are older than [maxAgeMillis]. */
    suspend fun loadIfStale(maxAgeMillis: Long = 5 * 60_000L) {
        val age = System.currentTimeMillis() - lastLoadedAt
        if (lastLoadedAt == 0L || age > maxAgeMillis) loadAll()
    }

    suspend fun shopForecast(period: ForecastPeriod, cacheKey: String): Load<SalesForecast> {
        shopForecasts[cacheKey]?.let { return Load.Ready(it) }
        val result = compute { service.salesForecast(period) }
        if (result is Load.Ready) shopForecasts[cacheKey] = result.value
        return result
    }

    suspend fun productForecast(productId: Long, period: ForecastPeriod, cacheKey: String): Load<DemandForecast> {
        demandForecasts[cacheKey]?.let { return Load.Ready(it) }
        val result = compute { service.productForecast(productId, period) }
        if (result is Load.Ready) demandForecasts[cacheKey] = result.value
        return result
    }

    suspend fun categoryForecast(categoryId: Long, period: ForecastPeriod, cacheKey: String): Load<DemandForecast> {
        demandForecasts[cacheKey]?.let { return Load.Ready(it) }
        val result = compute { service.categoryForecast(categoryId, period) }
        if (result is Load.Ready) demandForecasts[cacheKey] = result.value
        return result
    }
}

/** One store for the whole app session, created the first time the analytics pages are needed. */
@Composable
fun rememberAnalyticsStore(): AnalyticsStore {
    val context: Context = LocalContext.current.applicationContext
    return remember { AnalyticsStore(AnalyticsService(MunshiDatabase.getInstance(context))) }
}

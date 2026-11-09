package com.munshi_ai.analytics

import kotlin.math.sqrt

internal class CrostonFit(
    val alpha: Double,
    val sba: Boolean,
    /** Average quantity sold on days that had demand. */
    val demandSize: Double,
    /** Average number of days between sales. */
    val intervalDays: Double,
    /** Expected demand per day (demandSize / intervalDays, bias-corrected for SBA). */
    val ratePerDay: Double,
    /** Root mean square of the one-step errors. */
    val sigma: Double,
)

/**
 * Croston's method and its Syntetos-Boylan Approximation (SBA) for products that sell on only some days.
 * Demand size and the interval between sales are smoothed separately; expected demand per day is their ratio.
 */
internal object Croston {

    private val ALPHAS = doubleArrayOf(0.05, 0.1, 0.2, 0.3)

    /** Syntetos-Boylan classification of a daily demand series. */
    fun classify(y: DoubleArray, cfg: AnalyticsConfig): DemandPattern {
        val demands = y.filter { it > 0.0 }
        if (y.size < 2 || demands.size < 2) return DemandPattern.INSUFFICIENT_DATA
        val adi = y.size.toDouble() / demands.size
        val mean = demands.average()
        var variance = 0.0
        for (d in demands) variance += (d - mean) * (d - mean)
        variance /= demands.size
        val cv2 = if (mean > 0.0) variance / (mean * mean) else 0.0
        val intermittent = adi >= cfg.intermittentAdi
        val erratic = cv2 >= cfg.lumpyCv2
        return when {
            !intermittent && !erratic -> DemandPattern.SMOOTH
            !intermittent -> DemandPattern.ERRATIC
            !erratic -> DemandPattern.INTERMITTENT
            else -> DemandPattern.LUMPY
        }
    }

    /** Fits Croston (sba = false) or SBA (sba = true), choosing the smoothing constant with the lowest error. */
    fun fit(y: DoubleArray, sba: Boolean = true): CrostonFit {
        val n = y.size
        val nonZero = y.count { it > 0.0 }
        if (nonZero == 0) return CrostonFit(0.1, sba, 0.0, n.toDouble(), 0.0, 0.0)

        val size0 = y.filter { it > 0.0 }.average()
        val interval0 = n.toDouble() / nonZero

        var best: CrostonFit? = null
        var bestMse = Double.POSITIVE_INFINITY
        for (alpha in ALPHAS) {
            val factor = if (sba) 1.0 - alpha / 2.0 else 1.0
            var size = size0
            var interval = interval0
            var sinceDemand = 0
            var seenDemand = false
            var sse = 0.0
            for (t in 0 until n) {
                sinceDemand++
                val forecast = factor * size / interval
                val error = y[t] - forecast
                sse += error * error
                if (y[t] > 0.0) {
                    if (seenDemand) {
                        size += alpha * (y[t] - size)
                        interval += alpha * (sinceDemand - interval)
                    } else {
                        seenDemand = true
                    }
                    sinceDemand = 0
                }
            }
            val mse = sse / n
            if (mse < bestMse) {
                bestMse = mse
                best = CrostonFit(alpha, sba, size, interval, factor * size / interval, sqrt(mse))
            }
        }
        return best!!
    }
}

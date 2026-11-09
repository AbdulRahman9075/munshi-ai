package com.munshi_ai.analytics

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

internal fun Double.r2(): Double = Math.round(this * 100.0) / 100.0 + 0.0
internal fun Double.r3(): Double = Math.round(this * 1000.0) / 1000.0 + 0.0

/** Inverse of the standard normal CDF (Acklam's rational approximation, error below 1.2e-9). */
internal object Normal {
    private val A = doubleArrayOf(-3.969683028665376e+01, 2.209460984245205e+02, -2.759285104469687e+02, 1.383577518672690e+02, -3.066479806614716e+01, 2.506628277459239e+00)
    private val B = doubleArrayOf(-5.447609879822406e+01, 1.615858368580409e+02, -1.556989798598866e+02, 6.680131188771972e+01, -1.328068155288572e+01)
    private val C = doubleArrayOf(-7.784894002430293e-03, -3.223964580411365e-01, -2.400758277161838e+00, -2.549732539343734e+00, 4.374664141464968e+00, 2.938163982698783e+00)
    private val D = doubleArrayOf(7.784695709041462e-03, 3.224671290700398e-01, 2.445134137142996e+00, 3.754408661907416e+00)

    fun inverseCdf(p: Double): Double {
        require(p > 0.0 && p < 1.0) { "p must be between 0 and 1" }
        val low = 0.02425
        return when {
            p < low -> {
                val q = sqrt(-2.0 * ln(p))
                (((((C[0] * q + C[1]) * q + C[2]) * q + C[3]) * q + C[4]) * q + C[5]) /
                    ((((D[0] * q + D[1]) * q + D[2]) * q + D[3]) * q + 1.0)
            }
            p <= 1.0 - low -> {
                val q = p - 0.5
                val r = q * q
                (((((A[0] * r + A[1]) * r + A[2]) * r + A[3]) * r + A[4]) * r + A[5]) * q /
                    (((((B[0] * r + B[1]) * r + B[2]) * r + B[3]) * r + B[4]) * r + 1.0)
            }
            else -> {
                val q = sqrt(-2.0 * ln(1.0 - p))
                -(((((C[0] * q + C[1]) * q + C[2]) * q + C[3]) * q + C[4]) * q + C[5]) /
                    ((((D[0] * q + D[1]) * q + D[2]) * q + D[3]) * q + 1.0)
            }
        }
    }
}

/**
 * A forecast of one daily series. Index 0 of [mean] is today (the first day after the last complete day of history).
 */
internal class SeriesForecast(
    val method: ForecastMethod,
    val pattern: DemandPattern,
    val mean: DoubleArray,
    private val stepSd: DoubleArray,
    private val sigma: Double,
    /** ETS level smoothing constant; 0 for other methods. Used for the variance of multi-day totals. */
    private val alpha: Double,
    /** One-step fitted values aligned with the history that was fitted (ETS only). */
    val fitted: DoubleArray?,
    val intermittent: IntermittentStats?,
    val confidence: Confidence,
    val notes: List<String>,
) {
    val horizon: Int get() = mean.size

    fun sdAt(index: Int): Double = stepSd[index]

    fun sum(from: Int, to: Int): Double {
        var s = 0.0
        for (i in from..to) s += mean[i]
        return s
    }

    /**
     * Standard deviation of the total over days [from]..[to]. For ETS the errors of neighbouring days share the
     * uncertainty of the level, which is added (exact for the simple level model, an approximation otherwise).
     */
    fun sdOfSum(from: Int, to: Int): Double {
        if (to < from) return 0.0
        val variance: Double
        if (method == ForecastMethod.ETS) {
            val a = from + 1
            val b = to + 1
            var acc = (b - a + 1).toDouble()
            for (j in 1 until b) {
                val c = b - max(j, a - 1)
                acc += alpha * alpha * c.toDouble() * c.toDouble()
            }
            variance = sigma * sigma * acc
        } else {
            var v = 0.0
            for (i in from..to) v += stepSd[i] * stepSd[i]
            variance = v
        }
        return sqrt(variance)
    }

    /** Expected total with an 80% range. */
    fun range(from: Int, to: Int, nonNegative: Boolean = true): RangeEstimate {
        val total = sum(from, to)
        val sd = sdOfSum(from, to)
        val lo = total - Z80 * sd
        val hi = total + Z80 * sd
        return RangeEstimate(total, if (nonNegative) max(0.0, lo) else lo, hi)
    }

    companion object {
        /** z for a two-sided 80% interval. */
        val Z80: Double = Normal.inverseCdf(0.90)
    }
}

internal object ForecastEngine {

    /**
     * Forecasts [horizon] days after the end of [y] (a zero-filled daily series).
     *  - fewer than cfg.minHistoryDays days, or no demand at all -> flat average (flagged)
     *  - at least cfg.intermittentZeroShare of days with zero demand -> Croston/SBA  (if [allowIntermittent])
     *  - otherwise -> ETS
     */
    fun forecast(
        y: DoubleArray,
        horizon: Int,
        cfg: AnalyticsConfig,
        allowIntermittent: Boolean = true,
        nonNegative: Boolean = true,
    ): SeriesForecast {
        require(horizon >= 1) { "horizon must be at least 1" }
        val n = y.size

        if (n < cfg.minHistoryDays) {
            val note = if (n == 0) "No history yet; forecast is zero."
            else "Only $n day(s) of history (at least ${cfg.minHistoryDays} needed); forecast is a simple average."
            return flat(y, horizon, Confidence.INSUFFICIENT_DATA, note)
        }
        if (y.all { it == 0.0 }) {
            return flat(y, horizon, Confidence.LOW, "No sales were recorded in the available history.")
        }

        val nonZero = y.count { it != 0.0 }
        val zeroShare = (n - nonZero).toDouble() / n

        if (allowIntermittent && nonNegative && zeroShare >= cfg.intermittentZeroShare) {
            val fit = Croston.fit(y, sba = true)

            // Croston only learns when a sale happens, so a product that stopped selling would keep its old rate
            // forever. If the current gap is far longer than the usual interval, shrink the rate in proportion.
            var sinceLast = 0
            while (sinceLast < n && y[n - 1 - sinceLast] == 0.0) sinceLast++
            val staleAfter = 3.0 * fit.intervalDays
            val freshness = if (sinceLast > staleAfter) staleAfter / sinceLast else 1.0
            val rate = fit.ratePerDay * freshness
            val sd = fit.sigma * freshness

            val notes = mutableListOf(
                "Sparse sales (${(zeroShare * 100).toInt()}% of days had none): Croston/SBA used instead of ETS.",
            )
            if (freshness < 1.0) {
                notes += "No sale for $sinceLast days, much longer than the usual ${fit.intervalDays.r2()} days between sales: expected demand was reduced."
            }
            val base = if (n >= 90 && nonZero >= 10) Confidence.MEDIUM else Confidence.LOW
            return SeriesForecast(
                method = ForecastMethod.CROSTON_SBA,
                pattern = Croston.classify(y, cfg),
                mean = DoubleArray(horizon) { rate },
                stepSd = DoubleArray(horizon) { sd },
                sigma = sd,
                alpha = 0.0,
                fitted = null,
                intermittent = IntermittentStats(fit.demandSize.r3(), fit.intervalDays.r2(), rate.r3(), usesSbaCorrection = true),
                confidence = limitByHorizon(base, n, horizon, notes),
                notes = notes,
            )
        }

        val fit = Ets.fit(y, 7)
        val rel = fit.sigma / max(abs(Stats.mean(y)), 1e-9)
        val base = when {
            n >= 90 && rel <= 0.5 -> Confidence.HIGH
            n >= 28 && rel <= 1.0 -> Confidence.MEDIUM
            else -> Confidence.LOW
        }
        val notes = mutableListOf("Model: ETS(${fit.name}).")
        return SeriesForecast(
            method = ForecastMethod.ETS,
            pattern = Croston.classify(y, cfg),
            mean = fit.forecast(horizon, nonNegative),
            stepSd = DoubleArray(horizon) { fit.sigmaAt(it + 1) },
            sigma = fit.sigma,
            alpha = fit.alpha,
            fitted = if (nonNegative) DoubleArray(fit.fitted.size) { max(0.0, fit.fitted[it]) } else fit.fitted,
            intermittent = null,
            confidence = limitByHorizon(base, n, horizon, notes),
            notes = notes,
        )
    }

    /** A forecast reaching further ahead than the history it learned from is less trustworthy. */
    private fun limitByHorizon(level: Confidence, historyDays: Int, horizon: Int, notes: MutableList<String>): Confidence {
        if (horizon <= historyDays || level == Confidence.LOW) return level
        notes += "The forecast period is longer than the $historyDays days of history, so confidence is reduced."
        return if (level == Confidence.HIGH) Confidence.MEDIUM else Confidence.LOW
    }

    private fun flat(y: DoubleArray, horizon: Int, confidence: Confidence, note: String): SeriesForecast {
        val m = if (y.isEmpty()) 0.0 else y.average()
        val sd = Stats.stdev(y)
        return SeriesForecast(
            method = ForecastMethod.MEAN_FALLBACK,
            pattern = DemandPattern.INSUFFICIENT_DATA,
            mean = DoubleArray(horizon) { m },
            stepSd = DoubleArray(horizon) { sd },
            sigma = sd,
            alpha = 0.0,
            fitted = null,
            intermittent = null,
            confidence = confidence,
            notes = listOf(note),
        )
    }
}

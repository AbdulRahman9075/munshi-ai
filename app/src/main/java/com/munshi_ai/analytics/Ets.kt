package com.munshi_ai.analytics

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A fitted ETS model: its states after the last observation, error size and one-step fitted values. */
internal class EtsFit(
    val name: String,
    val alpha: Double,
    val beta: Double,
    val gamma: Double,
    val phi: Double,
    private val seasonLength: Int,
    private val n: Int,
    private val level: Double,
    private val trend: Double,
    private val seasonal: DoubleArray,
    /** Root mean square of the one-step errors. */
    val sigma: Double,
    val aicc: Double,
    val fitted: DoubleArray,
) {
    /** Expected value for each of the next [horizon] periods. */
    fun forecast(horizon: Int, nonNegative: Boolean = true): DoubleArray {
        val out = DoubleArray(horizon)
        var phiPower = 1.0
        var trendSum = 0.0
        for (i in 1..horizon) {
            phiPower *= phi
            trendSum += phiPower
            val seasonalPart = if (seasonal.isNotEmpty()) seasonal[(n + i - 1) % seasonLength] else 0.0
            val value = level + trendSum * trend + seasonalPart
            out[i - 1] = if (nonNegative) max(0.0, value) else value
        }
        return out
    }

    /** Standard deviation of the forecast error [step] periods ahead (approximation). */
    fun sigmaAt(step: Int): Double = sigma * sqrt(1.0 + (step - 1) * alpha * alpha)
}

/**
 * Exponential smoothing (ETS) with additive errors. Four structures are fitted and the one with the best
 * AICc (fit quality penalised by number of parameters) wins:
 *   ANN  level only (simple exponential smoothing)
 *   AAdN level + damped trend
 *   ANA  level + weekly seasonality
 *   AAdA level + damped trend + weekly seasonality
 * Parameters are chosen by grid search, which is fast enough for a few hundred daily observations.
 */
internal object Ets {

    private val ALPHAS = doubleArrayOf(0.05, 0.1, 0.15, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9)
    private val BETAS = doubleArrayOf(0.01, 0.03, 0.05, 0.1, 0.2, 0.3)
    private val GAMMAS = doubleArrayOf(0.01, 0.05, 0.1, 0.2, 0.3, 0.5)
    private val PHIS = doubleArrayOf(0.85, 0.95)

    private class Structure(val name: String, val trend: Boolean, val seasonal: Boolean, val minObservations: Int)

    private class InitStates(val level: Double, val trend: Double, val seasonal: DoubleArray)

    private class RunResult(val sse: Double, val level: Double, val trend: Double, val seasonal: DoubleArray)

    /** Needs at least 3 observations. */
    fun fit(y: DoubleArray, seasonLength: Int = 7): EtsFit {
        require(y.size >= 3) { "ETS needs at least 3 observations" }
        val structures = listOf(
            Structure("ANN", trend = false, seasonal = false, minObservations = 3),
            Structure("AAdN", trend = true, seasonal = false, minObservations = 14),
            Structure("ANA", trend = false, seasonal = true, minObservations = 3 * seasonLength),
            Structure("AAdA", trend = true, seasonal = true, minObservations = 4 * seasonLength),
        )
        var best: EtsFit? = null
        for (structure in structures) {
            if (y.size < structure.minObservations) continue
            val candidate = fitStructure(y, structure, seasonLength) ?: continue
            if (best == null || candidate.aicc < best.aicc) best = candidate
        }
        return best ?: meanModel(y, seasonLength)
    }

    private fun fitStructure(y: DoubleArray, st: Structure, m: Int): EtsFit? {
        val n = y.size
        val init = initialStates(y, m, st)

        var bestSse = Double.POSITIVE_INFINITY
        var bestAlpha = 0.0
        var bestBeta = 0.0
        var bestGamma = 0.0
        var bestPhi = 1.0
        for (a in ALPHAS) {
            val betas = if (st.trend) BETAS.filter { it < a } else listOf(0.0)
            val gammas = if (st.seasonal) GAMMAS.filter { it < 1.0 - a } else listOf(0.0)
            val phis = if (st.trend) PHIS.toList() else listOf(1.0)
            for (b in betas) {
                for (g in gammas) {
                    for (p in phis) {
                        val sse = run(y, st, m, a, b, g, p, init, null).sse
                        if (sse < bestSse) {
                            bestSse = sse
                            bestAlpha = a
                            bestBeta = b
                            bestGamma = g
                            bestPhi = p
                        }
                    }
                }
            }
        }
        if (!bestSse.isFinite()) return null

        val fitted = DoubleArray(n)
        val last = run(y, st, m, bestAlpha, bestBeta, bestGamma, bestPhi, init, fitted)

        // parameters: smoothing constants + initial states
        var k = 1 + 1
        if (st.trend) k += 3
        if (st.seasonal) k += 1 + (m - 1)
        if (n - k - 1 <= 0) return null
        val variance = max(bestSse / n, 1e-9)
        val aicc = n * ln(variance) + 2.0 * k + 2.0 * k * (k + 1) / (n - k - 1)

        return EtsFit(
            name = st.name,
            alpha = bestAlpha,
            beta = bestBeta,
            gamma = bestGamma,
            phi = bestPhi,
            seasonLength = m,
            n = n,
            level = last.level,
            trend = last.trend,
            seasonal = last.seasonal,
            sigma = sqrt(bestSse / n),
            aicc = aicc,
            fitted = fitted,
        )
    }

    private fun run(
        y: DoubleArray,
        st: Structure,
        m: Int,
        alpha: Double,
        beta: Double,
        gamma: Double,
        phi: Double,
        init: InitStates,
        fitted: DoubleArray?,
    ): RunResult {
        var level = init.level
        var trend = if (st.trend) init.trend else 0.0
        val seasonal = if (st.seasonal) init.seasonal.copyOf() else DoubleArray(0)
        var sse = 0.0
        for (t in y.indices) {
            val seasonalIndex = if (st.seasonal) t % m else 0
            val seasonalPart = if (st.seasonal) seasonal[seasonalIndex] else 0.0
            val prediction = level + phi * trend + seasonalPart
            val error = y[t] - prediction
            if (fitted != null) fitted[t] = prediction
            sse += error * error
            val newLevel = level + phi * trend + alpha * error
            if (st.trend) trend = phi * trend + beta * error
            level = newLevel
            if (st.seasonal) seasonal[seasonalIndex] = seasonalPart + gamma * error
            if (!sse.isFinite()) return RunResult(Double.POSITIVE_INFINITY, level, trend, seasonal)
        }
        return RunResult(sse, level, trend, seasonal)
    }

    private fun initialStates(y: DoubleArray, m: Int, st: Structure): InitStates {
        val n = y.size
        if (st.seasonal) {
            val cycles = n / m
            val cycleMeans = DoubleArray(cycles) { c -> (0 until m).sumOf { y[c * m + it] } / m }
            val s0 = DoubleArray(m) { j -> (0 until cycles).sumOf { c -> y[c * m + j] - cycleMeans[c] } / cycles }
            val shift = s0.average()
            for (j in 0 until m) s0[j] -= shift
            val trend0 = if (st.trend && cycles >= 2) (cycleMeans[1] - cycleMeans[0]) / m else 0.0
            return InitStates(cycleMeans[0], trend0, s0)
        }
        val block = max(1, min(7, n / 2))
        val level0 = (0 until block).sumOf { y[it] } / block
        val trend0 = if (st.trend && n >= 2 * block) {
            ((block until 2 * block).sumOf { y[it] } / block - level0) / block
        } else {
            0.0
        }
        return InitStates(level0, trend0, DoubleArray(0))
    }

    /** Used only if no structure could be fitted (all penalised away): a flat average. */
    private fun meanModel(y: DoubleArray, m: Int): EtsFit {
        val mean = y.average()
        return EtsFit(
            name = "MEAN", alpha = 0.0, beta = 0.0, gamma = 0.0, phi = 1.0, seasonLength = m, n = y.size,
            level = mean, trend = 0.0, seasonal = DoubleArray(0), sigma = Stats.stdev(y), aicc = Double.POSITIVE_INFINITY,
            fitted = DoubleArray(y.size) { mean },
        )
    }
}

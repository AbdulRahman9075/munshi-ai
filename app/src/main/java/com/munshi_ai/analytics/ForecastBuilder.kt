package com.munshi_ai.analytics

import kotlin.math.max
import kotlin.math.min

/**
 * Turns [SeriesForecast]s into the shop / product / category forecast results.
 *
 * Shop: ETS on daily quantity, revenue and gross profit separately (all three are dense series).
 * Product / category: the quantity is forecast (ETS, or Croston/SBA when sales are sparse); revenue and profit are
 * the expected quantity times the recent average revenue and profit per unit, so all three stay consistent.
 */
internal object ForecastBuilder {

    /** Days of actual history drawn in the "historical vs predicted" charts. */
    const val CHART_HISTORY_DAYS = 90

    /** Longest forecast horizon accepted, counted from today. */
    const val MAX_HORIZON = 730

    /** Cap on the history used to fit one product when forecasting many (keeps bulk runs fast). */
    const val BULK_HISTORY_CAP = 150

    /** History used when forecasting a single product or category. */
    const val HISTORY_CAP_SINGLE = 365

    class ResolvedPeriod(val startOffset: Int, val endOffset: Int, val startDay: Long, val endDay: Long) {
        val days: Int get() = endOffset - startOffset + 1

        /** Number of forecast steps needed, counted from today. */
        val horizon: Int get() = endOffset + 1
    }

    fun resolve(period: ForecastPeriod, today: Long): ResolvedPeriod {
        val start: Int
        val end: Int
        when (period) {
            ForecastPeriod.NextWeek -> { start = 0; end = 6 }
            ForecastPeriod.NextMonth -> { start = 0; end = 29 }
            ForecastPeriod.NextYear -> { start = 0; end = 364 }
            is ForecastPeriod.NextDays -> {
                if (period.days < 1 || period.days > MAX_HORIZON) invalid("Days must be between 1 and $MAX_HORIZON")
                start = 0
                end = period.days - 1
            }
            is ForecastPeriod.DateRange -> {
                val s = DateUtil.toEpochDay(period.startDate) ?: invalid("Invalid start date '${period.startDate}', expected yyyy-MM-dd")
                val e = DateUtil.toEpochDay(period.endDate) ?: invalid("Invalid end date '${period.endDate}', expected yyyy-MM-dd")
                if (s < today) invalid("The start date cannot be before today (${DateUtil.format(today)})")
                if (e < s) invalid("The end date cannot be before the start date")
                if (e - today + 1 > MAX_HORIZON) invalid("The end date is too far ahead (maximum $MAX_HORIZON days from today)")
                start = (s - today).toInt()
                end = (e - today).toInt()
            }
        }
        return ResolvedPeriod(start, end, today + start, today + end)
    }

    private fun invalid(message: String): Nothing = throw AnalyticsException(AnalyticsError.INVALID_INPUT, message)

    // ------------------------------------------------------------------ shop

    fun shop(h: History, period: ForecastPeriod, cfg: AnalyticsConfig): SalesForecast {
        val p = resolve(period, h.today)
        val last = h.lastComplete

        val qty = DoubleArray(h.size)
        val rev = DoubleArray(h.size)
        val prof = DoubleArray(h.size)
        for (a in h.qty.values) for (i in a.indices) qty[i] += a[i]
        for (a in h.revenue.values) for (i in a.indices) rev[i] += a[i]
        for (a in h.profit.values) for (i in a.indices) prof[i] += a[i]
        for (i in rev.indices) {
            rev[i] -= h.discount[i]
            prof[i] -= h.discount[i]
        }

        var start = -1
        for (i in 0..last) if (qty[i] != 0.0 || rev[i] != 0.0) { start = i; break }
        if (last < 0 || start < 0) {
            throw AnalyticsException(AnalyticsError.NO_SALES_HISTORY, "There is no sales history yet to forecast from.")
        }

        val yq = DoubleArray(last - start + 1) { max(0.0, qty[start + it]) }
        val yr = DoubleArray(last - start + 1) { max(0.0, rev[start + it]) }
        val yp = DoubleArray(last - start + 1) { prof[start + it] }

        val fq = ForecastEngine.forecast(yq, p.horizon, cfg, allowIntermittent = false)
        val fr = ForecastEngine.forecast(yr, p.horizon, cfg, allowIntermittent = false)
        val fp = ForecastEngine.forecast(yp, p.horizon, cfg, allowIntermittent = false, nonNegative = false)

        val endHistory = h.dayOf(last)
        val notes = mutableListOf<String>()
        notes += fr.notes
        notes += "Quantity adds up all units sold, whatever their unit (kg, pcs, ...); use revenue and profit for money decisions."

        return SalesForecast(
            startDate = DateUtil.format(p.startDay),
            endDate = DateUtil.format(p.endDay),
            days = p.days,
            quantity = fq.range(p.startOffset, p.endOffset).roundQty(),
            revenue = fr.range(p.startOffset, p.endOffset).round2(),
            grossProfit = fp.range(p.startOffset, p.endOffset, nonNegative = false).round2(),
            breakdown = buckets(p, h.today) { o -> Triple(fq.mean[o], fr.mean[o], fp.mean[o]) },
            quantitySeries = chart(yq, endHistory, fq, p, h.today, nonNegative = true, money = false),
            revenueSeries = chart(yr, endHistory, fr, p, h.today, nonNegative = true, money = true),
            grossProfitSeries = chart(yp, endHistory, fp, p, h.today, nonNegative = false, money = true),
            method = fq.method,
            confidence = fr.confidence,
            historyDays = yq.size,
            notes = notes,
        )
    }

    // ------------------------------------------------------- product / category

    /**
     * @param qtyFull / revFull / profFull daily series aligned from the target's first day to yesterday
     * @param endDay epoch day of the last element (yesterday)
     */
    fun demand(
        target: TargetType,
        id: Long?,
        name: String,
        unit: String?,
        qtyFull: DoubleArray,
        revFull: DoubleArray,
        profFull: DoubleArray,
        endDay: Long,
        today: Long,
        period: ForecastPeriod,
        cfg: AnalyticsConfig,
        historyCap: Int,
        fallbackUnitRevenue: Double,
        fallbackUnitProfit: Double,
    ): DemandForecast {
        val p = resolve(period, today)
        val from = max(0, qtyFull.size - historyCap)
        val y = DoubleArray(qtyFull.size - from) { max(0.0, qtyFull[from + it]) }
        val f = ForecastEngine.forecast(y, p.horizon, cfg, allowIntermittent = true)

        val unitRev: Double
        val unitProfit: Double
        val notes = f.notes.toMutableList()
        val ratios = unitRatios(qtyFull, revFull, profFull, cfg.performanceWindowDays)
        if (ratios != null) {
            unitRev = ratios.first
            unitProfit = ratios.second
        } else {
            unitRev = fallbackUnitRevenue
            unitProfit = fallbackUnitProfit
            notes += "No recent sales to measure revenue per unit; the current selling price and cost were used."
        }

        val q = f.range(p.startOffset, p.endOffset)
        return DemandForecast(
            target = target,
            id = id,
            name = name,
            unit = unit,
            startDate = DateUtil.format(p.startDay),
            endDate = DateUtil.format(p.endDay),
            days = p.days,
            quantity = q.roundQty(),
            revenue = scale(q, unitRev).round2(),
            grossProfit = scale(q, unitProfit).round2(),
            averageDailyDemand = (q.expected / p.days).r3(),
            method = f.method,
            demandPattern = f.pattern,
            intermittent = f.intermittent,
            confidence = f.confidence,
            historyDays = y.size,
            series = chart(y, endDay, f, p, today, nonNegative = true, money = false),
            notes = notes,
        )
    }

    /** Average revenue and profit per unit over the last [windowDays], falling back to the whole history. */
    private fun unitRatios(qty: DoubleArray, rev: DoubleArray, prof: DoubleArray, windowDays: Int): Pair<Double, Double>? {
        fun ratio(from: Int): Pair<Double, Double>? {
            var q = 0.0
            var r = 0.0
            var g = 0.0
            for (i in from until qty.size) { q += qty[i]; r += rev[i]; g += prof[i] }
            return if (q > 0.0 && r > 0.0) Pair(r / q, g / q) else null
        }
        return ratio(max(0, qty.size - windowDays)) ?: ratio(0)
    }

    private fun scale(q: RangeEstimate, factor: Double): RangeEstimate {
        val a = q.lower * factor
        val b = q.upper * factor
        return RangeEstimate(q.expected * factor, min(a, b), max(a, b))
    }

    // ------------------------------------------------------------- shared pieces

    private fun RangeEstimate.round2() = RangeEstimate(expected.r2(), lower.r2(), upper.r2())
    private fun RangeEstimate.roundQty() = RangeEstimate(expected.r3(), lower.r3(), upper.r3())

    private fun chart(
        y: DoubleArray,
        endDay: Long,
        f: SeriesForecast,
        p: ResolvedPeriod,
        today: Long,
        nonNegative: Boolean,
        money: Boolean,
    ): List<ChartPoint> {
        fun v(x: Double) = if (money) x.r2() else x.r3()
        val points = ArrayList<ChartPoint>()
        val n = y.size
        for (i in max(0, n - CHART_HISTORY_DAYS) until n) {
            points += ChartPoint(
                date = DateUtil.format(endDay - (n - 1 - i)),
                actual = v(y[i]),
                fitted = f.fitted?.let { v(it[i]) },
            )
        }
        for (o in p.startOffset..p.endOffset) {
            val m = f.mean[o]
            val d = SeriesForecast.Z80 * f.sdAt(o)
            points += ChartPoint(
                date = DateUtil.format(today + o),
                forecast = v(m),
                lower = v(if (nonNegative) max(0.0, m - d) else m - d),
                upper = v(m + d),
            )
        }
        return points
    }

    /**
     * Splits the forecast period into buckets: single days for up to 14 days, 7-day weeks up to 92 days,
     * calendar months beyond that. [perDay] gives (quantity, revenue, profit) for an offset from today.
     */
    private fun buckets(p: ResolvedPeriod, today: Long, perDay: (Int) -> Triple<Double, Double, Double>): List<PeriodBucket> {
        val out = ArrayList<PeriodBucket>()
        var key: Any? = null
        var label = ""
        var startDay = 0L
        var endDay = 0L
        var q = 0.0
        var r = 0.0
        var g = 0.0
        fun flush() {
            if (key != null) out += PeriodBucket(label, DateUtil.format(startDay), DateUtil.format(endDay), q.r3(), r.r2(), g.r2())
        }
        for (o in p.startOffset..p.endOffset) {
            val day = today + o
            val k: Any
            val l: String
            when {
                p.days <= 14 -> { k = o; l = DateUtil.format(day) }
                p.days <= 92 -> { val w = (o - p.startOffset) / 7; k = w; l = "Week ${w + 1}" }
                else -> { val ym = DateUtil.yearMonth(day); k = ym; l = ym }
            }
            if (k != key) {
                flush()
                key = k; label = l; startDay = day; q = 0.0; r = 0.0; g = 0.0
            }
            val (dq, dr, dg) = perDay(o)
            q += dq; r += dr; g += dg
            endDay = day
        }
        flush()
        return out
    }
}

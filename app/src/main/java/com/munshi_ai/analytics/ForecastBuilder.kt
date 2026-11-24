package com.munshi_ai.analytics

import kotlin.math.max

/**
 * Turns [SeriesForecast]s into the shop / product / category forecast results.
 *
 * Shop, product and category forecasts model daily revenue and gross profit directly. Quantities from
 * different products are never combined into a forecast metric.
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

        val rev = DoubleArray(h.size)
        val prof = DoubleArray(h.size)
        for (a in h.revenue.values) for (i in a.indices) rev[i] += a[i]
        for (a in h.profit.values) for (i in a.indices) prof[i] += a[i]
        for (i in rev.indices) {
            rev[i] -= h.discount[i]
            prof[i] -= h.discount[i]
        }

        var start = -1
        for (i in 0..last) if (rev[i] != 0.0 || prof[i] != 0.0) { start = i; break }
        if (last < 0 || start < 0) {
            throw AnalyticsException(AnalyticsError.NO_SALES_HISTORY, "There is no sales history yet to forecast from.")
        }

        val yr = DoubleArray(last - start + 1) { max(0.0, rev[start + it]) }
        val yp = DoubleArray(last - start + 1) { prof[start + it] }

        val fr = ForecastEngine.forecast(yr, p.horizon, cfg, allowIntermittent = true)
        val fp = ForecastEngine.forecast(yp, p.horizon, cfg, allowIntermittent = false, nonNegative = false)

        val endHistory = h.dayOf(last)
        val notes = mutableListOf<String>()
        notes += fr.notes
        notes += "Revenue and gross profit are forecast separately from their own monetary history."

        return SalesForecast(
            startDate = DateUtil.format(p.startDay),
            endDate = DateUtil.format(p.endDay),
            days = p.days,
            revenue = fr.range(p.startOffset, p.endOffset).round2(),
            grossProfit = fp.range(p.startOffset, p.endOffset, nonNegative = false).round2(),
            breakdown = buckets(p, h.today) { o -> Triple(fr.mean[o], fp.mean[o], null) },
            revenueSeries = chart(yr, endHistory, fr, p, h.today, nonNegative = true, money = true),
            grossProfitSeries = chart(yp, endHistory, fp, p, h.today, nonNegative = false, money = true),
            method = fr.method,
            confidence = fr.confidence,
            historyDays = yr.size,
            notes = notes,
        )
    }

    // ------------------------------------------------------- product / category

    /**
     * @param revFull / profFull monetary daily series aligned from the target's first day to yesterday
     * @param endDay epoch day of the last element (yesterday)
     */
    fun demand(
        target: TargetType,
        id: Long?,
        name: String,
        revFull: DoubleArray,
        profFull: DoubleArray,
        quantityFull: DoubleArray? = null,
        quantityUnit: String? = null,
        endDay: Long,
        today: Long,
        period: ForecastPeriod,
        cfg: AnalyticsConfig,
        historyCap: Int,
    ): DemandForecast {
        val p = resolve(period, today)
        val from = max(0, revFull.size - historyCap)
        val revenueHistory = DoubleArray(revFull.size - from) { max(0.0, revFull[from + it]) }
        val profitHistory = DoubleArray(profFull.size - from) { profFull[from + it] }
        val quantityHistory = quantityFull?.let { full -> DoubleArray(full.size - from) { max(0.0, full[from + it]) } }
        val revenueForecast = ForecastEngine.forecast(revenueHistory, p.horizon, cfg, allowIntermittent = true)
        val profitForecast = ForecastEngine.forecast(profitHistory, p.horizon, cfg, allowIntermittent = false, nonNegative = false)
        val quantityForecast = quantityHistory?.let { ForecastEngine.forecast(it, p.horizon, cfg, allowIntermittent = true) }
        val notes = (revenueForecast.notes + profitForecast.notes).distinct().toMutableList()
        notes += "Revenue and gross profit are forecast separately from their own monetary history."

        return DemandForecast(
            target = target,
            id = id,
            name = name,
            startDate = DateUtil.format(p.startDay),
            endDate = DateUtil.format(p.endDay),
            days = p.days,
            revenue = revenueForecast.range(p.startOffset, p.endOffset).round2(),
            grossProfit = profitForecast.range(p.startOffset, p.endOffset, nonNegative = false).round2(),
            breakdown = buckets(p, today) {
                o -> Triple(revenueForecast.mean[o], profitForecast.mean[o], quantityForecast?.mean?.get(o))
            },
            method = revenueForecast.method,
            confidence = revenueForecast.confidence,
            historyDays = revenueHistory.size,
            revenueSeries = chart(revenueHistory, endDay, revenueForecast, p, today, nonNegative = true, money = true),
            grossProfitSeries = chart(profitHistory, endDay, profitForecast, p, today, nonNegative = false, money = true),
            quantity = quantityForecast?.range(p.startOffset, p.endOffset)?.round2(),
            quantityUnit = quantityUnit,
            quantitySeries = quantityHistory?.let { chart(it, endDay, quantityForecast!!, p, today, nonNegative = true, money = false) },
            notes = notes,
        )
    }

    // ------------------------------------------------------------- shared pieces

    private fun RangeEstimate.round2() = RangeEstimate(expected.r2(), lower.r2(), upper.r2())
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
     * calendar months beyond that. [perDay] gives (revenue, gross profit) for an offset from today.
     */
    private fun buckets(p: ResolvedPeriod, today: Long, perDay: (Int) -> Triple<Double, Double, Double?>): List<PeriodBucket> {
        val out = ArrayList<PeriodBucket>()
        var key: Any? = null
        var label = ""
        var startDay = 0L
        var endDay = 0L
        var r = 0.0
        var g = 0.0
        var q = 0.0
        var hasQuantity = false
        fun flush() {
            if (key != null) out += PeriodBucket(label, DateUtil.format(startDay), DateUtil.format(endDay), r.r2(), g.r2(), q.takeIf { hasQuantity }?.r3())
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
                key = k; label = l; startDay = day; r = 0.0; g = 0.0; q = 0.0; hasQuantity = false
            }
            val (dr, dg, dq) = perDay(o)
            r += dr; g += dg
            if (dq != null) { q += dq; hasQuantity = true }
            endDay = day
        }
        flush()
        return out
    }
}

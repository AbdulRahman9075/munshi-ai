package com.munshi_ai.analytics

import java.util.Locale
import kotlin.math.sqrt

/** Calendar maths on 'epoch days' (days since 1970-01-01) without java.time, so it works on old Android. */
internal object DateUtil {

    /** 'yyyy-MM-dd' to epoch day, or null if it is not a date. */
    fun toEpochDay(date: String): Long? {
        if (date.length != 10 || date[4] != '-' || date[7] != '-') return null
        val y = date.substring(0, 4).toIntOrNull() ?: return null
        val m = date.substring(5, 7).toIntOrNull() ?: return null
        val d = date.substring(8, 10).toIntOrNull() ?: return null
        if (m !in 1..12 || d !in 1..31) return null
        return daysFromCivil(y, m, d)
    }

    fun format(epochDay: Long): String {
        val (y, m, d) = civilFromDays(epochDay)
        return String.format(Locale.US, "%04d-%02d-%02d", y, m, d)
    }

    /** 'yyyy-MM' of the day. */
    fun yearMonth(epochDay: Long): String {
        val (y, m, _) = civilFromDays(epochDay)
        return String.format(Locale.US, "%04d-%02d", y, m)
    }

    /** Index of the Monday-to-Sunday week the day belongs to. */
    fun weekIndex(epochDay: Long): Long = Math.floorDiv(epochDay + 3, 7L)

    /** Epoch day of the Monday that starts the given week index. */
    fun weekStart(weekIndex: Long): Long = weekIndex * 7 - 3

    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = Math.floorDiv(y, 400L)
        val yoe = y - era * 400
        val mp = (month + (if (month > 2) -3 else 9)).toLong()
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }

    private fun civilFromDays(epochDay: Long): Triple<Int, Int, Int> {
        val z = epochDay + 719468
        val era = Math.floorDiv(z, 146097L)
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val y = yoe + era * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        return Triple((if (m <= 2) y + 1 else y).toInt(), m.toInt(), d.toInt())
    }
}

internal object Stats {
    fun mean(values: DoubleArray): Double = if (values.isEmpty()) 0.0 else values.average()

    /** Population standard deviation. */
    fun stdev(values: DoubleArray): Double {
        if (values.size < 2) return 0.0
        val m = values.average()
        var sum = 0.0
        for (v in values) sum += (v - m) * (v - m)
        return sqrt(sum / values.size)
    }
}

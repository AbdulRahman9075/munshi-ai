package com.munshi_ai.ui.common

import com.munshi_ai.data.db.DbTime
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

fun formatMoney(symbol: String, amount: Double): String {
    val isWhole = Math.abs(amount - Math.round(amount).toDouble()) < 0.005
    val pattern = if (isWhole) "%,.0f" else "%,.2f"
    return symbol + " " + String.format(Locale.US, pattern, amount)
}

/** Short form for chart labels: 950, 1.2k, 3.4M. */
fun formatCompact(amount: Double): String = when {
    Math.abs(amount) >= 1_000_000 -> String.format(Locale.US, "%.1fM", amount / 1_000_000)
    Math.abs(amount) >= 1_000 -> String.format(Locale.US, "%.1fk", amount / 1_000)
    else -> String.format(Locale.US, "%.0f", amount)
}

/** 2 -> "2", 2.5 -> "2.5", 0.125 -> "0.125". */
fun formatQuantity(quantity: Double): String {
    val rounded = Math.round(quantity * 1000.0) / 1000.0
    if (rounded % 1.0 == 0.0) return String.format(Locale.US, "%.0f", rounded)
    return String.format(Locale.US, "%.3f", rounded).trimEnd('0').trimEnd('.')
}

/** Database timestamps are UTC text; show them in the phone's local time. */
fun formatDateTime(utcTimestamp: String): String =
    try {
        SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(DbTime.parse(utcTimestamp)))
    } catch (e: Exception) {
        utcTimestamp
    }

fun formatShortDateTime(utcTimestamp: String): String =
    try {
        SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(DbTime.parse(utcTimestamp)))
    } catch (e: Exception) {
        utcTimestamp
    }

/** 'yyyy-MM-dd' -> '05 Oct'. */
fun formatDay(day: String): String =
    try {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(day)
        if (parsed == null) day else SimpleDateFormat("dd MMM", Locale.getDefault()).format(parsed)
    } catch (e: Exception) {
        day
    }

/** 'yyyy-MM-dd' -> 'Mon'. */
fun weekdayLabel(day: String): String =
    try {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(day)
        if (parsed == null) day else SimpleDateFormat("EEE", Locale.getDefault()).format(parsed)
    } catch (e: Exception) {
        day
    }

/** 'yyyy-MM-dd' -> '5'. */
fun dayOfMonthLabel(day: String): String = day.takeLast(2).trimStart('0').ifEmpty { "0" }

/** Accepts "1,250.50" and returns 1250.5; null if it is not a finite number. */
fun parseAmount(text: String): Double? =
    text.trim().replace(",", "").toDoubleOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }

fun initialOf(name: String): String =
    name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "M"

/** Local calendar dates as 'yyyy-MM-dd', the format the repositories expect. */
object DateRanges {
    private fun format() = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun today(): String = format().format(Date())

    fun daysAgo(days: Int): String {
        val calendar = Calendar.getInstance()
        calendar.add(Calendar.DAY_OF_YEAR, -days)
        return format().format(calendar.time)
    }

    fun monthStart(): String {
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.DAY_OF_MONTH, 1)
        return format().format(calendar.time)
    }

    fun isValid(day: String): Boolean {
        val text = day.trim()
        if (!Regex("\\d{4}-\\d{2}-\\d{2}").matches(text)) return false
        return try {
            val parser = format()
            parser.isLenient = false
            parser.parse(text) != null
        } catch (e: Exception) {
            false
        }
    }

    /** Every date from [from] to [to], inclusive. Returns at most [maxDays] dates. */
    fun between(from: String, to: String, maxDays: Int = 366): List<String> {
        return try {
            val formatter = format()
            val start = Calendar.getInstance()
            start.time = formatter.parse(from) ?: return emptyList()
            val end = formatter.parse(to) ?: return emptyList()
            val days = ArrayList<String>()
            while (!start.time.after(end) && days.size < maxDays) {
                days += formatter.format(start.time)
                start.add(Calendar.DAY_OF_YEAR, 1)
            }
            days
        } catch (e: Exception) {
            emptyList()
        }
    }
}

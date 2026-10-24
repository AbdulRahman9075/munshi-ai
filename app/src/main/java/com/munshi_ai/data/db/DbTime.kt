package com.munshi_ai.data.db

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Timestamps are stored as UTC text 'yyyy-MM-dd HH:mm:ss', the same format as SQLite's CURRENT_TIMESTAMP.
 * Columns with DEFAULT CURRENT_TIMESTAMP need no value from Kotlin; use this only when you must supply one.
 */
object DbTime {
    private const val PATTERN = "yyyy-MM-dd HH:mm:ss"

    // SimpleDateFormat is not thread-safe, so a new instance is created per call.
    private fun formatter() = SimpleDateFormat(PATTERN, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    fun now(): String = format(System.currentTimeMillis())
    fun format(epochMillis: Long): String = formatter().format(Date(epochMillis))
    fun parse(timestamp: String): Long = requireNotNull(formatter().parse(timestamp)) { "Bad timestamp '$timestamp'" }.time
}

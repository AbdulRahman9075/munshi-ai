package com.munshi_ai.data.db

/** One result row: column name -> value (Long, Double, String, ByteArray or null). */
typealias Row = Map<String, Any?>

private fun Row.need(column: String) {
    require(containsKey(column)) { "Column '$column' is not in this row. Columns: ${keys.joinToString()}" }
}

fun Row.long(column: String): Long { need(column); return (this[column] as Number).toLong() }
fun Row.int(column: String): Int = long(column).toInt()
fun Row.double(column: String): Double { need(column); return (this[column] as Number).toDouble() }
fun Row.string(column: String): String { need(column); return this[column] as String }
fun Row.bool(column: String): Boolean = long(column) != 0L

fun Row.longOrNull(column: String): Long? { need(column); return (this[column] as Number?)?.toLong() }
fun Row.doubleOrNull(column: String): Double? { need(column); return (this[column] as Number?)?.toDouble() }
fun Row.stringOrNull(column: String): String? { need(column); return this[column] as String? }

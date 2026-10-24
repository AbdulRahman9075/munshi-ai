package com.munshi_ai.data.db

import android.database.sqlite.SQLiteDatabase

internal fun quoteIdentifier(name: String): String = "\"$name\""

/**
 * Reads table/view and column names from the live database so the generic
 * functions can reject unknown or malformed identifiers before building SQL.
 */
internal class SchemaInfo(private val dbProvider: () -> SQLiteDatabase) {

    private val identifier = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private val orderTerm = Regex("([A-Za-z_][A-Za-z0-9_]*)(?:\\s+(ASC|DESC))?", RegexOption.IGNORE_CASE)

    // lowercase table/view name -> lowercase column names
    @Volatile private var cache: Map<String, Set<String>>? = null

    private fun load(): Map<String, Set<String>> {
        cache?.let { return it }
        synchronized(this) {
            cache?.let { return it }
            val db = dbProvider()
            val names = mutableListOf<String>()
            db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type IN ('table','view') " +
                    "AND name NOT LIKE 'sqlite_%' AND name <> 'android_metadata'",
                null
            ).use { c -> while (c.moveToNext()) names += c.getString(0) }

            val result = HashMap<String, Set<String>>()
            for (name in names) {
                val columns = HashSet<String>()
                db.rawQuery("PRAGMA table_info(${quoteIdentifier(name)})", null).use { c ->
                    while (c.moveToNext()) columns += c.getString(1).lowercase()
                }
                result[name.lowercase()] = columns
            }
            cache = result
            return result
        }
    }

    private fun columnsOf(table: String): Set<String> {
        require(identifier.matches(table)) { "Invalid table name '$table'" }
        return load()[table.lowercase()] ?: throw IllegalArgumentException("Unknown table or view '$table'")
    }

    fun requireTable(table: String) {
        columnsOf(table)
    }

    fun requireColumns(table: String, columns: Collection<String>) {
        val known = columnsOf(table)
        for (column in columns) {
            require(column.lowercase() in known) { "Unknown column '$column' in '$table'" }
        }
    }

    /** Accepts "col", "col DESC", "a ASC, b DESC"; returns the same thing with quoted identifiers. */
    fun normalizeOrderBy(table: String, orderBy: String): String {
        val known = columnsOf(table)
        return orderBy.split(',').joinToString(", ") { part ->
            val match = orderTerm.matchEntire(part.trim())
                ?: throw IllegalArgumentException("Invalid ORDER BY term '${part.trim()}'")
            val column = match.groupValues[1]
            require(column.lowercase() in known) { "Unknown column '$column' in ORDER BY for '$table'" }
            val direction = match.groupValues[2].uppercase()
            quoteIdentifier(column) + if (direction.isEmpty()) "" else " $direction"
        }
    }
}

package com.munshi_ai.data.db

/**
 * A WHERE clause with '?' placeholders and its arguments.
 * Values are always bound as parameters, never concatenated into SQL.
 *
 *   Where.eq("shopId" to 1, "isActive" to true)              -> shopId = ? AND isActive = ?
 *   Where.eq("customerId" to null)                           -> customerId IS NULL
 *   Where.raw("stockQuantity <= lowStockThreshold AND shopId = ?", 1)
 *   Where.eq("shopId" to 1) and Where.raw("timestamp >= ?", "2026-10-01 00:00:00")
 *
 * Clause text must be written by the developer; never build it from user input.
 */
class Where private constructor(val clause: String, val args: List<Any?>) {

    val isEmpty: Boolean get() = clause.isBlank()

    infix fun and(other: Where): Where = when {
        isEmpty -> other
        other.isEmpty -> this
        else -> Where("($clause) AND (${other.clause})", args + other.args)
    }

    companion object {
        private val IDENTIFIER = Regex("[A-Za-z_][A-Za-z0-9_]*")

        /** Matches every row. */
        val NONE = Where("", emptyList())

        /** AND of equality tests; a null value becomes IS NULL. */
        fun eq(vararg conditions: Pair<String, Any?>): Where {
            if (conditions.isEmpty()) return NONE
            val args = mutableListOf<Any?>()
            val clause = conditions.joinToString(" AND ") { (column, value) ->
                require(IDENTIFIER.matches(column)) { "Invalid column name '$column'" }
                if (value == null) {
                    "\"$column\" IS NULL"
                } else {
                    args += value
                    "\"$column\" = ?"
                }
            }
            return Where(clause, args)
        }

        /** Primary key lookup on the 'id' column. */
        fun id(id: Long): Where = eq("id" to id)

        fun raw(clause: String, vararg args: Any?): Where = Where(clause, args.toList())
    }
}

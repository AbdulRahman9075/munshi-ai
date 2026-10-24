package com.munshi_ai.data.db

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteProgram

/**
 * Universal read/write functions that work on any table by name.
 *
 *   val db = MunshiDatabase.getInstance(context)
 *
 *   val id = db.insert("Customer", "name" to "Aslam", "phone" to "0300-1234567")
 *   db.update("Product", mapOf("sellingPrice" to 235.0), Where.id(3))
 *   val low = db.query("v_LowStock", orderBy = "stockQuantity")
 *   val owed = db.queryOne("v_CustomerBalance", Where.eq("customerId" to id))?.double("balance")
 *
 *   db.transaction {                      // all-or-nothing; any exception rolls everything back
 *       val txnId = db.insert("StoreTransaction", ...)
 *       db.insert("TransactionItem", ...)
 *       db.insert("InventoryMovement", ...)
 *   }
 *
 * Notes
 *  - Table and column names are checked against the live schema, so typos fail fast and
 *    identifiers can never carry SQL. Values are always bound as typed parameters.
 *  - Blocking calls: run them off the main thread (e.g. withContext(Dispatchers.IO)).
 *  - insert() throws SQLiteConstraintException on CHECK / UNIQUE / FOREIGN KEY violations.
 *  - Do not UPDATE Product.stockQuantity; insert an InventoryMovement and the trigger applies it.
 */
class MunshiDatabase(private val helper: DatabaseHelper) {

    private val schema = SchemaInfo { helper.writableDatabase }
    private val db: SQLiteDatabase get() = helper.writableDatabase

    // ------------------------------------------------------------------ writes

    /** Inserts one row and returns its rowid (the new id). */
    fun insert(table: String, values: Map<String, Any?>): Long {
        require(values.isNotEmpty()) { "insert into $table: no values given" }
        schema.requireColumns(table, values.keys)
        val columns = values.keys.toList()
        val sql = "INSERT INTO ${quoteIdentifier(table)} " +
            "(${columns.joinToString(", ") { quoteIdentifier(it) }}) " +
            "VALUES (${columns.joinToString(", ") { "?" }})"
        return db.compileStatement(sql).use { stmt ->
            columns.forEachIndexed { i, column -> stmt.bindValue(i + 1, values[column]) }
            stmt.executeInsert()
        }
    }

    fun insert(table: String, vararg values: Pair<String, Any?>): Long = insert(table, values.toMap())

    /** Inserts many rows in one transaction; returns the new ids in order. */
    fun insertAll(table: String, rows: List<Map<String, Any?>>): List<Long> =
        transaction { rows.map { insert(table, it) } }

    /**
     * Updates rows matching [where] and returns how many changed.
     * An empty Where is refused unless [allowAll] is true, so a missing filter cannot wipe a table.
     */
    fun update(table: String, values: Map<String, Any?>, where: Where, allowAll: Boolean = false): Int {
        require(values.isNotEmpty()) { "update $table: no values given" }
        require(allowAll || !where.isEmpty) { "Refusing to update every row of $table; pass allowAll = true if intended" }
        schema.requireColumns(table, values.keys)
        val columns = values.keys.toList()
        val sql = buildString {
            append("UPDATE ${quoteIdentifier(table)} SET ")
            append(columns.joinToString(", ") { "${quoteIdentifier(it)} = ?" })
            if (!where.isEmpty) append(" WHERE ${where.clause}")
        }
        return execute(sql, columns.map { values[it] } + where.args)
    }

    fun updateById(table: String, id: Long, values: Map<String, Any?>): Int =
        update(table, values, Where.id(id))

    /** Deletes matching rows and returns how many were removed. Prefer isActive = 0 for Product/Customer. */
    fun delete(table: String, where: Where, allowAll: Boolean = false): Int {
        require(allowAll || !where.isEmpty) { "Refusing to delete every row of $table; pass allowAll = true if intended" }
        schema.requireTable(table)
        val sql = "DELETE FROM ${quoteIdentifier(table)}" + if (where.isEmpty) "" else " WHERE ${where.clause}"
        return execute(sql, where.args)
    }

    fun deleteById(table: String, id: Long): Int = delete(table, Where.id(id))

    /** Raw UPDATE/DELETE (or other non-row-returning statement) with typed parameters. Returns rows affected. */
    fun execute(sql: String, args: List<Any?> = emptyList()): Int =
        db.compileStatement(sql).use { stmt ->
            args.forEachIndexed { i, value -> stmt.bindValue(i + 1, value) }
            stmt.executeUpdateDelete()
        }

    // ------------------------------------------------------------------- reads

    /**
     * SELECT from a table or view.
     * @param columns null = all columns
     * @param orderBy e.g. "timestamp DESC" or "name, unit DESC"
     */
    fun query(
        table: String,
        where: Where = Where.NONE,
        columns: List<String>? = null,
        orderBy: String? = null,
        limit: Int? = null,
        offset: Int? = null,
    ): List<Row> {
        schema.requireTable(table)
        columns?.let { schema.requireColumns(table, it) }
        require(limit == null || limit >= 0) { "limit must be >= 0" }
        require(offset == null || offset >= 0) { "offset must be >= 0" }

        val select = columns?.joinToString(", ") { quoteIdentifier(it) } ?: "*"
        val sql = buildString {
            append("SELECT $select FROM ${quoteIdentifier(table)}")
            if (!where.isEmpty) append(" WHERE ${where.clause}")
            if (orderBy != null) append(" ORDER BY ${schema.normalizeOrderBy(table, orderBy)}")
            val effectiveLimit = limit ?: if (offset != null) -1 else null   // SQLite needs LIMIT before OFFSET
            if (effectiveLimit != null) append(" LIMIT $effectiveLimit")
            if (offset != null) append(" OFFSET $offset")
        }
        return rawQuery(sql, where.args)
    }

    fun queryOne(table: String, where: Where, orderBy: String? = null): Row? =
        query(table, where, orderBy = orderBy, limit = 1).firstOrNull()

    /** Looks up by the 'id' column (not for AppSetting, which is keyed by 'key'). */
    fun getById(table: String, id: Long): Row? = queryOne(table, Where.id(id))

    fun count(table: String, where: Where = Where.NONE): Long {
        schema.requireTable(table)
        val sql = "SELECT COUNT(*) AS n FROM ${quoteIdentifier(table)}" + if (where.isEmpty) "" else " WHERE ${where.clause}"
        return rawQuery(sql, where.args).first().long("n")
    }

    fun exists(table: String, where: Where): Boolean = count(table, where) > 0

    /**
     * Any SELECT (joins, aggregates) with typed '?' parameters.
     * The SQL text must be written by the developer, never built from user input.
     */
    fun rawQuery(sql: String, args: List<Any?> = emptyList()): List<Row> {
        // Binding through the cursor factory keeps Long/Double/null types; rawQuery(String[]) would send everything as text.
        val factory = SQLiteDatabase.CursorFactory { _, driver, editTable, query ->
            args.forEachIndexed { i, value -> query.bindValue(i + 1, value) }
            SQLiteCursor(driver, editTable, query)
        }
        return db.rawQueryWithFactory(factory, sql, emptyArray<String>(), "").use { it.toRows() }
    }

    fun rawQueryOne(sql: String, args: List<Any?> = emptyList()): Row? = rawQuery(sql, args).firstOrNull()

    // ------------------------------------------------------------ transactions

    /** Runs [block] atomically. Commits if it returns, rolls back if it throws. Nesting is allowed. */
    fun <T> transaction(block: () -> T): T {
        val database = db
        database.beginTransaction()
        try {
            val result = block()
            database.setTransactionSuccessful()
            return result
        } finally {
            database.endTransaction()
        }
    }

    companion object {
        @Volatile private var instance: MunshiDatabase? = null

        fun getInstance(context: Context): MunshiDatabase =
            instance ?: synchronized(this) {
                instance ?: MunshiDatabase(DatabaseHelper(context.applicationContext)).also { instance = it }
            }
    }
}

// ---------------------------------------------------------------- internals

private fun SQLiteProgram.bindValue(index: Int, value: Any?) {
    when (value) {
        null -> bindNull(index)
        is Boolean -> bindLong(index, if (value) 1L else 0L)
        is Int, is Long, is Short, is Byte -> bindLong(index, (value as Number).toLong())
        is Float, is Double -> bindDouble(index, (value as Number).toDouble())
        is ByteArray -> bindBlob(index, value)
        is String -> bindString(index, value)
        else -> bindString(index, value.toString())
    }
}

private fun Cursor.toRows(): List<Row> {
    val names = columnNames
    val rows = ArrayList<Row>(count)
    while (moveToNext()) {
        val row = LinkedHashMap<String, Any?>(names.size)
        for (i in names.indices) {
            row[names[i]] = when (getType(i)) {
                Cursor.FIELD_TYPE_NULL -> null
                Cursor.FIELD_TYPE_INTEGER -> getLong(i)
                Cursor.FIELD_TYPE_FLOAT -> getDouble(i)
                Cursor.FIELD_TYPE_BLOB -> getBlob(i)
                else -> getString(i)
            }
        }
        rows += row
    }
    return rows
}

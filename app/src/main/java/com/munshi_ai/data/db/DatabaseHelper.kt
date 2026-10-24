package com.munshi_ai.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Creates the database from assets/schema.sql on first run.
 *
 * @param name database file name; pass null for an in-memory database (used by tests).
 */
class DatabaseHelper(
    context: Context,
    name: String? = DB_NAME,
) : SQLiteOpenHelper(context.applicationContext, name, null, DB_VERSION) {

    private val appContext: Context = context.applicationContext

    /** Foreign keys are OFF by default in SQLite and must be enabled on every connection. */
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    /** SQLiteOpenHelper runs onCreate inside a transaction, so a failure leaves no half-built schema. */
    override fun onCreate(db: SQLiteDatabase) {
        val script = appContext.assets.open(SCHEMA_ASSET).bufferedReader().use { it.readText() }
        for (statement in SqlScriptParser.split(script)) {
            // PRAGMA foreign_keys is a no-op inside a transaction; it is handled in onConfigure.
            if (statement.startsWith("PRAGMA", ignoreCase = true)) continue
            db.execSQL(statement)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw UnsupportedOperationException(
            "No migration from v$oldVersion to v$newVersion. Write one here, " +
                "or uninstall the app to recreate the database during development."
        )
    }

    companion object {
        const val DB_NAME = "munshiai.db"
        const val DB_VERSION = 1
        const val SCHEMA_ASSET = "schema.sql"
    }
}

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
    private val scripts: Map<String, String>? = null,
) : SQLiteOpenHelper(context.applicationContext, name, null, DB_VERSION) {

    private val appContext: Context = context.applicationContext

    /** Foreign keys are OFF by default in SQLite and must be enabled on every connection. */
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    /** SQLiteOpenHelper runs onCreate inside a transaction, so a failure leaves no half-built schema. */
    override fun onCreate(db: SQLiteDatabase) {
        val script = readScript(SCHEMA_ASSET)
        for (statement in SqlScriptParser.split(script)) {
            // PRAGMA foreign_keys is a no-op inside a transaction; it is handled in onConfigure.
            if (statement.startsWith("PRAGMA", ignoreCase = true)) continue
            db.execSQL(statement)
        }
        applyExperimentalSchema(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) applyExperimentalSchema(db)
    }

    private fun applyExperimentalSchema(db: SQLiteDatabase) {
        val script = readScript("experimental_schema.sql")
        SqlScriptParser.split(script).forEach { db.execSQL(it) }
    }

    private fun readScript(name: String) = scripts?.get(name)
        ?: appContext.assets.open(name).bufferedReader().use { it.readText() }

    companion object {
        const val DB_NAME = "munshiai.db"
        const val DB_VERSION = 2
        const val SCHEMA_ASSET = "schema.sql"
    }
}

package com.munshi_ai.data.repository

import com.munshi_ai.data.db.DbTime
import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.data.db.Where
import com.munshi_ai.data.db.string

/** App and shop settings (currency, shop name, receipt text...). */
class SettingsRepository internal constructor(private val db: MunshiDatabase) {

    fun get(key: String): String? = db.setting(key)

    fun getAll(): Map<String, String> =
        db.query("AppSetting").associate { it.string("key") to it.string("value") }

    fun set(key: String, value: String): RepoResult<Unit> = guarded { doSet(key, value) }

    fun getCurrency(): CurrencyInfo = CurrencyInfo(
        code = db.setting("currencyCode") ?: "PKR",
        symbol = db.setting("currencySymbol") ?: "Rs",
    )

    /**
     * Changes the single, global currency. Existing amounts are NOT converted, so this is refused once
     * any transaction exists unless [force] is true.
     */
    fun setCurrency(code: String, symbol: String, force: Boolean = false): RepoResult<Unit> =
        guarded { doSetCurrency(code, symbol, force) }

    fun getShopName(): String = db.setting("shopName") ?: ""

    fun setShopName(name: String): RepoResult<Unit> = set("shopName", name.trim())

    private fun doSet(key: String, value: String): RepoResult<Unit> {
        val k = key.trim()
        if (k.isEmpty()) return fail(RepoError.INVALID_INPUT, "Setting key is required")
        db.transaction {
            upsert(k, value)
            Unit
        }
        return ok(Unit)
    }

    private fun doSetCurrency(code: String, symbol: String, force: Boolean): RepoResult<Unit> {
        val c = code.trim().uppercase()
        val s = symbol.trim()
        if (!Regex("[A-Z]{3}").matches(c)) return fail(RepoError.INVALID_INPUT, "Currency code must be 3 letters, e.g. PKR")
        if (s.isEmpty()) return fail(RepoError.INVALID_INPUT, "Currency symbol is required")
        if (!force && db.count("StoreTransaction") > 0) {
            return fail(
                RepoError.INVALID_INPUT,
                "Currency cannot be changed after transactions exist, because amounts are not converted",
            )
        }
        db.transaction {
            upsert("currencyCode", c)
            upsert("currencySymbol", s)
            Unit
        }
        return ok(Unit)
    }

    private fun upsert(key: String, value: String) {
        val updated = db.update(
            "AppSetting",
            mapOf("value" to value, "updatedAt" to DbTime.now()),
            Where.eq("key" to key),
        )
        if (updated == 0) db.insert("AppSetting", mapOf("key" to key, "value" to value))
    }
}

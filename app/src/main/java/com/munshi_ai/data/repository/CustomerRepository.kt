package com.munshi_ai.data.repository

import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.data.db.Where
import com.munshi_ai.data.db.string

/** Manual customer and alias operations, plus customer lists for the UI. Customers are shared by the whole app. */
class CustomerRepository internal constructor(private val db: MunshiDatabase) {

    /** Creates a customer (and aliases). Returns the new customer id. */
    fun createCustomer(customer: NewCustomer): RepoResult<Long> = guarded { doCreateCustomer(customer) }

    /** Allowed keys: name, nameUrdu, phone, address, creditLimit (null = no limit). */
    fun updateCustomer(id: Long, changes: Map<String, Any?>): RepoResult<Unit> = guarded { doUpdateCustomer(id, changes) }

    /** Soft delete / restore. A customer with a non-zero khata balance cannot be deactivated. */
    fun setCustomerActive(id: Long, active: Boolean): RepoResult<Unit> = guarded {
        when {
            !db.exists("Customer", Where.id(id)) -> fail(RepoError.NOT_FOUND, "Customer $id not found")
            !active && db.customerBalance(id) != 0.0 ->
                fail(RepoError.INVALID_INPUT, "Customer still has a khata balance; settle it before deactivating")
            else -> {
                db.updateById("Customer", id, mapOf("isActive" to active))
                ok(Unit)
            }
        }
    }

    fun getCustomer(id: Long): RepoResult<CustomerInfo> = guarded {
        val row = db.rawQueryOne("$BASE_SELECT WHERE c.id = ?", listOf(id))
        if (row == null) fail(RepoError.NOT_FOUND, "Customer $id not found") else ok(row.toCustomerInfo(listAliases(id)))
    }

    /** [search] matches name, Urdu name, phone and aliases. [onlyOwing] = balance greater than zero. */
    fun listCustomers(
        search: String? = null,
        includeInactive: Boolean = false,
        onlyOwing: Boolean = false,
        limit: Int = 200,
        offset: Int = 0,
    ): List<CustomerInfo> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<Any?>()
        if (!includeInactive) clauses += "x.isActive = 1"
        if (onlyOwing) clauses += "x.balance > 0"
        val term = search.clean()
        if (term != null) {
            val pattern = likePattern(term)
            clauses += "(x.name LIKE ? ESCAPE '\\' OR x.nameUrdu LIKE ? ESCAPE '\\' OR x.phone LIKE ? ESCAPE '\\' OR " +
                "x.id IN (SELECT customerId FROM CustomerAlias WHERE alias LIKE ? ESCAPE '\\'))"
            repeat(4) { args += pattern }
        }
        val sql = "SELECT x.* FROM ($BASE_SELECT) AS x" +
            (if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ")) +
            " ORDER BY x.name LIMIT ? OFFSET ?"
        args += limit
        args += offset
        return db.rawQuery(sql, args).map { it.toCustomerInfo() }
    }

    /** For search-as-you-type boxes. */
    fun searchCustomers(query: String, limit: Int = 10): List<CustomerInfo> = listCustomers(search = query, limit = limit)

    // ------------------------------------------------------------- aliases

    fun listAliases(customerId: Long): List<String> =
        db.query("CustomerAlias", Where.eq("customerId" to customerId), orderBy = "alias").map { it.string("alias") }

    /** An alias is another name the shopkeeper uses, e.g. 'Aslam bhai'. */
    fun addAlias(customerId: Long, alias: String): RepoResult<Long> = guarded {
        val a = alias.clean()
        when {
            a == null -> fail(RepoError.INVALID_INPUT, "Alias is required")
            !db.exists("Customer", Where.id(customerId)) -> fail(RepoError.NOT_FOUND, "Customer $customerId not found")
            db.exists("CustomerAlias", Where.eq("customerId" to customerId, "alias" to a)) ->
                fail(RepoError.DUPLICATE, "Alias '$a' already exists for this customer")
            else -> ok(db.insert("CustomerAlias", mapOf("customerId" to customerId, "alias" to a)))
        }
    }

    fun removeAlias(customerId: Long, alias: String): RepoResult<Unit> = guarded {
        val removed = db.delete("CustomerAlias", Where.eq("customerId" to customerId, "alias" to alias.trim()))
        if (removed == 0) fail(RepoError.NOT_FOUND, "Alias '$alias' not found for customer $customerId") else ok(Unit)
    }

    // ------------------------------------------------------------ internals

    private fun doCreateCustomer(c: NewCustomer): RepoResult<Long> {
        val name = c.name.clean() ?: return fail(RepoError.INVALID_INPUT, "Customer name is required")
        val limit = c.creditLimit
        if (limit != null && limit < 0.0) return fail(RepoError.INVALID_INPUT, "Credit limit cannot be negative")
        val aliases = c.aliases.mapNotNull { it.clean() }.distinctBy { it.lowercase() }

        val id = db.transaction {
            val customerId = db.insert(
                "Customer",
                mapOf(
                    "name" to name,
                    "nameUrdu" to c.nameUrdu.clean(),
                    "phone" to c.phone.clean(),
                    "address" to c.address.clean(),
                    "creditLimit" to limit?.round2(),
                ),
            )
            for (alias in aliases) {
                db.insert("CustomerAlias", mapOf("customerId" to customerId, "alias" to alias))
            }
            customerId
        }
        return ok(id)
    }

    private fun doUpdateCustomer(id: Long, changes: Map<String, Any?>): RepoResult<Unit> {
        if (changes.isEmpty()) return fail(RepoError.INVALID_INPUT, "Nothing to update")
        val unknown = changes.keys - EDITABLE_FIELDS
        if (unknown.isNotEmpty()) return fail(RepoError.INVALID_INPUT, "Fields not editable here: ${unknown.joinToString()}")
        if (!db.exists("Customer", Where.id(id))) return fail(RepoError.NOT_FOUND, "Customer $id not found")

        val values = changes.toMutableMap()
        if (values.containsKey("name")) {
            val name = (values["name"] as? String).clean() ?: return fail(RepoError.INVALID_INPUT, "Customer name cannot be empty")
            values["name"] = name
        }
        if (values.containsKey("creditLimit")) {
            val raw = values["creditLimit"]
            if (raw != null) {
                val n = (raw as? Number)?.toDouble() ?: return fail(RepoError.INVALID_INPUT, "creditLimit must be a number")
                if (n < 0.0) return fail(RepoError.INVALID_INPUT, "Credit limit cannot be negative")
                values["creditLimit"] = n.round2()
            }
        }
        db.updateById("Customer", id, values)
        return ok(Unit)
    }

    private companion object {
        val EDITABLE_FIELDS = setOf("name", "nameUrdu", "phone", "address", "creditLimit")

        const val BASE_SELECT =
            "SELECT c.*, COALESCE((SELECT ROUND(SUM(l.amount), 2) FROM LedgerEntry l WHERE l.customerId = c.id), 0) " +
                "AS balance FROM Customer c"
    }
}

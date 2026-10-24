package com.munshi_ai.data.repository

import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.data.db.Row
import com.munshi_ai.data.db.Where
import com.munshi_ai.data.db.long
import com.munshi_ai.data.db.string
import com.munshi_ai.data.db.stringOrNull

/**
 * Turns a product/customer reference (id, or a name as typed or spoken) into a database row.
 * Name matching order: exact name / Urdu name / alias, then partial match.
 * One match -> Success. Several -> AMBIGUOUS (with candidates). None -> NOT_FOUND.
 */
internal class EntityResolver(private val db: MunshiDatabase) {

    fun resolveProduct(ref: ProductRef): RepoResult<Row> {
        val id = ref.id
        if (id != null) {
            val row = db.queryOne("Product", Where.eq("id" to id, "isActive" to 1))
            return if (row != null) ok(row) else fail(RepoError.PRODUCT_NOT_FOUND, "No active product with id $id")
        }
        val name = ref.name.clean() ?: return fail(RepoError.INVALID_INPUT, "Product name or id is required")

        pickProduct(db.rawQuery(PRODUCT_EXACT, listOf(name, name, name)), name)?.let { return it }
        val pattern = likePattern(name)
        pickProduct(db.rawQuery(PRODUCT_PARTIAL, listOf(pattern, pattern, pattern)), name)?.let { return it }
        return fail(RepoError.PRODUCT_NOT_FOUND, "No product matches '$name'")
    }

    fun resolveCustomer(ref: CustomerRef): RepoResult<Row> {
        val id = ref.id
        if (id != null) {
            val row = db.queryOne("Customer", Where.eq("id" to id, "isActive" to 1))
            return if (row != null) ok(row) else fail(RepoError.CUSTOMER_NOT_FOUND, "No active customer with id $id")
        }
        val name = ref.name.clean() ?: return fail(RepoError.INVALID_INPUT, "Customer name or id is required")

        pickCustomer(db.rawQuery(CUSTOMER_EXACT, listOf(name, name, name)), name)?.let { return it }
        val pattern = likePattern(name)
        pickCustomer(db.rawQuery(CUSTOMER_PARTIAL, listOf(pattern, pattern, pattern)), name)?.let { return it }
        return fail(RepoError.CUSTOMER_NOT_FOUND, "No customer matches '$name'")
    }

    private fun pickProduct(rows: List<Row>, query: String): RepoResult<Row>? = when {
        rows.size == 1 -> ok(rows[0])
        rows.size > 1 -> fail(
            RepoError.PRODUCT_AMBIGUOUS,
            "'$query' matches ${rows.size} products",
            rows.map { Candidate(it.long("id"), "${it.string("name")} (${it.string("unit")})") },
        )
        else -> null
    }

    private fun pickCustomer(rows: List<Row>, query: String): RepoResult<Row>? = when {
        rows.size == 1 -> ok(rows[0])
        rows.size > 1 -> fail(
            RepoError.CUSTOMER_AMBIGUOUS,
            "'$query' matches ${rows.size} customers",
            rows.map { row ->
                val label = buildString {
                    append(row.string("name"))
                    row.stringOrNull("phone")?.let { append(" - ").append(it) }
                    row.stringOrNull("address")?.let { append(" - ").append(it) }
                }
                Candidate(row.long("id"), label)
            },
        )
        else -> null
    }

    private companion object {
        const val PRODUCT_EXACT = """
            SELECT DISTINCT p.* FROM Product p
            LEFT JOIN ProductAlias a ON a.productId = p.id
            WHERE p.isActive = 1 AND (p.name = ? OR p.nameUrdu = ? OR a.alias = ?)
        """

        const val PRODUCT_PARTIAL = """
            SELECT DISTINCT p.* FROM Product p
            LEFT JOIN ProductAlias a ON a.productId = p.id
            WHERE p.isActive = 1 AND (p.name LIKE ? ESCAPE '\' OR p.nameUrdu LIKE ? ESCAPE '\' OR a.alias LIKE ? ESCAPE '\')
        """

        const val CUSTOMER_EXACT = """
            SELECT DISTINCT c.* FROM Customer c
            LEFT JOIN CustomerAlias a ON a.customerId = c.id
            WHERE c.isActive = 1 AND (c.name = ? OR c.nameUrdu = ? OR a.alias = ?)
        """

        const val CUSTOMER_PARTIAL = """
            SELECT DISTINCT c.* FROM Customer c
            LEFT JOIN CustomerAlias a ON a.customerId = c.id
            WHERE c.isActive = 1 AND (c.name LIKE ? ESCAPE '\' OR c.nameUrdu LIKE ? ESCAPE '\' OR a.alias LIKE ? ESCAPE '\')
        """
    }
}

package com.munshi_ai.data.repository

import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.data.db.Where
import com.munshi_ai.data.db.long
import com.munshi_ai.data.db.string

/** Manual product, alias and category operations, plus product lists for the UI. */
class ProductRepository internal constructor(private val db: MunshiDatabase) {

    // ------------------------------------------------------------ products

    /** Creates a product (and its opening stock and aliases). Returns the new product id. */
    fun createProduct(product: NewProduct): RepoResult<Long> = guarded { doCreateProduct(product) }

    /**
     * Changes product fields. Allowed keys: name, nameUrdu, categoryId, unit, sellingPrice, costPrice,
     * lowStockThreshold. Stock is changed only through InventoryRepository.
     */
    fun updateProduct(id: Long, changes: Map<String, Any?>): RepoResult<Unit> = guarded { doUpdateProduct(id, changes) }

    /** Soft delete / restore. Inactive products are hidden from lists and from name matching. */
    fun setProductActive(id: Long, active: Boolean): RepoResult<Unit> = guarded {
        if (!db.exists("Product", Where.id(id))) {
            fail(RepoError.NOT_FOUND, "Product $id not found")
        } else {
            db.updateById("Product", id, mapOf("isActive" to active))
            ok(Unit)
        }
    }

    fun getProduct(id: Long): RepoResult<ProductInfo> = guarded {
        val row = db.rawQueryOne(
            "SELECT p.*, c.name AS categoryName FROM Product p LEFT JOIN Category c ON c.id = p.categoryId WHERE p.id = ?",
            listOf(id),
        )
        if (row == null) fail(RepoError.NOT_FOUND, "Product $id not found") else ok(row.toProductInfo(listAliases(id)))
    }

    /** [search] matches name, Urdu name and aliases (partial, case-insensitive). */
    fun listProducts(
        search: String? = null,
        categoryId: Long? = null,
        includeInactive: Boolean = false,
        lowStockOnly: Boolean = false,
        limit: Int = 200,
        offset: Int = 0,
    ): List<ProductInfo> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<Any?>()
        if (!includeInactive) clauses += "p.isActive = 1"
        if (categoryId != null) {
            clauses += "p.categoryId = ?"
            args += categoryId
        }
        if (lowStockOnly) clauses += "p.stockQuantity <= p.lowStockThreshold"
        val term = search.clean()
        if (term != null) {
            val pattern = likePattern(term)
            clauses += "(p.name LIKE ? ESCAPE '\\' OR p.nameUrdu LIKE ? ESCAPE '\\' OR " +
                "p.id IN (SELECT productId FROM ProductAlias WHERE alias LIKE ? ESCAPE '\\'))"
            repeat(3) { args += pattern }
        }
        val sql = "SELECT p.*, c.name AS categoryName FROM Product p LEFT JOIN Category c ON c.id = p.categoryId" +
            (if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ")) +
            " ORDER BY p.name LIMIT ? OFFSET ?"
        args += limit
        args += offset
        return db.rawQuery(sql, args).map { it.toProductInfo() }
    }

    /** For search-as-you-type boxes. */
    fun searchProducts(query: String, limit: Int = 10): List<ProductInfo> = listProducts(search = query, limit = limit)

    // ------------------------------------------------------------- aliases

    fun listAliases(productId: Long): List<String> =
        db.query("ProductAlias", Where.eq("productId" to productId), orderBy = "alias").map { it.string("alias") }

    /** An alias is another name the shopkeeper uses, e.g. 'doodh', 'dodh', 'milk'. Must be unique across products. */
    fun addAlias(productId: Long, alias: String): RepoResult<Long> = guarded {
        val a = alias.clean()
        when {
            a == null -> fail(RepoError.INVALID_INPUT, "Alias is required")
            !db.exists("Product", Where.id(productId)) -> fail(RepoError.NOT_FOUND, "Product $productId not found")
            db.exists("ProductAlias", Where.eq("alias" to a)) -> fail(RepoError.DUPLICATE, "Alias '$a' is already used")
            else -> ok(db.insert("ProductAlias", mapOf("productId" to productId, "alias" to a)))
        }
    }

    fun removeAlias(productId: Long, alias: String): RepoResult<Unit> = guarded {
        val removed = db.delete("ProductAlias", Where.eq("productId" to productId, "alias" to alias.trim()))
        if (removed == 0) fail(RepoError.NOT_FOUND, "Alias '$alias' not found for product $productId") else ok(Unit)
    }

    // ---------------------------------------------------------- categories

    fun listCategories(): List<CategoryInfo> = db.rawQuery(
        "SELECT c.id AS id, c.name AS name, " +
            "(SELECT COUNT(*) FROM Product p WHERE p.categoryId = c.id AND p.isActive = 1) AS productCount " +
            "FROM Category c ORDER BY c.name",
    ).map { CategoryInfo(it.long("id"), it.string("name"), it.long("productCount")) }

    fun createCategory(name: String): RepoResult<Long> = guarded {
        val n = name.clean()
        when {
            n == null -> fail(RepoError.INVALID_INPUT, "Category name is required")
            db.exists("Category", Where.eq("name" to n)) -> fail(RepoError.DUPLICATE, "Category '$n' already exists")
            else -> ok(db.insert("Category", mapOf("name" to n)))
        }
    }

    fun renameCategory(id: Long, newName: String): RepoResult<Unit> = guarded {
        val n = newName.clean()
        when {
            n == null -> fail(RepoError.INVALID_INPUT, "Category name is required")
            !db.exists("Category", Where.id(id)) -> fail(RepoError.NOT_FOUND, "Category $id not found")
            else -> {
                db.updateById("Category", id, mapOf("name" to n))
                ok(Unit)
            }
        }
    }

    /** Products in the category are kept and become uncategorised. */
    fun deleteCategory(id: Long): RepoResult<Unit> = guarded {
        if (db.deleteById("Category", id) == 0) fail(RepoError.NOT_FOUND, "Category $id not found") else ok(Unit)
    }

    // ------------------------------------------------------------ internals

    /** Case-insensitive lookup; creates the category if it does not exist yet. */
    private fun findOrCreateCategory(name: String): Long {
        val existing = db.queryOne("Category", Where.eq("name" to name))
        return existing?.long("id") ?: db.insert("Category", mapOf("name" to name))
    }

    private fun doCreateProduct(p: NewProduct): RepoResult<Long> {
        val name = p.name.clean() ?: return fail(RepoError.INVALID_INPUT, "Product name is required")
        if (p.sellingPrice < 0.0 || p.costPrice < 0.0 || p.lowStockThreshold < 0.0 || p.openingStock < 0.0) {
            return fail(RepoError.INVALID_INPUT, "Prices, low-stock threshold and opening stock cannot be negative")
        }
        val unit = p.unit.clean() ?: "pcs"
        if (db.exists("Product", Where.eq("name" to name, "unit" to unit, "isActive" to 1))) {
            return fail(RepoError.DUPLICATE, "An active product '$name' ($unit) already exists")
        }
        val aliases = p.aliases.mapNotNull { it.clean() }.distinctBy { it.lowercase() }
            .filter { !it.equals(name, ignoreCase = true) && !db.exists("ProductAlias", Where.eq("alias" to it)) }

        val id = db.transaction {
            val productId = db.insert(
                "Product",
                mapOf(
                    "name" to name,
                    "nameUrdu" to p.nameUrdu.clean(),
                    "categoryId" to (p.categoryId ?: p.categoryName.clean()?.let { findOrCreateCategory(it) }),
                    "unit" to unit,
                    "sellingPrice" to p.sellingPrice.round2(),
                    "costPrice" to p.costPrice.round2(),
                    "lowStockThreshold" to p.lowStockThreshold,
                ),
            )
            if (p.openingStock > 0.0) {
                db.insert(
                    "InventoryMovement",
                    mapOf("productId" to productId, "movementType" to "OPENING", "quantity" to p.openingStock),
                )
            }
            for (alias in aliases) {
                db.insert("ProductAlias", mapOf("productId" to productId, "alias" to alias))
            }
            productId
        }
        return ok(id)
    }

    private fun doUpdateProduct(id: Long, changes: Map<String, Any?>): RepoResult<Unit> {
        if (changes.isEmpty()) return fail(RepoError.INVALID_INPUT, "Nothing to update")
        val unknown = changes.keys - EDITABLE_FIELDS
        if (unknown.isNotEmpty()) return fail(RepoError.INVALID_INPUT, "Fields not editable here: ${unknown.joinToString()}")
        if (!db.exists("Product", Where.id(id))) return fail(RepoError.NOT_FOUND, "Product $id not found")

        val values = changes.toMutableMap()
        if (values.containsKey("name")) {
            val name = (values["name"] as? String).clean() ?: return fail(RepoError.INVALID_INPUT, "Product name cannot be empty")
            values["name"] = name
        }
        for (field in listOf("sellingPrice", "costPrice", "lowStockThreshold")) {
            val v = values[field] ?: continue
            val n = (v as? Number)?.toDouble() ?: return fail(RepoError.INVALID_INPUT, "$field must be a number")
            if (n < 0.0) return fail(RepoError.INVALID_INPUT, "$field cannot be negative")
            values[field] = if (field == "lowStockThreshold") n else n.round2()
        }
        db.updateById("Product", id, values)
        return ok(Unit)
    }

    private companion object {
        val EDITABLE_FIELDS = setOf(
            "name", "nameUrdu", "categoryId", "unit", "sellingPrice", "costPrice", "lowStockThreshold",
        )
    }
}

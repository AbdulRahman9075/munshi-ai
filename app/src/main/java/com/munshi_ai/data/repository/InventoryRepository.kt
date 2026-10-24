package com.munshi_ai.data.repository

import com.munshi_ai.data.db.MunshiDatabase
import com.munshi_ai.data.db.Row
import com.munshi_ai.data.db.Where
import com.munshi_ai.data.db.double
import com.munshi_ai.data.db.long
import com.munshi_ai.data.db.string

/**
 * Stock operations.
 *  - checkStock -> STOCK_CHECK intent
 *  - addStock   -> STOCK_ADD intent
 * Stock only ever changes by inserting InventoryMovement rows (a database trigger updates Product.stockQuantity).
 */
class InventoryRepository internal constructor(
    private val db: MunshiDatabase,
    private val resolver: EntityResolver,
) {

    // ============================================================ AI intents

    /** STOCK_CHECK: how much of a product is in stock. */
    fun checkStock(product: ProductRef): RepoResult<StockInfo> = guarded {
        when (val r = resolver.resolveProduct(product)) {
            is RepoResult.Success -> ok(r.data.toStockInfo())
            is RepoResult.Failure -> r
        }
    }

    /** STOCK_ADD: stock received (a purchase). Optionally updates prices or creates the product. */
    fun addStock(request: StockAddRequest): RepoResult<StockAddResult> = guarded { doAddStock(request) }

    // ====================================================== manual / UI

    /** Sets stock to a counted quantity (stock-take). Records the difference as an ADJUSTMENT. */
    fun adjustStock(productId: Long, countedQuantity: Double, note: String? = null): RepoResult<StockAdjustResult> =
        guarded {
            if (countedQuantity < 0.0) {
                fail(RepoError.INVALID_INPUT, "Counted quantity cannot be negative")
            } else {
                val row = db.getById("Product", productId)
                if (row == null) {
                    fail(RepoError.NOT_FOUND, "Product $productId not found")
                } else {
                    val previous = row.double("stockQuantity")
                    val change = (countedQuantity - previous).round3()
                    if (change != 0.0) {
                        db.insert(
                            "InventoryMovement",
                            mapOf(
                                "productId" to productId,
                                "movementType" to "ADJUSTMENT",
                                "quantity" to change,
                                "note" to note.clean(),
                            ),
                        )
                    }
                    ok(adjustResult(row, productId))
                }
            }
        }

    /** Stock lost to damage, expiry or theft. [quantity] is a positive amount to remove. */
    fun recordWastage(productId: Long, quantity: Double, note: String? = null): RepoResult<StockAdjustResult> =
        guarded {
            val qty = quantity.round3()
            if (qty <= 0.0) {
                fail(RepoError.INVALID_INPUT, "Quantity must be greater than zero")
            } else {
                val row = db.getById("Product", productId)
                if (row == null) {
                    fail(RepoError.NOT_FOUND, "Product $productId not found")
                } else {
                    db.insert(
                        "InventoryMovement",
                        mapOf(
                            "productId" to productId,
                            "movementType" to "WASTAGE",
                            "quantity" to -qty,
                            "note" to note.clean(),
                        ),
                    )
                    ok(adjustResult(row, productId))
                }
            }
        }

    /** Products at or below their low-stock threshold (for alerts). */
    fun listLowStock(): List<StockInfo> =
        db.query("Product", Where.raw("isActive = 1 AND stockQuantity <= lowStockThreshold"), orderBy = "name")
            .map { it.toStockInfo() }

    /** Stock history, newest first. [productId] null = all products. */
    fun listMovements(productId: Long? = null, limit: Int = 50, offset: Int = 0): List<MovementInfo> {
        val args = mutableListOf<Any?>()
        var where = ""
        if (productId != null) {
            where = " WHERE m.productId = ?"
            args += productId
        }
        args += limit
        args += offset
        return db.rawQuery(
            "SELECT m.id AS id, m.productId AS productId, p.name AS productName, p.unit AS unit, " +
                "m.movementType AS movementType, m.quantity AS quantity, " +
                "m.referenceTransactionId AS referenceTransactionId, m.note AS note, m.timestamp AS timestamp " +
                "FROM InventoryMovement m JOIN Product p ON p.id = m.productId" + where +
                " ORDER BY m.timestamp DESC, m.id DESC LIMIT ? OFFSET ?",
            args,
        ).map { it.toMovement() }
    }

    // ------------------------------------------------------------ internals

    /** [before] is the product row read before the change; the new stock is read fresh. */
    private fun adjustResult(before: Row, productId: Long): StockAdjustResult {
        val after = db.getById("Product", productId)!!
        val previous = before.double("stockQuantity").round3()
        val now = after.double("stockQuantity").round3()
        return StockAdjustResult(
            productId = productId,
            productName = after.string("name"),
            unit = after.string("unit"),
            previousStock = previous,
            newStock = now,
            change = (now - previous).round3(),
        )
    }

    private fun doAddStock(req: StockAddRequest): RepoResult<StockAddResult> {
        val qty = req.quantity.round3()
        if (qty <= 0.0) return fail(RepoError.INVALID_INPUT, "Quantity must be greater than zero")
        val cost = req.costPrice
        val selling = req.sellingPrice
        if ((cost != null && cost < 0.0) || (selling != null && selling < 0.0)) {
            return fail(RepoError.INVALID_INPUT, "Prices cannot be negative")
        }

        var found: Row? = null
        when (val r = resolver.resolveProduct(req.product)) {
            is RepoResult.Success -> found = r.data
            is RepoResult.Failure -> {
                val canCreate = r.error == RepoError.PRODUCT_NOT_FOUND &&
                    req.createIfMissing &&
                    req.product.id == null &&
                    req.product.name.clean() != null
                if (!canCreate) return r
            }
        }
        val existing: Row? = found
        val newName: String? = if (existing == null) req.product.name.clean() else null
        if (existing == null && selling == null) {
            return fail(RepoError.INVALID_INPUT, "A selling price is required to create a new product")
        }
        val unit = req.unit.clean() ?: "pcs"
        val previousStock = existing?.double("stockQuantity") ?: 0.0

        val productId = db.transaction {
            val id: Long
            if (existing != null) {
                id = existing.long("id")
                val updates = mutableMapOf<String, Any?>()
                if (cost != null) updates["costPrice"] = cost.round2()
                if (selling != null) updates["sellingPrice"] = selling.round2()
                if (updates.isNotEmpty()) db.updateById("Product", id, updates)
            } else {
                id = db.insert(
                    "Product",
                    mapOf(
                        "name" to newName,
                        "unit" to unit,
                        "sellingPrice" to selling?.round2(),
                        "costPrice" to (cost ?: 0.0).round2(),
                    ),
                )
            }
            db.insert(
                "InventoryMovement",
                mapOf(
                    "productId" to id,
                    "movementType" to "PURCHASE",
                    "quantity" to qty,
                    "note" to req.notes.clean(),
                ),
            )
            id
        }

        val after = db.getById("Product", productId)!!
        return ok(
            StockAddResult(
                productId = productId,
                productName = after.string("name"),
                unit = after.string("unit"),
                quantityAdded = qty,
                previousStock = previousStock.round3(),
                newStock = after.double("stockQuantity").round3(),
                productCreated = existing == null,
            ),
        )
    }
}

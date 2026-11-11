package com.munshi_ai.experimental

import com.munshi_ai.command.MunshiCommandRepositoryAdapter
import com.munshi_ai.command.UnitConverter
import com.munshi_ai.data.db.*
import com.munshi_ai.data.repository.*
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor

data class ExperimentalOutcome(val lines: List<String>)
data class ExperimentalPreview(val token: String, val lines: List<String>, val intents: String, val readOnly: Boolean)
sealed class ExperimentalPreparation {
    data class Ready(val preview: ExperimentalPreview) : ExperimentalPreparation()
    data class Information(val title: String, val lines: List<String>) : ExperimentalPreparation()
}

/** Separate from the legacy adapter. Every simulated preview is rolled back; confirmed batches are atomic. */
class ExperimentalRepository(private val db: MunshiDatabase, private val repo: MunshiRepository) {
    private val resolver = EntityResolver(db)
    private val legacy by lazy { MunshiCommandRepositoryAdapter(repo) }
    private val session = UUID.randomUUID().toString()
    private data class Undo(val kind: String, val id: Long, val quantity: Double = 0.0, val values: Map<String, Any?> = emptyMap())
    private data class Effect(val lines: List<String>, val undo: Undo? = null)
    private data class Ticket(val calls: String, val fingerprint: String, val preview: ExperimentalPreview)
    private class Simulation(val effect: Effect, val fingerprint: String) : RuntimeException()
    private val tickets = LinkedHashMap<String, Ticket>()
    private var lastUndo: Undo? = null
    private var undoFingerprint: String? = null
    private var pendingDraft: JSONObject? = null

    @Synchronized fun discardPreview(token: String) { tickets.remove(token) }
    @Synchronized fun clearDraft() { pendingDraft = null }

    @Synchronized fun sessionContext(): JSONObject = JSONObject().put("session_id", session)
        .put("undo_available", lastUndo != null && undoFingerprint == fingerprint())
        .also { ctx -> pendingDraft?.let { ctx.put("pending_request", it) } }

    @Synchronized fun prepare(raw: String, contract: V4Contract): ExperimentalPreparation {
        val plan = contract.parse(raw)
        val status = plan.getString("status")
        if (status == "reject") {
            pendingDraft = null
            return ExperimentalPreparation.Information("Nothing changed", listOf("Request not prepared: ${plan.getString("reason").replace('_', ' ')}."))
        }
        if (status == "clarify") {
            pendingDraft = JSONObject().put("draft_calls", plan.getJSONArray("draft_calls")).put("state", "awaiting_clarification")
            val issues = plan.getJSONArray("issues")
            val details = (0 until issues.length()).map {
                val issue = issues.getJSONObject(it)
                "Action ${issue.getInt("call_index") + 1}: ${issue.getString("reason").replace('_', ' ')} — " +
                    issue.getString("path").removePrefix("/arguments/").replace('/', ' ')
            }
            return ExperimentalPreparation.Information("Please clarify", details)
        }
        val cs = plan.getJSONArray("calls")
        gate(cs)
        val simulation = try {
            db.transaction {
                val before = fingerprint()
                throw Simulation(executeAll(cs), before)
            }
        } catch (s: Simulation) { s }
        val token = UUID.randomUUID().toString()
        val readOnly = (0 until cs.length()).all { cs.getJSONObject(it).getString("name") in READ_ONLY }
        val preview = ExperimentalPreview(token, simulation.effect.lines,
            (0 until cs.length()).joinToString(",") { cs.getJSONObject(it).getString("name") }, readOnly)
        if (tickets.size >= 24) tickets.remove(tickets.keys.first())
        tickets[token] = Ticket(cs.toString(), simulation.fingerprint, preview)
        pendingDraft = null
        return ExperimentalPreparation.Ready(preview)
    }

    @Synchronized fun commit(token: String): RepoResult<ExperimentalOutcome> = try {
        val saved = db.queryOne("ExperimentalBatch", Where.eq("token" to token))
        if (saved != null) ok(ExperimentalOutcome(strings(JSONArray(saved.string("resultJson"))))) else {
            val ticket = tickets[token] ?: error("This preview expired. Send the command again.")
            val cs = JSONArray(ticket.calls)
            var effect: Effect? = null
            db.transaction {
                gate(cs)
                require(fingerprint() == ticket.fingerprint) { "Shop records changed after this preview. Send the command again." }
                val applied = executeAll(cs); effect = applied
                db.insert("ExperimentalBatch", mapOf("token" to token, "planJson" to cs.toString(), "resultJson" to JSONArray(applied.lines).toString()))
            }
            if (!ticket.preview.readOnly) {
                lastUndo = effect!!.undo
                undoFingerprint = if (lastUndo != null) fingerprint() else null
            }
            ok(ExperimentalOutcome(effect!!.lines))
        }
    } catch (e: Exception) { fail(RepoError.INVALID_INPUT, e.message ?: "Could not confirm this plan") }

    private fun gate(cs: JSONArray) {
        val features = ExperimentalFeatures.from(repo.settings.getAll())
        require(features.modelEnabled) { "The v4 model is turned off in Settings → Experimental." }
        require(repo.settings.getCurrency().code == "PKR") { "The v4 model uses PKR. Switch back to the standard assistant for another currency." }
        val customers = LinkedHashSet<String>()
        fun names(v: Any?) {
            if (v is JSONObject) for (key in v.keys()) {
                val x = v.get(key); if (key == "customer" && x is String) customers += x.lowercase(); names(x)
            } else if (v is JSONArray) for (i in 0 until v.length()) names(v.get(i))
        }; names(cs)
        if (customers.size > 1) features.require(ExperimentalOptions.CUSTOMERS)
        fun checkCall(name: String, a: JSONObject) {
            when (name) {
                "make_sale" -> {
                    val items = a.getJSONArray("items")
                    if (items.length() > 1 || a.has("total_amount") || a.has("discount_amount")) features.require(ExperimentalOptions.BASKETS)
                    if (a.getJSONObject("payment").getString("mode") == "mixed") features.require(ExperimentalOptions.MIXED)
                    for (i in 0 until items.length()) if (items.getJSONObject(i).let { it.has("costPrice") || it.has("sellPrice") || it.has("line_total") }) features.require(ExperimentalOptions.PRICES)
                }
                "set_price" -> features.require(ExperimentalOptions.PRICES)
                "quote_sale" -> features.require(ExperimentalOptions.QUOTES)
                "refund_sale" -> features.require(ExperimentalOptions.REFUNDS)
                "exchange_sale" -> {
                    features.require(ExperimentalOptions.EXCHANGES); features.require(ExperimentalOptions.REFUNDS)
                    checkCall("make_sale", a.getJSONObject("replacement"))
                }
                "void_sale", "reverse_payment" -> features.require(ExperimentalOptions.REVERSALS)
                "undo_last" -> features.require(ExperimentalOptions.UNDO)
            }
        }
        for (i in 0 until cs.length()) cs.getJSONObject(i).let { checkCall(it.getString("name"), it.getJSONObject("arguments")) }
    }

    private fun executeAll(cs: JSONArray): Effect {
        val lines = ArrayList<String>(); var undo: Undo? = null
        for (i in 0 until cs.length()) {
            val c = cs.getJSONObject(i); val effect = execute(c.getString("name"), c.getJSONObject("arguments"))
            lines += effect.lines
            if (c.getString("name") !in READ_ONLY) undo = effect.undo
        }
        return Effect(lines, undo)
    }

    private fun execute(name: String, a: JSONObject): Effect = when (name) {
        "make_sale" -> makeSale(a)
        "quote_sale" -> quote(a)
        "refund_sale" -> returnSale(a)
        "exchange_sale" -> {
            val returned = returnSale(a.getJSONObject("return")); val sold = makeSale(a.getJSONObject("replacement"))
            Effect(listOf("Linked exchange:") + returned.lines + sold.lines)
        }
        "void_sale" -> voidSale(a.getJSONObject("original_sale"))
        "reverse_payment" -> reversePayment(a.getJSONObject("payment_reference"))
        "undo_last" -> undoLast()
        "record_payment" -> {
            val customer = a.getString("customer"); val amount = a.getDouble("amount")
            val result = take(repo.ledger.recordPayment(PaymentRequest(CustomerRef(name = customer), amount,
                method = if (a.optString("method") == "digital") PaymentMethod.OTHER else PaymentMethod.CASH,
                notes = a.optString("payer").takeIf { it.isNotBlank() }?.let { "Payer: $it" }, source = InputSource.AI_TEXT)))
            Effect(listOf("Receive ${money(amount)} from ${result.customerName}" + a.optString("payer").takeIf { it.isNotBlank() }?.let { " (paid by $it)" }.orEmpty() + ". Balance ${money(result.newBalance)}; payment P-${result.entryId}."), Undo("payment", result.entryId))
        }
        "check_balance" -> {
            val b = take(repo.ledger.checkBalance(CustomerRef(name = a.getString("customer"))))
            Effect(listOf("${b.customerName}: balance ${money(b.balance)}."))
        }
        "check_stock" -> {
            val p = take(repo.inventory.checkStock(ProductRef(name = a.getString("product"))))
            Effect(listOf("${p.name}: ${quantity(p.stockQuantity)} ${p.unit} available."))
        }
        "sales_report" -> {
            val report = take(legacy.salesReport(a.getString("period"))) as SalesReport
            Effect(listOf("Sales ${report.fromDate} to ${report.toDate}: ${money(report.summary.totalSales)}; collected ${money(report.summary.cashCollected)}."))
        }
        "add_stock" -> {
            val p = product(a.getString("product")); val qty = converted(a.getDouble("quantity"), a.getString("unit"), p.string("unit"))
            val r = take(repo.inventory.addStock(StockAddRequest(ProductRef(id = p.long("id")), qty)))
            Effect(listOf("Add ${quantity(qty)} ${r.unit} ${r.productName}; stock ${quantity(r.newStock)}."), Undo("stock", p.long("id"), qty))
        }
        "add_product" -> {
            val id = take(repo.products.createProduct(NewProduct(a.getString("product"), a.getDouble("sellPrice"),
                unit = UnitConverter.canonical(a.getString("unit")), costPrice = a.getDouble("costPrice"), openingStock = a.getDouble("quantity"))))
            Effect(listOf("Create ${a.getString("product")}: cost ${money(a.getDouble("costPrice"))}, sell ${money(a.getDouble("sellPrice"))}, opening stock ${a.get("quantity")} ${a.getString("unit")}."), Undo("product", id, a.getDouble("quantity")))
        }
        "set_price" -> {
            val p = product(a.getString("product")); val factor = converted(1.0, a.getString("unit"), p.string("unit"), discrete = false)
            val changes = LinkedHashMap<String, Any?>(); val old = LinkedHashMap<String, Any?>()
            for ((input, column) in listOf("costPrice" to "costPrice", "sellPrice" to "sellingPrice")) if (a.has(input)) {
                val price = a.getDouble(input) / factor
                require(abs(price - price.round2()) < 0.0000001) { "Price on this unit converts below a paisa; specify the product's stored unit." }
                changes[column] = price; old[column] = p.double(column)
            }
            take(repo.products.updateProduct(p.long("id"), changes))
            Effect(listOf("Update ${p.string("name")} per ${p.string("unit")}: " + changes.entries.joinToString { "${it.key} ${money((it.value as Number).toDouble())}" }), Undo("prices", p.long("id"), values = old))
        }
        else -> error("Unsupported operation '$name'")
    }

    private fun makeSale(a: JSONObject): Effect {
        val items = a.getJSONArray("items"); val lines = ArrayList<SaleItemInput>(); val descriptions = ArrayList<String>()
        var subtotal = 0.0
        for (i in 0 until items.length()) {
            val x = items.getJSONObject(i); val p = product(x.getString("product")); val originalQuantity = x.getDouble("quantity")
            val qty = converted(originalQuantity, x.getString("unit"), p.string("unit"))
            val factor = originalQuantity / qty
            val rate = if (x.has("sellPrice")) x.getDouble("sellPrice") * factor else p.double("sellingPrice")
            val cost = if (x.has("costPrice")) x.getDouble("costPrice") * factor else null
            val computed = (qty * rate).round2()
            val total = if (x.has("line_total")) x.getDouble("line_total") else computed
            if (x.has("line_total") && x.has("sellPrice")) require(sameMoney(computed, total)) { "Item ${i + 1}: selling price and line total conflict." }
            subtotal += total
            lines += SaleItemInput(ProductRef(id = p.long("id")), qty, rate, cost, total)
            descriptions += "${p.string("name")} ${quantity(originalQuantity)} ${x.getString("unit")} = ${money(total)}" +
                if (x.has("costPrice")) " (cost ${money(x.getDouble("costPrice"))} per ${x.getString("unit")})" else ""
        }
        subtotal = subtotal.round2(); var discount = a.optDouble("discount_amount", 0.0)
        if (a.has("total_amount")) {
            val stated = a.getDouble("total_amount")
            if (a.has("discount_amount")) require(sameMoney(subtotal - discount, stated)) { "Line totals, discount and basket total disagree." }
            else {
                require(stated <= subtotal + 0.001) { "Stated total exceeds the calculated basket. Supply the intended line prices." }
                discount = (subtotal - stated).round2()
            }
        }
        val total = (subtotal - discount).round2(); require(total > 0 && discount >= 0) { "Sale total must be positive." }
        val payment = a.getJSONObject("payment"); val mode = payment.getString("mode")
        val paid = when (mode) { "cash" -> total; "credit" -> 0.0; else -> payment.getDouble("paid_amount") }
        if (payment.has("paid_amount")) require(sameMoney(payment.getDouble("paid_amount"), paid)) { "Amount paid disagrees with the payment mode." }
        if (payment.has("credit_amount")) require(sameMoney(payment.getDouble("credit_amount"), total - paid)) { "Cash plus credit must equal the sale total." }
        if (payment.has("tendered_amount") || payment.has("change_amount")) {
            require(payment.has("tendered_amount") && payment.has("change_amount")) { "Specify both cash tendered and change." }
            require(sameMoney(payment.getDouble("tendered_amount") - payment.getDouble("change_amount"), paid)) { "Tendered cash minus change differs from the payment." }
        }
        val req = SaleRequest(lines, a.optString("customer").takeIf { it.isNotBlank() }?.let { CustomerRef(name = it) },
            discount = discount, amountPaid = paid, source = InputSource.AI_TEXT)
        val sold = take(if (mode == "cash") repo.sales.recordSale(req) else repo.sales.recordCreditSale(req))
        val h = sold.transaction.header
        return Effect(listOf("${h.receiptNo}: ${h.customerName ?: "Walk-in"} — " + descriptions.joinToString("; ") +
            ". Total ${money(total)}, discount ${money(discount)}, paid ${money(paid)}, credit ${money(total - paid)}."), Undo("sale", h.id))
    }

    private fun quote(a: JSONObject): Effect {
        val items = a.getJSONArray("items"); val result = ArrayList<String>()
        for (i in 0 until items.length()) {
            val x = items.getJSONObject(i); val p = product(x.getString("product")); val rate = p.double("sellingPrice")
            require(rate > 0) { "${p.string("name")} needs a selling price before quoting." }
            val budget = x.getDouble("spend_amount"); val unit = p.string("unit")
            val scale = when (UnitConverter.canonical(unit)) { "dozen" -> 12.0; "kg", "g", "litre", "ml", "pao" -> 1000.0; else -> 1.0 }
            val qty = floor(minOf(budget / rate, p.double("stockQuantity")) * scale + 0.00000001) / scale
            require(qty > 0) { "Budget or available stock cannot cover one saleable unit of ${p.string("name")}." }
            val amount = (qty * rate).round2()
            result += "Quote only: ${quantity(qty)} $unit ${p.string("name")} for ${money(amount)}; unused budget ${money(budget - amount)}. Nothing sold."
        }; return Effect(result)
    }

    private fun originalSale(ref: JSONObject): Row {
        val byReceipt = ref.optString("receipt").takeIf { it.isNotBlank() }?.let { value ->
            val normalized = value.map { if (it.isDigit()) Character.digit(it, 10).digitToChar() else it }.joinToString("")
            db.rawQueryOne("SELECT * FROM StoreTransaction WHERE type='SALE' AND (receiptNo=? OR id=?)", listOf(normalized, normalized.toLongOrNull()))
                ?: error("Original sale '$value' was not found.")
        }
        val byId = ref.optString("sale_id").takeIf { it.isNotBlank() }?.let { value ->
            db.queryOne("StoreTransaction", Where.eq("id" to (value.toLongOrNull() ?: error("Invalid sale ID")), "type" to "SALE")) ?: error("Original sale was not found.")
        }
        if (byReceipt != null && byId != null) require(byReceipt.long("id") == byId.long("id")) { "Receipt and sale ID refer to different sales." }
        val sale = byReceipt ?: byId ?: error("An exact original receipt or sale ID is required.")
        if (ref.has("customer")) {
            val c = take(resolver.resolveCustomer(CustomerRef(name = ref.getString("customer"))))
            require(sale.longOrNull("customerId") == c.long("id")) { "This receipt belongs to a different customer or an anonymous buyer." }
        }; return sale
    }

    private data class ReturnPart(val item: Row, val quantity: Double, var amount: Double, val disposition: String)

    private fun returnSale(a: JSONObject): Effect {
        val original = originalSale(a.getJSONObject("original_sale")); val id = original.long("id")
        require(!db.exists("ExperimentalSaleVoid", Where.eq("originalSaleId" to id))) { "This sale has already been voided." }
        val previous = db.rawQueryOne("SELECT COALESCE(SUM(t.totalAmount),0) AS amount,COALESCE(SUM(r.cashAmount+r.creditAmount),0) AS paid,COALESCE(SUM(r.debtReduction),0) AS debt FROM ExperimentalReturn r JOIN StoreTransaction t ON t.id=r.returnTransactionId WHERE r.originalSaleId=?", listOf(id))!!
        val remaining = (original.double("totalAmount") - previous.double("amount")).round2()
        require(remaining > 0) { "This sale has already been fully refunded." }
        val scope = a.getJSONObject("scope"); val kind = scope.getString("kind")
        val lines = db.query("TransactionItem", Where.eq("transactionId" to id), orderBy = "id")
        val parts = ArrayList<ReturnPart>()
        val ratio = original.double("totalAmount") / (original.double("totalAmount") + original.double("discount"))
        fun remainingQuantity(line: Row): Double = line.double("quantity") - (db.rawQueryOne("SELECT COALESCE(SUM(quantity),0) AS q FROM ExperimentalReturnLine WHERE originalItemId=?", listOf(line.long("id")))!!.double("q"))
        if (kind == "full") {
            for (line in lines) {
                val q = remainingQuantity(line)
                if (q > 0.000001) parts += ReturnPart(line, q, q * line.double("unitPrice") * ratio, scope.getString("inventory_disposition"))
            }
            require(parts.isNotEmpty()) { "No goods remain eligible for return; use a money-only adjustment if appropriate." }
            val sum = parts.sumOf { it.amount }; var allocated = 0.0
            for ((i, part) in parts.withIndex()) {
                part.amount = if (i == parts.lastIndex) (remaining - allocated).round2() else (remaining * part.amount / sum).round2()
                allocated += part.amount
            }
        } else if (kind == "lines") {
            val selected = scope.getJSONArray("items"); val seen = HashSet<Long>()
            for (i in 0 until selected.length()) {
                val x = selected.getJSONObject(i); val p = product(x.getString("product"))
                val matches = lines.filter { it.long("productId") == p.long("id") && (!x.has("original_line_id") || it.long("id").toString() == x.getString("original_line_id")) }
                require(matches.size == 1) { "Identify the exact original line for ${p.string("name")}; repeated product lines are ambiguous." }
                val line = matches.single(); require(seen.add(line.long("id"))) { "The same return line was requested twice." }
                val q = converted(x.getDouble("quantity"), x.getString("unit"), p.string("unit"))
                require(q <= remainingQuantity(line) + 0.000001) { "Return exceeds the remaining original quantity of ${p.string("name")}." }
                parts += ReturnPart(line, q, (q * line.double("unitPrice") * ratio).round2(), x.getString("inventory_disposition"))
            }
        }
        val amount = if (kind == "amount") scope.getDouble("amount") else parts.sumOf { it.amount }.round2()
        require(amount > 0 && amount <= remaining + 0.001) { "Refund exceeds the remaining refundable amount (${money(remaining)})." }
        val settlement = a.getJSONObject("settlement"); val paidRemaining = (original.double("amountPaid") - previous.double("paid")).round2().coerceAtLeast(0.0)
        val debtRemaining = (original.double("totalAmount") - original.double("amountPaid") - previous.double("debt")).round2().coerceAtLeast(0.0)
        var cash = 0.0; var debt = 0.0; var credit = 0.0
        when (settlement.getString("method")) {
            "cash" -> cash = amount
            "reduce_debt" -> debt = amount
            "customer_credit" -> credit = amount
            "original_method" -> {
                require(!(paidRemaining > 0 && debtRemaining > 0)) { "Original payment was mixed. Specify the cash and debt refund allocation." }
                if (debtRemaining > 0) debt = amount else cash = amount
            }
            "mixed" -> {
                cash = settlement.getDouble("cash_amount"); debt = settlement.getDouble("debt_reduction"); credit = settlement.getDouble("credit_amount")
                require(listOf(cash,debt,credit).count { it > 0 } >= 2) { "Mixed refund needs at least two positive settlement components." }
            }
        }
        require(sameMoney(cash + debt + credit, amount)) { "Refund settlement does not equal its total." }
        require(cash + credit <= paidRemaining + 0.001 && debt <= debtRemaining + 0.001) { "Cash/customer-credit refund exceeds paid value, or debt reduction exceeds outstanding debt." }
        val customerId = original.longOrNull("customerId")
        require(customerId != null || sameMoney(debt + credit, 0.0)) { "An anonymous sale cannot create a customer credit/debt adjustment." }
        val returnId = db.insert("StoreTransaction", mapOf("type" to "RETURN", "customerId" to customerId, "discount" to 0.0, "totalAmount" to amount, "amountPaid" to cash, "source" to "AI_TEXT", "notes" to "Return against ${original.stringOrNull("receiptNo") ?: id}; settlement ${settlement.getString("method")}"))
        db.updateById("StoreTransaction", returnId, mapOf("receiptNo" to "RET-$returnId"))
        val journal = db.insert("ExperimentalReturn", mapOf("originalSaleId" to id, "returnTransactionId" to returnId, "cashAmount" to cash, "debtReduction" to debt, "creditAmount" to credit, "scope" to kind))
        for (part in parts) {
            val returnedItemId = db.insert("TransactionItem", mapOf("transactionId" to returnId, "productId" to part.item.long("productId"), "quantity" to part.quantity, "unitPrice" to part.amount / part.quantity, "unitCost" to part.item.double("unitCost")))
            db.insert("ExperimentalReturnLine", mapOf("returnId" to journal, "originalItemId" to part.item.long("id"), "returnItemId" to returnedItemId, "quantity" to part.quantity, "amount" to part.amount, "disposition" to part.disposition))
            if (part.disposition != "saleable") db.insert("InventoryMovement", mapOf("productId" to part.item.long("productId"), "movementType" to if (part.disposition == "write_off") "WASTAGE" else "ADJUSTMENT", "quantity" to -part.quantity, "referenceTransactionId" to returnId, "note" to "Returned goods ${part.disposition}; not available for sale"))
        }
        if (debt + credit > 0) db.insert("LedgerEntry", mapOf("customerId" to customerId, "entryType" to "ADJUSTMENT", "amount" to -(debt + credit), "transactionId" to returnId, "note" to "Return: debt reduction ${money(debt)}, customer credit ${money(credit)}", "source" to "AI_TEXT"))
        return Effect(listOf("RET-$returnId against ${original.stringOrNull("receiptNo") ?: id}: total ${money(amount)}, cash ${money(cash)}, debt reduction ${money(debt)}, customer credit ${money(credit)}; " + if (kind == "amount") "no goods movement." else parts.joinToString { "${quantity(it.quantity)} returned, ${it.disposition}" }))
    }

    private fun voidSale(ref: JSONObject): Effect {
        val original = originalSale(ref); val id = original.long("id")
        require(!db.exists("ExperimentalReturn", Where.eq("originalSaleId" to id))) { "This sale already has returns. Return its remaining items instead of voiding it." }
        val amount = original.double("totalAmount"); val paid = original.double("amountPaid")
        val settlement = if (paid > 0 && paid < amount) JSONObject().put("method", "mixed").put("cash_amount", paid).put("debt_reduction", (amount - paid).round2()).put("credit_amount", 0)
            else JSONObject().put("method", if (paid > 0) "cash" else "reduce_debt")
        val result = returnSale(JSONObject().put("original_sale", ref).put("scope", JSONObject().put("kind", "full").put("inventory_disposition", "saleable")).put("settlement", settlement))
        val journal = db.queryOne("ExperimentalReturn", Where.eq("originalSaleId" to id), orderBy = "id DESC")!!
        db.insert("ExperimentalSaleVoid", mapOf("originalSaleId" to id, "returnId" to journal.long("id")))
        return Effect(listOf("Void original sale ${original.stringOrNull("receiptNo") ?: id}.") + result.lines)
    }

    private fun reversePayment(ref: JSONObject): Effect {
        val rawId = if (ref.has("payment_id")) ref.getString("payment_id") else ref.getString("receipt").removePrefix("P-").removePrefix("P")
        val id = rawId.toLongOrNull() ?: error("Use the exact payment ID or P-<id> receipt.")
        val entry = db.queryOne("LedgerEntry", Where.eq("id" to id, "entryType" to "PAYMENT")) ?: error("Payment receipt was not found.")
        require(!db.exists("ExperimentalPaymentReversal", Where.eq("paymentEntryId" to id))) { "Payment was already reversed." }
        if (ref.has("customer")) require(take(resolver.resolveCustomer(CustomerRef(name = ref.getString("customer")))).long("id") == entry.long("customerId")) { "Payment belongs to another customer." }
        val allocations = db.query("LedgerPaymentAllocation", Where.eq("paymentEntryId" to id))
        for (a in allocations) require(!db.exists("ExperimentalReturn", Where.eq("originalSaleId" to a.long("transactionId")))) { "This payment funds a returned sale; reconcile its refund before reversing it." }
        val correction = db.insert("LedgerEntry", mapOf("customerId" to entry.long("customerId"), "entryType" to "ADJUSTMENT", "amount" to -entry.double("amount"), "note" to "Reversal of payment P-$id", "source" to "AI_TEXT"))
        for (a in allocations) {
            val sale = db.getById("StoreTransaction", a.long("transactionId"))!!
            db.updateById("StoreTransaction", sale.long("id"), mapOf("amountPaid" to (sale.double("amountPaid") - a.double("amount")).round2()))
        }
        db.insert("ExperimentalPaymentReversal", mapOf("paymentEntryId" to id, "correctionEntryId" to correction))
        return Effect(listOf("Reverse payment P-$id for ${money(-entry.double("amount"))}; restore the corresponding customer debt. No inventory changes."))
    }

    private fun undoLast(): Effect {
        val undo = lastUndo ?: error("No eligible recent change in this session.")
        require(undoFingerprint == fingerprint()) { "Shop records changed after that action; the undo target is no longer eligible." }
        return when (undo.kind) {
            "sale" -> voidSale(JSONObject().put("sale_id", undo.id.toString()))
            "payment" -> reversePayment(JSONObject().put("payment_id", undo.id.toString()))
            "prices" -> { take(repo.products.updateProduct(undo.id, undo.values)); Effect(listOf("Restore the previous product prices.")) }
            "stock" -> { db.insert("InventoryMovement", mapOf("productId" to undo.id, "movementType" to "ADJUSTMENT", "quantity" to -undo.quantity, "note" to "Undo last assistant stock increase")); Effect(listOf("Reverse the last stock increase of ${quantity(undo.quantity)}.")) }
            "product" -> {
                require(!db.exists("TransactionItem", Where.eq("productId" to undo.id)))
                if (undo.quantity > 0) db.insert("InventoryMovement", mapOf("productId" to undo.id, "movementType" to "ADJUSTMENT", "quantity" to -undo.quantity, "note" to "Undo new product opening stock"))
                take(repo.products.setProductActive(undo.id, false)); Effect(listOf("Deactivate the last created product and reverse its opening stock."))
            }
            else -> error("This change is not eligible for automatic undo.")
        }
    }

    private fun product(name: String) = take(resolver.resolveProduct(ProductRef(name = name)))
    private fun converted(q: Double, from: String, to: String, discrete: Boolean = true): Double {
        val result = UnitConverter.convert(q, from, to) ?: error("Unit '$from' cannot be converted to '$to'.")
        require(result > 0 && result.isFinite())
        if (discrete) {
            val unit = UnitConverter.canonical(to); val pieces = if (unit == "dozen") result * 12 else result
            if (unit !in setOf("kg", "g", "pao", "litre", "ml")) require(abs(pieces - Math.rint(pieces)) < 0.000001) { "This product needs a whole number of saleable pieces." }
        }; return result
    }
    private fun fingerprint(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (table in listOf("Product", "ProductAlias", "Customer", "CustomerAlias", "StoreTransaction", "TransactionItem", "InventoryMovement", "LedgerEntry", "LedgerPaymentAllocation", "ExperimentalReturn", "ExperimentalReturnLine", "ExperimentalPaymentReversal", "ExperimentalSaleVoid")) {
            digest.update(table.toByteArray()); db.query(table).forEach { digest.update(JSONObject(it).toString().toByteArray(Charsets.UTF_8)) }
        }
        db.rawQuery("SELECT name,seq FROM sqlite_sequence WHERE name<>'AiCommandLog' ORDER BY name")
            .forEach { digest.update(JSONObject(it).toString().toByteArray(Charsets.UTF_8)) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    private fun <T> take(result: RepoResult<T>): T = when (result) { is RepoResult.Success -> result.data; is RepoResult.Failure -> error(result.message) }
    private fun strings(a: JSONArray) = (0 until a.length()).map { a.getString(it) }
    private fun money(v: Double) = "Rs " + BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).toPlainString()
    private fun quantity(v: Double) = BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()
    private fun sameMoney(a: Double, b: Double) = abs(a.round2() - b.round2()) < 0.001
    companion object { val READ_ONLY = setOf("check_stock", "check_balance", "sales_report", "quote_sale") }
}

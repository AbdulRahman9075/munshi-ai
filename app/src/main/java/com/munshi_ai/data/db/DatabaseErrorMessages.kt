package com.munshi_ai.data.db

import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteConstraintException

/** Converts database constraint failures into explanations suitable for shop users. */
fun userFacingError(error: Throwable, fallback: String = "The action could not be completed."): String {
    val chain = generateSequence(error) { it.cause }.toList()
    val sqlite = chain.firstOrNull { it is SQLiteException } ?: return error.message ?: fallback
    val message = sqlite.message.orEmpty().lowercase()

    return when {
        "insufficient stock" in message -> "This sale would reduce stock below zero. Add or adjust stock first."
        "inventorymovement is append-only" in message -> "Stock history cannot be edited or deleted. Add a correction movement instead."
        "allocation must match a customer payment and sale" in message -> "A payment allocation must link a payment and a sale belonging to the same customer."
        "allocation exceeds the payment amount" in message -> "The allocated amount cannot be greater than the payment amount."
        "allocation exceeds the sale outstanding amount" in message -> "The allocated amount cannot be greater than the sale's remaining balance."
        "payment allocations are immutable" in message -> "A saved payment allocation cannot be changed or deleted."
        "ledgerentry is immutable" in message -> "A saved khata entry cannot be changed or deleted. Add a correcting entry instead."
        "credit must reference a sale for the same customer" in message -> "A khata credit must be linked to a sale for that same customer."
        "unique constraint failed" in message -> duplicateMessage(message)
        "foreign key constraint failed" in message -> "This record is still being used by another record and cannot be removed or changed."
        "not null constraint failed" in message -> missingFieldMessage(message)
        "check constraint failed" in message -> checkConstraintMessage(message)
        sqlite is SQLiteConstraintException || "constraint" in message ->
            "The entered values do not meet a data rule. Review the limits and allowed options, then try again."
        else -> sqlite.message ?: fallback
    }
}

private fun duplicateMessage(message: String): String = when {
    "category.name" in message -> "A category with this name already exists. Choose a different name."
    "product.name" in message && "product.unit" in message -> "An active product with this name and unit already exists. Choose another name or unit."
    "productalias.alias" in message -> "This product alias is already in use. Choose a different alias."
    "customeralias.customerid" in message -> "This alias is already assigned to this customer. Choose a different alias."
    "storetransaction.receiptno" in message -> "This receipt number is already in use. Enter a different receipt number."
    "ledgerentry.idempotencykey" in message -> "This payment or khata entry has already been recorded."
    "ledgerentry.transactionid" in message -> "A khata credit has already been recorded for this sale."
    "ledgerpaymentallocation.paymententryid" in message -> "This payment is already allocated to that sale."
    else -> "This value is already in use and must be unique. Enter a different value."
}

private fun missingFieldMessage(message: String): String {
    val column = message.substringAfter("not null constraint failed:", "").trim()
    val label = column.substringAfterLast('.').replace(Regex("([a-z])([A-Z])"), "\$1 \$2")
    return if (label.isBlank()) "A required value is missing. Fill in all required fields."
    else "$label is required. Enter a value and try again."
}

private fun checkConstraintMessage(message: String): String = when {
    "sellingprice" in message -> "Selling price cannot be negative."
    "costprice" in message -> "Cost price cannot be negative."
    "cost > 0" in message -> "Asset cost must be greater than zero."
    "stockquantity" in message -> "Stock quantity cannot be negative. Use a stock adjustment to correct it."
    "lowstockthreshold" in message -> "Low-stock threshold cannot be negative."
    "isactive" in message -> "Status must be active or inactive."
    "creditlimit" in message -> "Credit limit cannot be negative. Leave it blank for no limit."
    "type in ('sale','purchase','return')" in message -> "Transaction type must be sale, purchase, or return."
    "discount" in message -> "Discount cannot be negative."
    "totalamount" in message -> "Transaction total cannot be negative."
    "round(amountpaid" in message || "customerid is not null" in message -> "A walk-in sale must be paid in full. Add a customer to record a credit sale."
    "amountpaid" in message -> "Amount paid cannot be negative."
    "source in" in message -> "Record source is not an allowed option."
    "quantity > 0" in message -> "Product quantity must be greater than zero."
    "unitprice" in message -> "Unit selling price cannot be negative."
    "unitcost" in message -> "Unit cost cannot be negative."
    "movementtype in" in message -> "This is not an allowed stock movement type."
    "quantity <> 0" in message -> "Stock movement quantity cannot be zero."
    "entrytype in ('credit','payment','adjustment')" in message -> "Entry type must be credit, payment, or adjustment."
    "amount <> 0" in message -> "Khata entry amount cannot be zero."
    "paymentmethod is null" in message || "paymentmethod in" in message -> "Choose an allowed payment method: cash, Easypaisa, JazzCash, bank, or other."
    "entrytype = 'credit'" in message || "entrytype = 'payment'" in message -> "Khata credits must be positive and payments must be entered as positive amounts."
    "amount > 0" in message -> "The amount must be greater than zero."
    "residualvalue" in message -> "Residual value must be zero or more and cannot exceed the asset cost."
    "usefullifemonths" in message -> "Asset useful life must be more than zero months."
    else -> "One or more values are outside the allowed limits or options for this record. Review the fields and try again."
}

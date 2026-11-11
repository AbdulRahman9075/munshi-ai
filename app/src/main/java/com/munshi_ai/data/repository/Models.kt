package com.munshi_ai.data.repository

// =====================================================================
// Shared
// =====================================================================

/** Where a command came from. Stored on transactions and ledger entries. */
enum class InputSource { MANUAL, AI_TEXT, AI_VOICE }

enum class PaymentMethod { CASH, EASYPAISA, JAZZCASH, BANK, OTHER }

/** Identify a product by database id (manual UI) or by typed/spoken name (AI). Give one of the two. */
data class ProductRef(val id: Long? = null, val name: String? = null)

/** Identify a customer by database id (manual UI) or by typed/spoken name (AI). Give one of the two. */
data class CustomerRef(val id: Long? = null, val name: String? = null)

// =====================================================================
// Sales (SALE, CREDIT_SALE) and transaction history
// =====================================================================

/** One line of a sale. [unitPrice] null = use the product's current selling price. */
data class SaleItemInput(
    val product: ProductRef,
    val quantity: Double,
    val unitPrice: Double? = null,
    val unitCost: Double? = null,
    val lineTotal: Double? = null,
) {
    constructor(productName: String, quantity: Double, unitPrice: Double? = null) :
        this(ProductRef(name = productName), quantity, unitPrice)
}

/**
 * Input for recordSale / recordCreditSale.
 *  - recordSale: paid in full ([amountPaid] is ignored); [customer] optional.
 *  - recordCreditSale: [customer] required; [amountPaid] = part paid now (default 0, must be < total).
 * [discount] is a money amount taken off the sale total (also use it for "round off").
 */
data class SaleRequest(
    val items: List<SaleItemInput>,
    val customer: CustomerRef? = null,
    val discount: Double = 0.0,
    val amountPaid: Double? = null,
    val createCustomerIfMissing: Boolean = false,
    val overrideCreditLimit: Boolean = false,
    val notes: String? = null,
    val source: InputSource = InputSource.MANUAL,
)

data class TransactionHeader(
    val id: Long,
    val receiptNo: String?,
    val type: String,               // SALE | PURCHASE | RETURN
    val customerId: Long?,
    val customerName: String?,
    val subtotal: Double,
    val discount: Double,
    val totalAmount: Double,
    val amountPaid: Double,
    val balanceDue: Double,         // totalAmount - amountPaid (what went on khata)
    val paymentStatus: String,      // PAID | PARTIAL | UNPAID
    val source: String,
    val notes: String?,
    val timestamp: String,          // UTC 'yyyy-MM-dd HH:mm:ss'
)

data class TransactionLine(
    val productId: Long,
    val productName: String,
    val unit: String,
    val quantity: Double,
    val unitPrice: Double,
    val unitCost: Double,
    val lineTotal: Double,
)

data class TransactionDetail(val header: TransactionHeader, val lines: List<TransactionLine>)

data class StockWarning(
    val productId: Long,
    val productName: String,
    val unit: String,
    val stockQuantity: Double,
    val lowStockThreshold: Double,
    val isNegative: Boolean,        // sold more than recorded stock
)

/** Result of a sale: the saved transaction, the customer's new khata balance (if any), and stock warnings. */
data class SaleOutcome(
    val transaction: TransactionDetail,
    val customerBalance: Double?,
    val warnings: List<StockWarning>,
)

data class Receipt(val shopName: String, val currencySymbol: String, val detail: TransactionDetail)

/** Dates are local 'yyyy-MM-dd'. */
data class TransactionFilter(
    val fromDate: String? = null,
    val toDate: String? = null,
    val customerId: Long? = null,
    val type: String? = null,           // SALE | PURCHASE | RETURN
    val onlyUnpaid: Boolean = false,    // sales that left a balance on khata
    val limit: Int = 50,
    val offset: Int = 0,
)

// =====================================================================
// Inventory (STOCK_ADD, STOCK_CHECK)
// =====================================================================

data class StockInfo(
    val productId: Long,
    val name: String,
    val unit: String,
    val stockQuantity: Double,
    val lowStockThreshold: Double,
    val sellingPrice: Double,
    val isLow: Boolean,
)

/**
 * Input for addStock. If the product is not found and [createIfMissing] is true,
 * a new product is created ([sellingPrice] is then required; [unit] defaults to 'pcs').
 * [costPrice] / [sellingPrice], when given, update the product's current prices.
 */
data class StockAddRequest(
    val product: ProductRef,
    val quantity: Double,
    val costPrice: Double? = null,
    val sellingPrice: Double? = null,
    val createIfMissing: Boolean = false,
    val unit: String? = null,
    val notes: String? = null,
)

data class StockAddResult(
    val productId: Long,
    val productName: String,
    val unit: String,
    val quantityAdded: Double,
    val previousStock: Double,
    val newStock: Double,
    val productCreated: Boolean,
)

data class StockAdjustResult(
    val productId: Long,
    val productName: String,
    val unit: String,
    val previousStock: Double,
    val newStock: Double,
    val change: Double,
)

data class MovementInfo(
    val id: Long,
    val productId: Long,
    val productName: String,
    val unit: String,
    val movementType: String,
    val quantity: Double,           // signed
    val referenceTransactionId: Long?,
    val note: String?,
    val timestamp: String,
)

// =====================================================================
// Khata (PAYMENT, BALANCE_CHECK)
// =====================================================================

data class PaymentRequest(
    val customer: CustomerRef,
    val amount: Double,
    val method: PaymentMethod = PaymentMethod.CASH,
    val notes: String? = null,
    val source: InputSource = InputSource.MANUAL,
)

data class PaymentResult(
    val entryId: Long,
    val customerId: Long,
    val customerName: String,
    val amountPaid: Double,
    val previousBalance: Double,
    val newBalance: Double,         // negative = customer has paid in advance
)

data class LedgerEntryInfo(
    val id: Long,
    val entryType: String,          // CREDIT | PAYMENT | ADJUSTMENT
    val amount: Double,             // signed: +ve customer owes more, -ve customer paid
    val transactionId: Long?,
    val paymentMethod: String?,
    val note: String?,
    val source: String,
    val timestamp: String,
)

data class BalanceInfo(
    val customerId: Long,
    val customerName: String,
    val phone: String?,
    val balance: Double,            // +ve = customer owes the shop
    val creditLimit: Double?,
    val recentEntries: List<LedgerEntryInfo>,
)

data class CustomerBalanceRow(
    val customerId: Long,
    val name: String,
    val phone: String?,
    val creditLimit: Double?,
    val balance: Double,
)

// =====================================================================
// Products and categories (manual operations / UI)
// =====================================================================

data class NewProduct(
    val name: String,
    val sellingPrice: Double,
    val nameUrdu: String? = null,
    val categoryId: Long? = null,
    /** Used when [categoryId] is null: an existing category with this name is reused, otherwise it is created. */
    val categoryName: String? = null,
    val unit: String = "pcs",
    val costPrice: Double = 0.0,
    val lowStockThreshold: Double = 0.0,
    val openingStock: Double = 0.0,
    val aliases: List<String> = emptyList(),
)

data class ProductInfo(
    val id: Long,
    val name: String,
    val nameUrdu: String?,
    val categoryId: Long?,
    val categoryName: String?,
    val unit: String,
    val sellingPrice: Double,
    val costPrice: Double,
    val stockQuantity: Double,
    val lowStockThreshold: Double,
    val isActive: Boolean,
    val isLowStock: Boolean,
    val aliases: List<String>,      // filled by getProduct only
)

data class CategoryInfo(val id: Long, val name: String, val productCount: Long)

// =====================================================================
// Customers (manual operations / UI)
// =====================================================================

data class NewCustomer(
    val name: String,
    val nameUrdu: String? = null,
    val phone: String? = null,
    val address: String? = null,
    val creditLimit: Double? = null,
    val aliases: List<String> = emptyList(),
)

data class CustomerInfo(
    val id: Long,
    val name: String,
    val nameUrdu: String?,
    val phone: String?,
    val address: String?,
    val creditLimit: Double?,
    val isActive: Boolean,
    val balance: Double,            // +ve = customer owes the shop
    val aliases: List<String>,      // filled by getCustomer only
)

// =====================================================================
// Settings
// =====================================================================

data class CurrencyInfo(val code: String, val symbol: String)

package com.munshi_ai.assistant

import com.munshi_ai.data.repository.MunshiRepository

/** A product the assistant may be asked about, with the other names it is known by. */
data class ContextProduct(
    val id: Long,
    val name: String,
    val unit: String,
    val category: String?,
    val aliases: List<String>,
)

data class ContextCustomer(
    val id: Long,
    val name: String,
    val aliases: List<String>,
)

/** What the app knows about this shop, read from the database for one command. */
data class AssistantContext(
    val shopName: String,
    val currencyCode: String,
    val productCount: Long,
    val customerCount: Int,
    val categoryNames: List<String>,
    /** Only the products and customers whose names appear in the command (kept small on purpose). */
    val relevantProducts: List<ContextProduct>,
    val relevantCustomers: List<ContextCustomer>,
)

/**
 * [modelInput] is exactly what is handed to SlmEngine.generate().
 * [contextLines] describe the shop records that matched the command; they are always shown to the user,
 * but only included in [modelInput] when the user turns that option on ([contextSentToModel]).
 */
data class PreparedPrompt(
    val userText: String,
    val modelInput: String,
    val contextLines: List<String>,
    val contextSentToModel: Boolean,
    val context: AssistantContext,
)

/**
 * Builds the prompt for the on-device model from the shop's own database records. Nothing is hardcoded:
 * product names, other names (aliases), categories, customers, shop name and currency are all read from the repositories.
 *
 * The model was fine-tuned to read a bare command, so by default the command is sent exactly as typed and the
 * database context is only used for the preview and for matching names after the model answers.
 * Sending matching shop records along with the command is an optional experiment.
 */
object AssistantPromptBuilder {

    private const val MAX_PRODUCTS = 5
    private const val MAX_CUSTOMERS = 3
    private val WORD_SPLIT = Regex("[^\\p{L}\\p{N}]+")

    /** Blocking: run on Dispatchers.IO. */
    fun prepare(repo: MunshiRepository, command: String, includeContextInPrompt: Boolean): PreparedPrompt {
        val text = command.trim()
        val context = buildContext(repo, text)
        val lines = ArrayList<String>()
        context.relevantProducts.forEach { product ->
            val names = if (product.aliases.isEmpty()) "" else " | other names: " + product.aliases.joinToString(", ")
            val category = if (product.category == null) "" else " | category: ${product.category}"
            lines += "product: ${product.name} | unit: ${product.unit}$category$names"
        }
        context.relevantCustomers.forEach { customer ->
            val names = if (customer.aliases.isEmpty()) "" else " | other names: " + customer.aliases.joinToString(", ")
            lines += "customer: ${customer.name}$names"
        }
        val sendContext = includeContextInPrompt && lines.isNotEmpty()
        val modelInput = if (sendContext) {
            "Shop records:\n" + lines.joinToString("\n") + "\n\nCommand: " + text
        } else {
            text
        }
        return PreparedPrompt(text, modelInput, lines, sendContext, context)
    }

    /** Blocking: run on Dispatchers.IO. */
    fun buildContext(repo: MunshiRepository, command: String): AssistantContext {
        val words = command.lowercase()
            .split(WORD_SPLIT)
            .filter { it.length >= 3 }
            .distinct()
            .take(8)

        val products = LinkedHashMap<Long, ContextProduct>()
        val customers = LinkedHashMap<Long, ContextCustomer>()
        for (word in words) {
            if (products.size < MAX_PRODUCTS) {
                for (product in repo.products.listProducts(search = word, limit = 3)) {
                    if (products.size >= MAX_PRODUCTS) break
                    if (!products.containsKey(product.id)) {
                        products[product.id] = ContextProduct(
                            id = product.id,
                            name = product.name,
                            unit = product.unit,
                            category = product.categoryName,
                            aliases = repo.products.listAliases(product.id),
                        )
                    }
                }
            }
            if (customers.size < MAX_CUSTOMERS) {
                for (customer in repo.customers.listCustomers(search = word, limit = 2)) {
                    if (customers.size >= MAX_CUSTOMERS) break
                    if (!customers.containsKey(customer.id)) {
                        customers[customer.id] = ContextCustomer(
                            id = customer.id,
                            name = customer.name,
                            aliases = repo.customers.listAliases(customer.id),
                        )
                    }
                }
            }
        }
        val currency = repo.settings.getCurrency()
        return AssistantContext(
            shopName = repo.settings.getShopName(),
            currencyCode = currency.code,
            productCount = repo.reports.dashboard().activeProducts,
            customerCount = repo.ledger.listBalances(onlyOwing = false).size,
            categoryNames = repo.products.listCategories().map { it.name },
            relevantProducts = products.values.toList(),
            relevantCustomers = customers.values.toList(),
        )
    }

    /**
     * Example commands filled in with real product and customer names from the database.
     * Returns an empty list when the shop has no products and no customers yet.
     */
//    fun exampleCommands(repo: MunshiRepository): List<String> {
//        val examples = ArrayList<String>()
//        val product = repo.products.listProducts(limit = 1).firstOrNull()
//        val customer = repo.customers.listCustomers(limit = 1).firstOrNull()
//        if (product != null) {
//            val spoken = repo.products.listAliases(product.id).firstOrNull() ?: product.name
//            examples += "$spoken ka stock check karo"
//            if (customer != null) {
//                examples += "2 ${product.unit} $spoken ${customer.name} ko udhaar de do"
//            } else {
//                examples += "1 ${product.unit} $spoken becho"
//            }
//            examples += "5 ${product.unit} $spoken stock mein add karo"
//        }
//        if (customer != null) {
//            examples += "${customer.name} ka balance batao"
//            examples += "${customer.name} ne 500 rupay jama kiye"
//        }
//        if (examples.isNotEmpty()) examples += "aaj ki sales report dikhao"
//        return examples
//    }
}

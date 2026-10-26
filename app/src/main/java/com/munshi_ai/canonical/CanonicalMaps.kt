package com.munshi_ai.canonical

import com.munshi_ai.command.UnitConverter

/**
 * Single, authoritative home for every deterministic normalization / canonicalization map in MunshiAI.
 *
 * The on-device model is asked to COPY the user's word; these maps turn that word into the canonical token the
 * database and business logic expect. Keeping the maps in code (not in the prompt) keeps the prompt short and the
 * behaviour testable, and lets us grow coverage without retraining.
 */
object CanonicalMaps {

    // ---------------------------------------------------------------- units
    object Units {
        /** Canonical unit token -> every word/abbreviation/synonym/translation that should resolve to it. */
        val SYNONYMS: Map<String, List<String>> = mapOf(
            "kg" to listOf("kg", "kgs", "kilo", "kilos", "kilogram", "kilograms", "kilog", "kgs.", "کلو", "کلوگرام", "کلوگرامز"),
            "g" to listOf("g", "gm", "gms", "gram", "grams", "gramme", "grammes", "g.", "گرام", "گرامز"),
            "pao" to listOf("pao", "paav", "pav", "quarter", "پاؤ", "پاو"),
            "litre" to listOf("l", "lt", "ltr", "litre", "litres", "liter", "liters", "ltrs", "لیٹر", "لیٹرز"),
            "ml" to listOf("ml", "millilitre", "millilitres", "milliliter", "milliliters", "mils", "ملی لیٹر"),
            "dozen" to listOf("dozen", "dozens", "darjan", "درجن", "dz", "doz", "doz.", "درجن"),
            "pcs" to listOf("pcs", "pc", "piece", "pieces", "dana", "dane", "عدد", "nos", "no", "num", "number", "qty", "piece", "items"),
            "packet" to listOf("packet", "packets", "pkt", "pkts", "paket", "پیکٹ", "pack", "packs", "packt"),
            "bottle" to listOf("bottle", "bottles", "botal", "botl", "botls", "bot", "بوتل"),
            "carton" to listOf("carton", "cartons", "ctn", "ctns", "کارٹن", "کارٹنز"),
            "bori" to listOf("bori", "boris", "boriya", "بوری", "بوریاں"),
            "sachet" to listOf("sachet", "sachets", "sacht", "ساشے", "ساشیٹ"),
            "dabba" to listOf("dabba", "dabbay", "ڈبہ", "ڈبے", "ڈبہ جات"),
            "thaili" to listOf("thaili", "thailiya", "تھیلی", "تھیلیاں"),
            "jar" to listOf("jar", "jars", "جار", "جارز"),
            "gaz" to listOf("gaz", "guz", "گز", "گزز"),
            "peti" to listOf("peti", "petiya", "پیٹی", "پیٹیاں"),
            "tin" to listOf("tin", "tins", "ٹن", "ٹنز"),
            "tray" to listOf("tray", "trays", "ٹرے", "ٹریز"),
            "box" to listOf("box", "boxes", "bx", "ڈبہ", "ڈبے"),
            "bag" to listOf("bag", "bags", "bg", "تھیلا", "تھیلے"),
            "can" to listOf("can", "cans", "کین", "کینز"),
            "sack" to listOf("sack", "sacks", "ساک", "ساکس"),
            "roll" to listOf("roll", "rolls", "رول", "رولز"),
            "sheet" to listOf("sheet", "sheets", "شیٹ", "شیٹس"),
            "pair" to listOf("pair", "pairs", "جورہ", "جوڑے"),
            "set" to listOf("set", "sets", "سیٹ", "سیٹس"),
        )

        /** Reverse lookup: word -> canonical token. */
        val WORD_TO_CANONICAL: Map<String, String> =
            SYNONYMS.flatMap { (canonical, words) -> words.map { it.trim().lowercase() to canonical } }.toMap()

        fun canonical(unit: String): String {
            val key = unit.trim().lowercase()
            return UnitConverter.canonical(unit).let { if (it == key && WORD_TO_CANONICAL.containsKey(key)) WORD_TO_CANONICAL[key]!! else it }
        }

        fun areComparable(a: String, b: String): Boolean =
            UnitConverter.convert(1.0, a, b) != null || canonical(a) == canonical(b)
    }

    // ---------------------------------------------------------------- periods
    object Periods {
        val SYNONYMS: Map<String, String> = mapOf(
            "today" to "today", "aaj" to "today", "aaj ka" to "today", "aaj ka din" to "today",
            "yesterday" to "yesterday", "kal" to "yesterday", "guzishta kal" to "yesterday", "kal ka" to "yesterday",
            "this_week" to "this_week", "is hafte" to "this_week", "haftay" to "this_week", "is hafta" to "this_week", "hafta" to "this_week",
            "last_week" to "last_week", "pichle hafte" to "last_week", "pichla hafte" to "last_week", "pichla hafta" to "last_week",
            "this_month" to "this_month", "is mahine" to "this_month", "is mahina" to "this_month", "mahina" to "this_month",
        )

        fun canonical(period: String): String? = SYNONYMS[period.trim().lowercase()]

        val CANONICAL_TOKENS: Set<String> = setOf("today", "yesterday", "this_week", "last_week", "this_month")
    }

    // ---------------------------------------------------------------- numbers
    object Numbers {
        private val ONES: Map<String, Double> = mapOf(
            "zero" to 0.0, "nought" to 0.0, "null" to 0.0,
            "one" to 1.0, "ek" to 1.0, "single" to 1.0,
            "two" to 2.0, "do" to 2.0, "dono" to 2.0,
            "three" to 3.0, "teen" to 3.0, "tین" to 3.0,
            "four" to 4.0, "chaar" to 4.0, "char" to 4.0,
            "five" to 5.0, "paanch" to 5.0, "panch" to 5.0,
            "six" to 6.0, "chhe" to 6.0, "che" to 6.0, "chhah" to 6.0,
            "seven" to 7.0, "saat" to 7.0, "sat" to 7.0,
            "eight" to 8.0, "aath" to 8.0, "ath" to 8.0,
            "nine" to 9.0, "nau" to 9.0, "no" to 9.0,
            "ten" to 10.0, "das" to 10.0, "dus" to 10.0,
        )
        private val TEENS: Map<String, Double> = mapOf(
            "eleven" to 11.0, "gyarah" to 11.0,
            "twelve" to 12.0, "barah" to 12.0,
            "thirteen" to 13.0, "terah" to 13.0,
            "fourteen" to 14.0, "chaudah" to 14.0,
            "fifteen" to 15.0, "pandrah" to 15.0,
            "sixteen" to 16.0, "solah" to 16.0,
            "seventeen" to 17.0, "satrah" to 17.0,
            "eighteen" to 18.0, "atharah" to 18.0,
            "nineteen" to 19.0, "unnis" to 19.0,
        )
        private val TENS: Map<String, Double> = mapOf(
            "twenty" to 20.0, "bees" to 20.0, "bis" to 20.0,
            "thirty" to 30.0, "tees" to 30.0, "tis" to 30.0,
            "forty" to 40.0, "chaalis" to 40.0, "chalis" to 40.0,
            "fifty" to 50.0, "pachas" to 50.0, "pachaas" to 50.0,
            "sixty" to 60.0, "saath" to 60.0, "sath" to 60.0,
            "seventy" to 70.0, "sattar" to 70.0,
            "eighty" to 80.0, "assi" to 80.0, "asi" to 80.0,
            "ninety" to 90.0, "nabbe" to 90.0, "nabbay" to 90.0,
        )
        private val SCALES: Map<String, Double> = mapOf(
            "hundred" to 100.0, "sau" to 100.0, "ek sau" to 100.0,
            "thousand" to 1000.0, "hazaar" to 1000.0, "hazar" to 1000.0,
            "lakh" to 100000.0, "lac" to 100000.0, "lak" to 100000.0,
            "crore" to 10000000.0, "karor" to 10000000.0, "kror" to 10000000.0,
        )
        private val FRACTIONS: Map<String, Double> = mapOf(
            "half" to 0.5, "adha" to 0.5, "aadha" to 0.5, "halfa" to 0.5,
            "quarter" to 0.25, "paav" to 0.25, "pav" to 0.25,
            "three quarter" to 0.75, "sava" to 1.25, "dhai" to 2.5, "saade" to 0.5,
        )
        private val MODIFIERS: Map<String, Double> = mapOf(
            "k" to 1000.0, "K" to 1000.0, "thousand" to 1000.0,
        )

        val WORD_TO_VALUE: Map<String, Double> = ONES + TEENS + TENS + SCALES + FRACTIONS

        fun parse(text: String): Double? {
            val t = text.trim().lowercase()
            if (t.isEmpty()) return null
            WORD_TO_VALUE[t]?.let { return it }
            t.toDoubleOrNull()?.let { return it }
            // "2 k" / "2k"
            val parts = t.split(Regex("\\s+"))
            if (parts.size == 2) {
                val n = parts[0].toDoubleOrNull() ?: WORD_TO_VALUE[parts[0]]
                val m = MODIFIERS[parts[1]]
                if (n != null && m != null) return n * m
            }
            if (t.endsWith("k")) {
                val n = t.dropLast(1).toDoubleOrNull() ?: WORD_TO_VALUE[t.dropLast(1)]
                if (n != null) return n * 1000.0
            }
            return null
        }
    }

    // ---------------------------------------------------------------- payment methods
    object PaymentMethods {
        val SYNONYMS: Map<String, String> = mapOf(
            "cash" to "CASH", "cash payment" to "CASH", "naqd" to "CASH", "nakad" to "CASH", "khula" to "CASH",
            "easypaisa" to "EASYPAISA", "easy paisa" to "EASYPAISA", "ep" to "EASYPAISA", "easy" to "EASYPAISA",
            "jazzcash" to "JAZZCASH", "jazz cash" to "JAZZCASH", "jc" to "JAZZCASH", "jazz" to "JAZZCASH",
            "bank" to "BANK", "bank transfer" to "BANK", "transfer" to "BANK", "online" to "BANK", "ibft" to "BANK",
            "other" to "OTHER", "others" to "OTHER",
        )

        fun canonical(method: String): String? = SYNONYMS[method.trim().lowercase()]
    }

    // ---------------------------------------------------------------- transaction types
    object TransactionTypes {
        val SYNONYMS: Map<String, String> = mapOf(
            "sale" to "SALE", "sales" to "SALE", "bechna" to "SALE", "becha" to "SALE", "sold" to "SALE",
            "purchase" to "PURCHASE", "buy" to "PURCHASE", "bought" to "PURCHASE", "khareed" to "PURCHASE", "khareeda" to "PURCHASE",
            "return" to "RETURN", "returned" to "RETURN", "wapsi" to "RETURN", "wapas" to "RETURN",
        )

        fun canonical(type: String): String? = SYNONYMS[type.trim().lowercase()]
    }

    // ---------------------------------------------------------------- movement types
    object MovementTypes {
        val SYNONYMS: Map<String, String> = mapOf(
            "opening" to "OPENING", "open" to "OPENING", "opening stock" to "OPENING",
            "purchase" to "PURCHASE", "buy" to "PURCHASE",
            "sale" to "SALE", "sold" to "SALE",
            "return_in" to "RETURN_IN", "return in" to "RETURN_IN", "wapsi in" to "RETURN_IN",
            "return_out" to "RETURN_OUT", "return out" to "RETURN_OUT",
            "adjustment" to "ADJUSTMENT", "adjust" to "ADJUSTMENT", "correction" to "ADJUSTMENT",
            "wastage" to "WASTAGE", "waste" to "WASTAGE", "kharab" to "WASTAGE",
        )

        fun canonical(type: String): String? = SYNONYMS[type.trim().lowercase()]
    }

    // ---------------------------------------------------------------- input sources
    object InputSources {
        val SYNONYMS: Map<String, String> = mapOf(
            "manual" to "MANUAL", "hand" to "MANUAL",
            "ai_text" to "AI_TEXT", "ai text" to "AI_TEXT", "text" to "AI_TEXT",
            "ai_voice" to "AI_VOICE", "ai voice" to "AI_VOICE", "voice" to "AI_VOICE",
        )

        fun canonical(source: String): String? = SYNONYMS[source.trim().lowercase()]
    }

    // ---------------------------------------------------------------- ai log status
    object AiLogStatuses {
        val SYNONYMS: Map<String, String> = mapOf(
            "success" to "SUCCESS",
            "parse_error" to "PARSE_ERROR", "parse error" to "PARSE_ERROR",
            "validation_failed" to "VALIDATION_FAILED", "validation failed" to "VALIDATION_FAILED",
            "cancelled_by_user" to "CANCELLED_BY_USER", "cancelled" to "CANCELLED_BY_USER",
        )

        fun canonical(status: String): String? = SYNONYMS[status.trim().lowercase()]
    }

    // ---------------------------------------------------------------- report types
    object ReportTypes {
        val SYNONYMS: Map<String, String> = mapOf(
            "daily_sales" to "DAILY_SALES", "daily" to "DAILY_SALES", "aaj ka report" to "DAILY_SALES",
            "weekly_sales" to "WEEKLY_SALES", "weekly" to "WEEKLY_SALES", "hafta" to "WEEKLY_SALES",
            "monthly_sales" to "MONTHLY_SALES", "monthly" to "MONTHLY_SALES", "mahina" to "MONTHLY_SALES",
            "top_products" to "TOP_PRODUCTS", "top sellers" to "TOP_PRODUCTS",
            "customer_balances" to "CUSTOMER_BALANCES", "balances" to "CUSTOMER_BALANCES",
            "low_stock" to "LOW_STOCK", "low stock" to "LOW_STOCK",
        )

        fun canonical(type: String): String? = SYNONYMS[type.trim().lowercase()]
    }

    // ---------------------------------------------------------------- booleans
    object Booleans {
        val TRUE_WORDS: Set<String> = setOf("true", "yes", "haan", "han", "ha", "1", "on", "enable", "enabled")
        val FALSE_WORDS: Set<String> = setOf("false", "no", "nahi", "na", "0", "off", "disable", "disabled")

        fun parse(text: String): Boolean? {
            val t = text.trim().lowercase()
            if (t in TRUE_WORDS) return true
            if (t in FALSE_WORDS) return false
            return null
        }
    }

    // ---------------------------------------------------------------- currencies
    object Currencies {
        val SYNONYMS: Map<String, String> = mapOf(
            "pkr" to "PKR", "rs" to "PKR", "rupees" to "PKR", "rupee" to "PKR", "rupay" to "PKR",
            "usd" to "USD", "dollar" to "USD", "dollars" to "USD",
            "eur" to "EUR", "euro" to "EUR", "euros" to "EUR",
            "gbp" to "GBP", "pound" to "GBP", "pounds" to "GBP",
            "aed" to "AED", "dirham" to "AED", "dirhams" to "AED",
            "sar" to "SAR", "riyal" to "SAR", "riyals" to "SAR",
        )

        fun canonical(code: String): String? = SYNONYMS[code.trim().lowercase()]
    }

    // ---------------------------------------------------------------- months
    object Months {
        val SYNONYMS: Map<String, Int> = mapOf(
            "january" to 1, "jan" to 1, "janurary" to 1,
            "february" to 2, "feb" to 2, "feburary" to 2,
            "march" to 3, "mar" to 3,
            "april" to 4, "apr" to 4,
            "may" to 5,
            "june" to 6, "jun" to 6,
            "july" to 7, "jul" to 7,
            "august" to 8, "aug" to 8,
            "september" to 9, "sep" to 9, "sept" to 9,
            "october" to 10, "oct" to 10,
            "november" to 11, "nov" to 11,
            "december" to 12, "dec" to 12,
        )

        fun parse(text: String): Int? = SYNONYMS[text.trim().lowercase()]
    }

    // ---------------------------------------------------------------- weekdays
    object Weekdays {
        val SYNONYMS: Map<String, Int> = mapOf(
            "monday" to 1, "mon" to 1,
            "tuesday" to 2, "tue" to 2, "tues" to 2,
            "wednesday" to 3, "wed" to 3,
            "thursday" to 4, "thu" to 4, "thur" to 4, "thurs" to 4,
            "friday" to 5, "fri" to 5,
            "saturday" to 6, "sat" to 6,
            "sunday" to 7, "sun" to 7,
        )

        fun parse(text: String): Int? = SYNONYMS[text.trim().lowercase()]
    }

    // ---------------------------------------------------------------- names
    object Names {
        private val FILLER: Set<String> = setOf(
            "ka", "ke", "ki", "ko", "kaa", "kay", "wala", "wali", "wale", "sahab", "sahib", "bhai", "behn",
            "the", "a", "an",
        )

        fun normalize(name: String): String =
            name.trim()
                .replace(Regex("\\s+"), " ")
                .split(" ")
                .filter { it.isNotBlank() && it.lowercase() !in FILLER }
                .joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

        fun key(name: String): String = normalize(name).lowercase()
    }

    // ---------------------------------------------------------------- money
    object Money {
        fun parse(text: String): Double? = Numbers.parse(text)

        fun format(amount: Double, symbol: String = "Rs"): String =
            "$symbol ${String.format(java.util.Locale.US, "%,.2f", amount)}"
    }

    // ---------------------------------------------------------------- addresses / cities
    object Cities {
        val SYNONYMS: Map<String, String> = mapOf(
            "lahore" to "Lahore", "lhr" to "Lahore",
            "karachi" to "Karachi", "khi" to "Karachi",
            "islamabad" to "Islamabad", "isb" to "Islamabad",
            "rawalpindi" to "Rawalpindi", "pindi" to "Rawalpindi",
            "faisalabad" to "Faisalabad", "fsd" to "Faisalabad",
            "multan" to "Multan",
            "peshawar" to "Peshawar", "pew" to "Peshawar",
            "quetta" to "Quetta",
            "sialkot" to "Sialkot",
            "gujranwala" to "Gujranwala",
            "hyderabad" to "Hyderabad",
            "bahawalpur" to "Bahawalpur",
            "sargodha" to "Sargodha",
            "sukkur" to "Sukkur",
            "larkana" to "Larkana",
            "abbottabad" to "Abbottabad",
            "mardan" to "Mardan",
            "kasur" to "Kasur",
            "okara" to "Okara",
            "sheikhupura" to "Sheikhupura",
        )

        fun canonical(city: String): String? = SYNONYMS[city.trim().lowercase()]
    }

    // ---------------------------------------------------------------- generic helpers
    fun canonicalize(text: String, map: Map<String, String>): String? = map[text.trim().lowercase()]

    fun canonicalizeFromSynonyms(text: String, map: Map<String, List<String>>): String? =
        map.entries.firstOrNull { (_, words) -> text.trim().lowercase() in words.map { it.lowercase() } }?.key
}
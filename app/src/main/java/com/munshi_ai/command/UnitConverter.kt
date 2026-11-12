package com.munshi_ai.command

import com.munshi_ai.command.UnitConverter.WORDS


/**
 * Understands the unit words the model writes ("kg", "gram", "liter", "piece", "dozen", "pao"...) and converts
 * between units that measure the same thing (kg/g/pao, litre/ml, dozen/pcs). Units the model preserves as they
 * are (carton, bori, sachet, dabba, thaili, jar, gaz, peti, tin, tray, bottle...) only match themselves.
 * Add more words to [WORDS] if your dataset needs them.
 */
internal object UnitConverter {

    private val WORDS: Map<String, List<String>> = mapOf(
        "kg" to listOf("kg", "kgs", "kilo", "kilos", "kilogram", "kilograms", "kilog", "کلو", "کلوگرام"),
        "g" to listOf("g", "gm", "gms", "gram", "grams", "gramme", "grammes", "گرام"),
        "pao" to listOf("pao", "paav", "pav", "پاؤ"),
        "litre" to listOf("l", "lt", "ltr", "litre", "litres", "liter", "liters", "لیٹر", "ltrs"),
        "ml" to listOf("ml", "millilitre", "millilitres", "milliliter", "milliliters", "mils"),
        "dozen" to listOf("dozen", "dozens", "darjan", "درجن", "dz", "doz"),
        "pcs" to listOf("pcs", "pc", "piece", "pieces", "dana", "dane", "عدد", "nos", "no", "num", "number", "anda", "ande", "anday", "andey", "انڈا", "انڈے"),
        "packet" to listOf("packet", "packets", "pkt", "pkts", "paket", "پیکٹ", "pack", "packs"),
        "bottle" to listOf("bottle", "bottles", "botal", "botl", "botls"),
        "carton" to listOf("carton", "cartons", "ctn", "کارٹن"),
        "bori" to listOf("bori", "boris", "boriya", "بوری"),
        "sachet" to listOf("sachet", "sachets", "sacht", "ساشے"),
        "dabba" to listOf("dabba", "dabbay", "ڈبہ"),
        "thaili" to listOf("thaili", "thailiya", "تھیلی"),
        "jar" to listOf("jar", "jars", "جار"),
        "gaz" to listOf("gaz", "guz", "گز"),
        "peti" to listOf("peti", "petiya", "پیٹی"),
        "tin" to listOf("tin", "tins", "ٹن"),
        "tray" to listOf("tray", "trays", "ٹرے"),
    )

    // how many base units (grams, millilitres, pieces) one of each unit is
    private val MASS = mapOf("kg" to 1000.0, "g" to 1.0, "pao" to 250.0)
    private val VOLUME = mapOf("litre" to 1000.0, "ml" to 1.0)
    private val COUNT = mapOf("dozen" to 12.0, "pcs" to 1.0)

    private val canonicalByWord: Map<String, String> =
        WORDS.flatMap { (canonical, words) -> words.map { it to canonical } }.toMap()

    /** The standard name for a unit word ("kilo" -> "kg"). Unknown words come back trimmed and lower case. */
    fun canonical(unit: String): String {
        val key = unit.trim().lowercase()
        return canonicalByWord[key] ?: key
    }

    /** [quantity] in [from] units, expressed in [to] units. Null if the two units are not comparable. */
    fun convert(quantity: Double, from: String, to: String): Double? {
        val a = canonical(from)
        val b = canonical(to)
        if (a == b) return quantity
        for (table in listOf(MASS, VOLUME, COUNT)) {
            val fromFactor = table[a]
            val toFactor = table[b]
            if (fromFactor != null && toFactor != null) {
                return Math.round(quantity * fromFactor / toFactor * 1000.0) / 1000.0
            }
        }
        return null
    }
}

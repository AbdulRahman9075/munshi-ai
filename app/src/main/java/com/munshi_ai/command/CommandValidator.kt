package com.munshi_ai.command

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

internal sealed class ValidationResult {
    data class Valid(val commands: List<Command>) : ValidationResult()
    data class Invalid(val reason: String) : ValidationResult()
}

private class FormatError(message: String) : Exception(message)

/**
 * Checks the model's output against the required format. Rules:
 *  - the output is ONE JSON array and nothing else (no prose, no Markdown), with 0 to 3 elements;
 *  - every element has exactly the keys "name" and "arguments";
 *  - "name" is one of the 7 intents;
 *  - "arguments" is an array of single-pair objects, [{"argument_name": value}, ...], holding only that intent's
 *    argument names (none twice) with all required ones present. A plain object {"argument_name": value, ...}
 *    is accepted too and checked the same way;
 *  - values have the right JSON type; no null, no empty strings.
 * Anything else is rejected and nothing is executed.
 */
internal object CommandValidator {

    const val MAX_COMMANDS = 3

    fun validate(modelOutput: String): ValidationResult =
        try {
            ValidationResult.Valid(parseCommands(modelOutput))
        } catch (e: FormatError) {
            ValidationResult.Invalid(e.message ?: "The model output is not in the required format.")
        }

    private fun parseCommands(raw: String): List<Command> {
        val text = raw.trim()
        if (text.isEmpty()) throw FormatError("The model output is empty.")
        if (!text.startsWith("[") || !text.endsWith("]")) {
            throw FormatError("The model output must be a JSON array and nothing else.")
        }
        val array = parseArray(text)
        if (array.length() > MAX_COMMANDS) {
            throw FormatError("The model returned ${array.length()} commands; at most $MAX_COMMANDS are allowed.")
        }
        return (0 until array.length()).map { parseCommand(array.opt(it), it + 1) }
    }

    private fun parseArray(text: String): JSONArray {
        try {
            val tokener = JSONTokener(text)
            val value = tokener.nextValue()
            if (value !is JSONArray) throw FormatError("The model output must be a JSON array.")
            if (tokener.nextClean() != '\u0000') throw FormatError("There is extra text after the JSON array.")
            return value
        } catch (e: JSONException) {
            throw FormatError("The model output is not valid JSON: ${e.message}")
        }
    }

    private fun parseCommand(item: Any?, position: Int): Command {
        if (item !is JSONObject) throw FormatError("Command $position must be a JSON object.")
        val keys = item.keys().asSequence().toSet()
        if (keys != setOf("name", "arguments")) {
            throw FormatError("Command $position must contain exactly \"name\" and \"arguments\".")
        }
        val name = item.opt("name")
        if (name !is String) throw FormatError("Command $position: \"name\" must be a string.")
        val rawArgs = item.opt("arguments")
        val args: JSONObject = when (rawArgs) {
            is JSONArray -> mergeArgumentArray(name, rawArgs)
            is JSONObject -> rawArgs
            else -> throw FormatError("$name: \"arguments\" must be an array of {\"argument_name\": value} elements.")
        }

        for (key in args.keys()) {
            val value = args.opt(key)
            if (value == null || value == JSONObject.NULL) throw FormatError("$name: argument '$key' is null.")
            if (value is String && value.isBlank()) throw FormatError("$name: argument '$key' is an empty string.")
        }

        return when (name) {
            INTENT_MAKE_SALE -> {
                checkKeys(args, name, required = setOf("product", "quantity", "unit"), optional = setOf("customer"))
                Command.MakeSale(
                    product = text(args, name, "product"),
                    quantity = positive(args, name, "quantity"),
                    unit = text(args, name, "unit"),
                    customer = if (args.has("customer")) text(args, name, "customer") else null,
                )
            }
            INTENT_ADD_PRODUCT -> {
                checkKeys(args, name, required = setOf("product", "unit", "sellPrice", "costPrice", "quantity"))
                Command.AddProduct(
                    product = text(args, name, "product"),
                    unit = text(args, name, "unit"),
                    sellPrice = positive(args, name, "sellPrice"),
                    costPrice = nonNegative(args, name, "costPrice"),
                    quantity = nonNegative(args, name, "quantity"),
                )
            }
            INTENT_CHECK_STOCK -> {
                checkKeys(args, name, required = setOf("product"))
                Command.CheckStock(text(args, name, "product"))
            }
            INTENT_CHECK_BALANCE -> {
                checkKeys(args, name, required = setOf("customer"))
                Command.CheckBalance(text(args, name, "customer"))
            }
            INTENT_RECORD_PAYMENT -> {
                checkKeys(args, name, required = setOf("customer", "amount"))
                Command.RecordPayment(text(args, name, "customer"), positive(args, name, "amount"))
            }
            INTENT_ADD_STOCK -> {
                checkKeys(args, name, required = setOf("product", "quantity", "unit"))
                Command.AddStock(
                    product = text(args, name, "product"),
                    quantity = positive(args, name, "quantity"),
                    unit = text(args, name, "unit"),
                )
            }
            INTENT_SALES_REPORT -> {
                checkKeys(args, name, required = setOf("period"))
                val period = text(args, name, "period")
                if (period !in REPORT_PERIODS) {
                    throw FormatError("$name: 'period' must be one of ${REPORT_PERIODS.joinToString()}.")
                }
                Command.SalesReport(period)
            }
            else -> throw FormatError("Unknown intent name '$name'.")
        }
    }

    /** [{"a": 1}, {"b": "x"}] -> {"a": 1, "b": "x"}. Each element must hold exactly one argument. */
    private fun mergeArgumentArray(intent: String, array: JSONArray): JSONObject {
        val merged = JSONObject()
        for (i in 0 until array.length()) {
            val element = array.opt(i)
            if (element !is JSONObject || element.length() != 1) {
                throw FormatError(
                    "$intent: argument ${i + 1} must be an object with exactly one argument, like {\"argument_name\": value}.",
                )
            }
            val key = element.keys().next()
            if (merged.has(key)) throw FormatError("$intent: argument '$key' appears more than once.")
            merged.put(key, element.opt(key))
        }
        return merged
    }

    private fun checkKeys(args: JSONObject, intent: String, required: Set<String>, optional: Set<String> = emptySet()) {
        val present = args.keys().asSequence().toSet()
        val missing = required - present
        if (missing.isNotEmpty()) {
            throw FormatError("$intent is missing required argument(s): ${missing.joinToString()}.")
        }
        val unsupported = present - required - optional
        if (unsupported.isNotEmpty()) {
            throw FormatError("$intent has unsupported argument(s): ${unsupported.joinToString()}.")
        }
    }

    private fun text(args: JSONObject, intent: String, key: String): String {
        val value = args.opt(key)
        if (value !is String) throw FormatError("$intent: '$key' must be a string.")
        return value.trim()
    }

    private fun number(args: JSONObject, intent: String, key: String): Double {
        val value = args.opt(key)
        if (value !is Number) throw FormatError("$intent: '$key' must be a number.")
        val d = value.toDouble()
        if (!d.isFinite()) throw FormatError("$intent: '$key' must be a finite number.")
        return d
    }

    private fun positive(args: JSONObject, intent: String, key: String): Double {
        val d = number(args, intent, key)
        if (d <= 0.0) throw FormatError("$intent: '$key' must be greater than zero.")
        return d
    }

    private fun nonNegative(args: JSONObject, intent: String, key: String): Double {
        val d = number(args, intent, key)
        if (d < 0.0) throw FormatError("$intent: '$key' cannot be negative.")
        return d
    }
}

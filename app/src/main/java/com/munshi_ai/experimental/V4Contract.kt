package com.munshi_ai.experimental

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

/** RFC-8259 reader: rejects duplicate keys, trailing data, malformed numbers and control characters. */
internal class StrictJson(private val text: String) {
    private var pos = 0
    private var depth = 0
    fun parse(): Any {
        val v = value(); space(); require(pos == text.length) { "Extra text after JSON" }; return v
    }
    private fun space() { while (pos < text.length && text[pos] in " \t\r\n") pos++ }
    private fun value(): Any {
        space(); require(pos < text.length) { "Incomplete JSON" }
        require(++depth <= 64) { "JSON is nested too deeply" }
        return when (text[pos]) {
            '{' -> {
                pos++; val result = JSONObject(); space()
                if (take('}')) result else {
                    while (true) {
                        space(); require(pos < text.length && text[pos] == '"') { "Object key must be a string" }
                        val key = string(); require(!result.has(key)) { "Duplicate JSON key '$key'" }
                        space(); require(take(':')) { "Missing ':'" }; result.put(key, value()); space()
                        if (take('}')) break
                        require(take(',')) { "Missing ','" }
                    }
                    result
                }
            }
            '[' -> {
                pos++; val result = JSONArray(); space()
                if (take(']')) result else {
                    while (true) {
                        result.put(value()); space(); if (take(']')) break
                        require(take(',')) { "Missing ','" }
                    }; result
                }
            }
            '"' -> string()
            't' -> literal("true", true)
            'f' -> literal("false", false)
            'n' -> literal("null", JSONObject.NULL)
            else -> {
                val match = NUMBER.find(text, pos)
                require(match != null && match.range.first == pos) { "Invalid JSON value" }
                pos += match.value.length
                val decimal = BigDecimal(match.value)
                require(decimal.toDouble().isFinite()) { "Non-finite number" }
                decimal
            }
        }.also { depth-- }
    }
    private fun take(c: Char): Boolean = (pos < text.length && text[pos] == c).also { if (it) pos++ }
    private fun literal(token: String, result: Any): Any {
        require(text.startsWith(token, pos)) { "Invalid JSON token" }; pos += token.length; return result
    }
    private fun string(): String {
        require(take('"')); val b = StringBuilder()
        while (pos < text.length) {
            val c = text[pos++]; if (c == '"') return b.toString()
            require(c >= ' ') { "Unescaped control character" }
            if (c != '\\') { b.append(c); continue }
            require(pos < text.length)
            when (val escaped = text[pos++]) {
                '"', '\\', '/' -> b.append(escaped)
                'b' -> b.append('\b'); 'f' -> b.append('\u000c'); 'n' -> b.append('\n'); 'r' -> b.append('\r'); 't' -> b.append('\t')
                'u' -> {
                    require(pos + 4 <= text.length)
                    val hex = text.substring(pos, pos + 4); require(hex.all { it in "0123456789abcdefABCDEF" })
                    b.append(hex.toInt(16).toChar()); pos += 4
                }
                else -> error("Invalid JSON escape")
            }
        }; error("Unterminated JSON string")
    }
    companion object { private val NUMBER = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?") }
}

/** Implements only the explicitly used keywords of the bundled, authoritative v4 schema. */
class V4Contract(private val schema: JSONObject) {
    fun parse(raw: String): JSONObject {
        require(!raw.contains('\n') && !raw.contains('\r')) { "Expected one JSON object on one line" }
        require(raw.length <= 131072) { "Model output is too large" }
        val parsed = StrictJson(raw).parse()
        require(parsed is JSONObject) { "Expected a v4 JSON object" }
        val value = parsed
        check(value, schema, "")
        val cs = value.getJSONArray(if (value.getString("status") == "clarify") "draft_calls" else "calls")
        var actions = 0; var items = 0
        fun count(v: Any?) {
            if (v is JSONObject) for (key in v.keys()) {
                val x = v.get(key); if (key == "items" && x is JSONArray) items += x.length(); count(x)
            } else if (v is JSONArray) for (i in 0 until v.length()) count(v.get(i))
        }
        for (i in 0 until cs.length()) actions += if (cs.getJSONObject(i).getString("name") == "exchange_sale") 2 else 1
        count(cs); require(actions <= 16 && items <= 64) { "Too many actions or items; split the request" }
        if (value.getString("status") == "preview") require(cs.length() <= 1 || (0 until cs.length()).none { cs.getJSONObject(it).getString("name") == "undo_last" }) { "Undo must be previewed alone" }
        val issues = value.getJSONArray("issues")
        for (i in 0 until issues.length()) require(issues.getJSONObject(i).getInt("call_index") < cs.length()) { "Clarification points to an absent action" }
        return value
    }

    private fun matches(v: Any?, s: Any?): Boolean = try { check(v, s, ""); true } catch (_: IllegalArgumentException) { false }
    private fun check(v: Any?, s: Any?, path: String) {
        require(s != false) { "$path: field is not permitted here" }; if (s == true) return
        val rule = s as JSONObject
        if (rule.has("const")) require(equal(v, rule.get("const"))) { "$path: incorrect constant" }
        rule.optJSONArray("enum")?.let { choices -> require((0 until choices.length()).any { equal(v, choices.get(it)) }) { "$path: unsupported value" } }
        rule.optString("type").takeIf { it.isNotEmpty() }?.let { type ->
            require(when (type) {
                "object" -> v is JSONObject; "array" -> v is JSONArray; "string" -> v is String
                "number" -> v is Number; "integer" -> v is Number && BigDecimal(v.toString()).stripTrailingZeros().scale() <= 0
                "boolean" -> v is Boolean; else -> false
            }) { "$path: expected $type" }
        }
        if (v is JSONObject) {
            rule.optJSONArray("required")?.let { a -> for (i in 0 until a.length()) require(v.has(a.getString(i))) { "$path: missing ${a.getString(i)}" } }
            val props = rule.optJSONObject("properties")
            for (key in v.keys()) {
                if (props?.has(key) == true) check(v.get(key), props.get(key), "$path/$key")
                else require(rule.opt("additionalProperties") != false) { "$path: unexpected '$key'" }
            }
        }
        if (v is JSONArray) {
            require(!rule.has("minItems") || v.length() >= rule.getInt("minItems")) { "$path: not enough items" }
            require(!rule.has("maxItems") || v.length() <= rule.getInt("maxItems")) { "$path: too many items" }
            if (rule.optBoolean("uniqueItems")) require((0 until v.length()).map { v.get(it).toString() }.distinct().size == v.length()) { "$path: duplicate items" }
            if (rule.has("items")) for (i in 0 until v.length()) check(v.get(i), rule.get("items"), "$path/$i")
        }
        if (v is String) {
            require(v.isNotBlank() && v == v.trim() && v.none { it.code < 32 }) { "$path: blank/padded/control text" }
            require(!rule.has("minLength") || v.codePointCount(0, v.length) >= rule.getInt("minLength"))
            require(!rule.has("maxLength") || v.codePointCount(0, v.length) <= rule.getInt("maxLength"))
            if (rule.has("pattern")) require(Regex(rule.getString("pattern")).containsMatchIn(v)) { "$path: invalid path" }
        }
        if (v is Number) {
            val n = BigDecimal(v.toString()); require(n.toDouble().isFinite())
            if (rule.has("minimum")) require(n >= BigDecimal(rule.get("minimum").toString())) { "$path: value too small" }
            if (rule.has("exclusiveMinimum")) require(n > BigDecimal(rule.get("exclusiveMinimum").toString())) { "$path: must be positive" }
            if (rule.has("maximum")) require(n <= BigDecimal(rule.get("maximum").toString()))
            if (rule.has("multipleOf")) require(n.remainder(BigDecimal(rule.get("multipleOf").toString())).compareTo(BigDecimal.ZERO) == 0) { "$path: money needs at most two decimals" }
        }
        for (kind in listOf("oneOf", "anyOf", "allOf")) rule.optJSONArray(kind)?.let { a ->
            val count = (0 until a.length()).count { matches(v, a.get(it)) }
            require(when (kind) { "oneOf" -> count == 1; "anyOf" -> count > 0; else -> count == a.length() }) { "$path: invalid argument combination ($kind)" }
        }
        if (rule.has("not")) require(!matches(v, rule.get("not"))) { "$path: forbidden value" }
        if (rule.has("if") && matches(v, rule.get("if")) && rule.has("then")) check(v, rule.get("then"), path)
    }
    private fun equal(a: Any?, b: Any?): Boolean = if (a is Number && b is Number) BigDecimal(a.toString()).compareTo(BigDecimal(b.toString())) == 0 else a == b
}

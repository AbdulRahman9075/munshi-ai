package com.munshi_ai.data.db

/**
 * Splits a .sql script into single statements that SQLiteDatabase.execSQL() can run.
 *
 * Why the old line-based version crashed: inside a trigger body, a CASE expression closes with
 * "END;" (e.g. `... THEN RAISE(ABORT, '...') END;`). The old code treated any line ending in
 * "END;" as the end of the trigger, so it cut trg_ledger_credit_validate and
 * trg_payment_allocation_validate in half and onCreate threw "incomplete input".
 *
 * This version tokenizes instead of matching line endings:
 *  - '-- ...' and '/* ... */' comments are dropped
 *  - '...', "...", `...` and [...] are copied verbatim (a ';' or the word END inside is ignored)
 *  - BEGIN and CASE open a block, END closes one
 *  - a ';' ends a statement only when no block is open
 * The terminating ';' is not included in the returned statements.
 */
object SqlScriptParser {

    fun split(script: String): List<String> {
        val statements = mutableListOf<String>()
        val cur = StringBuilder()
        var depth = 0
        var i = 0
        val n = script.length

        fun flush() {
            val s = cur.toString().trim()
            if (s.isNotEmpty()) statements += s
            cur.setLength(0)
            depth = 0
        }

        while (i < n) {
            val c = script[i]
            when {
                // line comment: skip to end of line (the newline itself is appended next loop)
                c == '-' && i + 1 < n && script[i + 1] == '-' -> {
                    while (i < n && script[i] != '\n') i++
                    cur.append(' ')
                }
                // block comment
                c == '/' && i + 1 < n && script[i + 1] == '*' -> {
                    val end = script.indexOf("*/", i + 2)
                    i = if (end < 0) n else end + 2
                    cur.append(' ')
                }
                // quoted strings / identifiers
                c == '\'' || c == '"' || c == '`' -> {
                    i = copyQuoted(script, i, c, cur)
                }
                c == '[' -> {
                    val end = script.indexOf(']', i)
                    val stop = if (end < 0) n - 1 else end
                    cur.append(script, i, stop + 1)
                    i = stop + 1
                }
                // words: only whole words count, so "endDate" or "caseId" are not keywords
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < n && (script[i].isLetterOrDigit() || script[i] == '_')) i++
                    val word = script.substring(start, i)
                    when (word.uppercase()) {
                        "BEGIN", "CASE" -> depth++
                        "END" -> if (depth > 0) depth--
                    }
                    cur.append(word)
                }
                c == ';' -> {
                    if (depth <= 0) flush() else cur.append(c)
                    i++
                }
                else -> {
                    cur.append(c)
                    i++
                }
            }
        }
        flush()
        return statements
    }

    /** Copies a quoted token starting at [start] (handles doubled quotes) and returns the next index. */
    private fun copyQuoted(s: String, start: Int, quote: Char, out: StringBuilder): Int {
        out.append(quote)
        var i = start + 1
        while (i < s.length) {
            val ch = s[i]
            out.append(ch)
            i++
            if (ch == quote) {
                if (i < s.length && s[i] == quote) {
                    out.append(quote)
                    i++
                } else {
                    return i
                }
            }
        }
        return i
    }
}

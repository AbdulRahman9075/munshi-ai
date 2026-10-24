package com.munshi_ai.data.db
/**
 * Splits a .sql script into single statements that SQLiteDatabase.execSQL() can run.
 *
 * A naive split on ';' breaks CREATE TRIGGER, whose body contains ';' before the closing END;.
 * Rules:
 *  - '--' comments are stripped (unless inside a single-quoted string)
 *  - a normal statement ends at a line ending with ';'
 *  - a CREATE TRIGGER statement ends only at a line ending with 'END;'
 */
object SqlScriptParser {

    private val TRIGGER_START = Regex("^\\s*CREATE\\s+(TEMP(ORARY)?\\s+)?TRIGGER\\b", RegexOption.IGNORE_CASE)
    private val TRIGGER_END = Regex("\\bEND\\s*;$", RegexOption.IGNORE_CASE)

    fun split(script: String): List<String> {
        val statements = mutableListOf<String>()
        val current = StringBuilder()

        for (rawLine in script.lineSequence()) {
            val line = stripComment(rawLine).trimEnd()
            if (line.isBlank()) continue
            if (current.isNotEmpty()) current.append('\n')
            current.append(line)

            if (isComplete(current.toString())) {
                statements += current.toString().trim().removeSuffix(";").trim()
                current.setLength(0)
            }
        }
        if (current.isNotBlank()) statements += current.toString().trim()
        return statements
    }

    private fun isComplete(text: String): Boolean {
        val t = text.trimEnd()
        if (!t.endsWith(";")) return false
        return if (TRIGGER_START.containsMatchIn(t)) TRIGGER_END.containsMatchIn(t) else true
    }

    private fun stripComment(line: String): String {
        var inQuote = false
        for (i in line.indices) {
            val c = line[i]
            if (c == '\'') {
                inQuote = !inQuote
            } else if (!inQuote && c == '-' && i + 1 < line.length && line[i + 1] == '-') {
                return line.substring(0, i)
            }
        }
        return line
    }
}

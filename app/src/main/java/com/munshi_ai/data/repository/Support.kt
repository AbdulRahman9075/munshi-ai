package com.munshi_ai.data.repository

import java.util.Locale

internal fun Double.round2(): Double = Math.round(this * 100.0) / 100.0

internal fun Double.round3(): Double = Math.round(this * 1000.0) / 1000.0

internal fun Double.fmt(): String = String.format(Locale.US, "%.2f", this)

/** Trims; returns null if the result is empty. */
internal fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

/** '%term%' for LIKE ... ESCAPE '\', with LIKE wildcards in the term escaped. */
internal fun likePattern(term: String): String =
    "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

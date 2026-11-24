package com.munshi_ai.data.repository

import android.database.sqlite.SQLiteException
import com.munshi_ai.data.db.userFacingError

enum class RepoError {
    INVALID_INPUT,
    PRODUCT_NOT_FOUND,
    PRODUCT_AMBIGUOUS,
    CUSTOMER_NOT_FOUND,
    CUSTOMER_AMBIGUOUS,
    CREDIT_LIMIT_EXCEEDED,
    NOT_FOUND,
    DUPLICATE,
    DATABASE_ERROR,
}

/** A possible match offered back when a name was ambiguous (id + readable label). */
data class Candidate(val id: Long, val label: String)

/**
 * Every operation that can fail for business reasons returns this instead of throwing.
 * The UI / command controller shows [Failure.message]; for PRODUCT_AMBIGUOUS and
 * CUSTOMER_AMBIGUOUS, [Failure.candidates] lets the user pick the right one.
 */
sealed class RepoResult<out T> {
    data class Success<out T>(val data: T) : RepoResult<T>()

    data class Failure(
        val error: RepoError,
        val message: String,
        val candidates: List<Candidate> = emptyList(),
    ) : RepoResult<Nothing>()

    val isSuccess: Boolean get() = this is Success

    fun getOrNull(): T? = (this as? Success<T>)?.data
}

internal fun <T> ok(data: T): RepoResult<T> = RepoResult.Success(data)

internal fun fail(
    error: RepoError,
    message: String,
    candidates: List<Candidate> = emptyList(),
): RepoResult.Failure = RepoResult.Failure(error, message, candidates)

/** Turns unexpected SQLite errors (constraint violations etc.) into a Failure instead of a crash. */
internal inline fun <T> guarded(block: () -> RepoResult<T>): RepoResult<T> =
    try {
        block()
    } catch (e: SQLiteException) {
        fail(RepoError.DATABASE_ERROR, userFacingError(e, "The database could not save this record."))
    }

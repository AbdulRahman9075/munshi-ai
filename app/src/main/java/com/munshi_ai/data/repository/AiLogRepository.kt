package com.munshi_ai.data.repository

import com.munshi_ai.data.db.*

enum class AiLogStatus { SUCCESS, PARSE_ERROR, VALIDATION_FAILED, CANCELLED_BY_USER }

/** One AI command run, as written by the command controller. */
data class AiLogEntry(
    val rawCommand: String,
    val status: AiLogStatus,
    val voiceInput: Boolean = false,
    val modelName: String? = null,
    /** Exactly what the model wrote. */
    val modelOutput: String? = null,
    /** Intent names that were run (or attempted), comma separated. */
    val parsedIntent: String? = null,
    val errorMessage: String? = null,
    val inferenceLatencyMs: Long? = null,
    val totalLatencyMs: Long? = null,
    val transactionId: Long? = null,
)

data class AiLogInfo(
    val id: Long,
    val rawCommand: String,
    val inputMode: String,
    val modelName: String?,
    val modelOutput: String?,
    val parsedIntent: String?,
    val status: String,
    val errorMessage: String?,
    val inferenceLatencyMs: Long?,
    val totalLatencyMs: Long?,
    val userCorrected: Boolean,
    val transactionId: Long?,
    val createdAt: String,
)

/** History of AI commands: used for debugging and for measuring accuracy and latency. */
class AiLogRepository internal constructor(private val db: MunshiDatabase) {

    /** Saves one run. Returns the log id. */
    fun record(entry: AiLogEntry): RepoResult<Long> = guarded {
        val command = entry.rawCommand.clean()
        val mode = if (entry.voiceInput) "VOICE" else "TEXT"
        if (command == null) {
            fail(RepoError.INVALID_INPUT, "Command text is required")
        } else {
            ok(
                db.insert(
                    "AiCommandLog",
                    mapOf(
                        "rawCommand" to command,
                        "inputMode" to mode,
                        "modelName" to entry.modelName,
                        "modelOutputJson" to entry.modelOutput,
                        "parsedIntent" to entry.parsedIntent,
                        "status" to entry.status.name,
                        "errorMessage" to entry.errorMessage,
                        "inferenceLatencyMs" to entry.inferenceLatencyMs,
                        "totalLatencyMs" to entry.totalLatencyMs,
                        "transactionId" to entry.transactionId,
                    ),
                ),
            )
        }
    }

    /** Marks that the user had to fix what the AI understood (for accuracy statistics). */
    fun markCorrected(logId: Long): RepoResult<Unit> = guarded {
        if (db.updateById("AiCommandLog", logId, mapOf("userCorrected" to true)) == 0) {
            fail(RepoError.NOT_FOUND, "Log entry $logId not found")
        } else {
            ok(Unit)
        }
    }

    /** Newest first. */
    fun listRecent(limit: Int = 50, offset: Int = 0): List<AiLogInfo> =
        db.query("AiCommandLog", orderBy = "createdAt DESC, id DESC", limit = limit, offset = offset).map {
            AiLogInfo(
                id = it.long("id"),
                rawCommand = it.string("rawCommand"),
                inputMode = it.string("inputMode"),
                modelName = it.stringOrNull("modelName"),
                modelOutput = it.stringOrNull("modelOutputJson"),
                parsedIntent = it.stringOrNull("parsedIntent"),
                status = it.string("status"),
                errorMessage = it.stringOrNull("errorMessage"),
                inferenceLatencyMs = it.longOrNull("inferenceLatencyMs"),
                totalLatencyMs = it.longOrNull("totalLatencyMs"),
                userCorrected = it.bool("userCorrected"),
                transactionId = it.longOrNull("transactionId"),
                createdAt = it.string("createdAt"),
            )
        }
}

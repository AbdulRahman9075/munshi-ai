package com.munshi_ai.slm

enum class SlmState {
    UNLOADED,
    LOADING,
    READY,
    FAILED
}

enum class SlmError {
    NOT_LOADED,
    MODEL_NOT_FOUND,
    MODEL_LOAD_FAILED,
    GRAMMAR_NOT_FOUND,
    NATIVE_LIBRARY_MISSING,
    INFERENCE_FAILED
}

enum class FinishReason {
    END_OF_TEXT,
    MAX_TOKENS,
    CANCELLED,
    STOPPED_BY_LISTENER,
    GRAMMAR_REJECTED
}

sealed class SlmOutcome<out T> {
    data class Success<out T>(val value: T) : SlmOutcome<T>()
    data class Failure(val error: SlmError, val message: String) : SlmOutcome<Nothing>()
}

data class SlmResult(
    val text: String,
    val promptTokens: Int,
    val generatedTokens: Int,
    val promptEvalMs: Long,
    val generationMs: Long,
    val finishReason: FinishReason,
    val cachedPromptTokens: Int = 0
) {
    val inferenceMs: Long
        get() = promptEvalMs + generationMs

    val tokensPerSecond: Double
        get() = if (generationMs > 0) generatedTokens * 1000.0 / generationMs else 0.0
}

data class SlmLoadInfo(
    val modelPath: String,
    val modelDescription: String,
    val loadTimeMs: Long,
    val contextSize: Int,
    val threads: Int,
    val systemInfo: String
)

fun interface SlmTokenListener {
    fun onToken(piece: String): Boolean
}

data class SlmGenerationOptions(
    val maxNewTokens: Int,
    val temperature: Float,
    val topK: Int,
    val topP: Float,
    val seed: Int
) {
    companion object {
        fun from(config: SlmConfig) = SlmGenerationOptions(
            maxNewTokens = config.maxNewTokens,
            temperature = config.temperature,
            topK = config.topK,
            topP = config.topP,
            seed = config.seed
        )
    }
}

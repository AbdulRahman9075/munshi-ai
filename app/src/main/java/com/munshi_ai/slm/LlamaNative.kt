package com.munshi_ai.slm

/** Called by native code for every chunk of generated text (complete UTF-8 characters only). Return false to stop. */
internal fun interface NativeTokenCallback {
    fun onToken(bytes: ByteArray): Boolean
}

/**
 * Raw JNI declarations. Implemented in app/src/main/cpp/llama_bridge.cpp and registered by name in JNI_OnLoad,
 * so the method names, parameter order and types here must match the signatures table in that file.
 * Do not add 'internal' members here: Kotlin renames them and the native lookup would fail.
 * Use SlmEngine, not this class.
 */
internal class LlamaNative {

    external fun nativeLoad(
        modelPath: ByteArray,
        nCtx: Int,
        nBatch: Int,
        nThreads: Int,
        nGpuLayers: Int,
        useMmap: Boolean,
        useExtraBufferTypes: Boolean,
    ): Long

    external fun nativeUnload(engine: Long)

    external fun nativeConfigurePrefix(engine: Long, prefix: ByteArray?, cachePath: ByteArray?, addSpecial: Boolean)

    external fun nativeCancel(engine: Long)

    external fun nativeSetGrammarGuard(engine: Long, enabled: Boolean)

    external fun nativeLastError(): ByteArray

    external fun nativeSystemInfo(): ByteArray

    external fun nativeModelDesc(engine: Long): ByteArray?

    external fun nativeApplyChatTemplate(engine: Long, system: ByteArray?, user: ByteArray): ByteArray?

    /** stats: [promptTokens, generatedTokens, promptEvalMs, generationMs, status, cachedPromptTokens]. */
    external fun nativeGenerate(
        engine: Long,
        prompt: ByteArray,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        seed: Int,
        grammar: ByteArray?,
        addSpecial: Boolean,
        callback: NativeTokenCallback?,
        stats: LongArray,
    ): ByteArray?

    companion object {
        init {
            System.loadLibrary("munshi_llama")
        }
    }
}

package com.munshi_ai.slm

/**
 * Settings for loading and running the already-trained model. The layer does not judge the model's output;
 * it only runs the model and hands the text on.
 */
data class SlmConfig(
    /**
     * The fine-tuned, quantised model (GGUF). Looked up in internal storage (filesDir/slm/),
     * then external app storage (Android/data/<applicationId>/files/slm/), then assets (assets/slm/).
     */
    val modelFileName: String = "munshiai.gguf",

    /** Context window in tokens: the prompt plus the answer must fit. Smaller = faster and less memory. */
    val contextSize: Int = 1024,
    val batchSize: Int = 512,
    val threads: Int = defaultThreads(),
    /** 0 = CPU only. */
    val gpuLayers: Int = 0,
    val useMmap: Boolean = true,
    /** Allow backend-specific weight repacking. Disabling it can reduce memory. */
    val useExtraBufferTypes: Boolean = true,

    /** File-backed prefix state, including recurrent layers. Enable after desktop parity/latency checks. */
    val cacheSystemPrompt: Boolean = false,
    /** Optional bundled grammar asset under assets/slm/. */
    val grammarAssetName: String? = null,
    /** Reject instead of repairing a model answer that leaves the grammar. */
    val guardInvalidGrammar: Boolean = false,

    val systemPrompt: String? = null,
    // ---- how the command is handed to the model. Must match how the model was trained.
    /**
     * Manual prompt layout with a {command} placeholder, e.g. "<|user|>\n{command}<|end|>\n<|assistant|>\n".
     * If set, it is used instead of the options below.
     */
    val promptTemplate: String? = null,
    /**
     * true  = wrap the command in the chat template stored inside the GGUF file (no system prompt).
     * false = send the command text exactly as typed.
     */
    val useChatTemplate: Boolean = true,
    /** Let the tokenizer add BOS/EOS as the model expects. Turn off if the prompt already contains them. */
    val addSpecialTokens: Boolean = true,

    // ---- generation
    /** Upper limit on the answer length. */
    val maxNewTokens: Int = 384,
    /** 0 = greedy (always the most likely token). */
    val temperature: Float = 0f,
    val topK: Int = 40,
    val topP: Float = 0.95f,
    val seed: Int = 1234,
)

private fun defaultThreads(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

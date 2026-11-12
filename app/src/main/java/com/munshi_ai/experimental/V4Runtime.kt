package com.munshi_ai.experimental

import android.content.Context
import com.munshi_ai.slm.SlmConfig

object V4Runtime {
    const val MODEL_FILE = "munshiai-v4-d828c374.gguf"
    const val PROMPT_TEMPLATE = "<|im_start|>system\n{system}<|im_end|>\n<|im_start|>user\n{command}<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"

    fun config(context: Context) = SlmConfig(
        modelFileName = MODEL_FILE,
        contextSize = 6144,
        // Finer invariant-prefix boundaries reduce the uncached suffix per request.
        // This changes processing chunks, not the context or answer limits.
        batchSize = 64,
        maxNewTokens = 3072,
        systemPrompt = context.assets.open("slm/v4_system_prompt.txt").bufferedReader().use { it.readText().trim() },
        promptTemplate = PROMPT_TEMPLATE,
        useChatTemplate = false,
        addSpecialTokens = false,
        useExtraBufferTypes = false,
        cacheSystemPrompt = true,
        grammarAssetName = "v4.gbnf",
        guardInvalidGrammar = true,
    )
}

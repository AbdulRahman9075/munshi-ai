package com.munshi_ai.slm

/**
 * Hands the user's command to the model in the layout it was trained with. Nothing is added to the
 * command's meaning: no instructions, no examples.
 *
 *  1. SlmConfig.promptTemplate, if set ({command} is replaced);
 *  2. else the chat template stored in the GGUF file, if SlmConfig.useChatTemplate is true;
 *  3. else the command text as typed.
 */

internal class PromptBuilder(
    private val config: SlmConfig,
    private val applyChatTemplate: (system: String?, user: String) -> String?
) {
    fun build(command: String): String {
        val template = config.promptTemplate

        if (template != null) {
            return template
                .replace("{system}", config.systemPrompt.orEmpty())
                .replace("{command}", command)
        }

        if (config.useChatTemplate) {
            return applyChatTemplate(config.systemPrompt, command)
                ?: command
        }

        return if (config.systemPrompt.isNullOrBlank()) {
            command
        } else {
            "${config.systemPrompt}\n\n$command"
        }
    }
}

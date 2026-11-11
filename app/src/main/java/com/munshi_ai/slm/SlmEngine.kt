package com.munshi_ai.slm

import android.content.Context
import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.Executors

class SlmEngine(
    context: Context,
    val config: SlmConfig = SlmConfig()
) {
    private val cacheDir = context.applicationContext.cacheDir
    val store = ModelStore(context.applicationContext)
    private val native by lazy { LlamaNative() }
    private val lock = Any()
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "slm-engine").apply { isDaemon = true }
    }

    @Volatile
    private var handle: Long = 0L

    private var promptBuilder: PromptBuilder? = null
    private var loadInfo: SlmLoadInfo? = null
    private var grammarBytes: ByteArray? = null
    private var prefixCacheFile: java.io.File? = null

    @Volatile
    var state: SlmState = SlmState.UNLOADED
        private set

    val isLoaded: Boolean
        get() = handle != 0L

    fun loadModel(): SlmOutcome<SlmLoadInfo> =
        synchronized(lock) { doLoad() }

    fun loadModelAsync(onResult: (SlmOutcome<SlmLoadInfo>) -> Unit) {
        worker.execute {
            onResult(loadModel())
        }
    }

    fun unload() {
        synchronized(lock) {
            val h = handle

            if (h != 0L) {
                native.nativeUnload(h)
            }
            PrefixCacheFiles.release(prefixCacheFile)
            prefixCacheFile = null

            handle = 0L
            promptBuilder = null
            loadInfo = null
            grammarBytes = null
            state = SlmState.UNLOADED
        }
    }

    fun generate(
        command: String,
        listener: SlmTokenListener? = null,
        options: SlmGenerationOptions = SlmGenerationOptions.from(config)
    ): SlmOutcome<SlmResult> = synchronized(lock) {
        val builder = promptBuilder

        if (handle == 0L || builder == null) {
            SlmOutcome.Failure(
                SlmError.NOT_LOADED,
                "Model is not loaded. Call loadModel() first."
            )
        } else {
            runModel(builder.build(command), listener, options)
        }
    }

    fun generateAsync(
        command: String,
        listener: SlmTokenListener? = null,
        options: SlmGenerationOptions = SlmGenerationOptions.from(config),
        onResult: (SlmOutcome<SlmResult>) -> Unit
    ) {
        worker.execute {
            onResult(generate(command, listener, options))
        }
    }

    fun generateRaw(
        prompt: String,
        listener: SlmTokenListener? = null,
        options: SlmGenerationOptions = SlmGenerationOptions.from(config)
    ): SlmOutcome<SlmResult> = synchronized(lock) {
        if (handle == 0L) {
            SlmOutcome.Failure(
                SlmError.NOT_LOADED,
                "Model is not loaded. Call loadModel() first."
            )
        } else {
            runModel(prompt, listener, options)
        }
    }

    fun cancel() {
        val h = handle
        if (h != 0L) {
            native.nativeCancel(h)
        }
    }

    fun previewPrompt(command: String): String? =
        synchronized(lock) {
            promptBuilder?.build(command)
        }

    fun loadInfo(): SlmLoadInfo? = loadInfo

    fun systemInfo(): String =
        try {
            String(native.nativeSystemInfo(), Charsets.UTF_8).trim()
        } catch (e: UnsatisfiedLinkError) {
            "native library not available"
        }

    private fun doLoad(): SlmOutcome<SlmLoadInfo> {
        loadInfo?.let {
            if (handle != 0L) {
                return SlmOutcome.Success(it)
            }
        }

        state = SlmState.LOADING
        val started = SystemClock.elapsedRealtime()

        val grammarName = config.grammarAssetName
        val grammar = if (grammarName != null) {
            val text = try {
                store.readAssetText(grammarName)
            } catch (_: IOException) {
                null
            }
            if (text.isNullOrBlank()) {
                state = SlmState.FAILED
                return SlmOutcome.Failure(SlmError.GRAMMAR_NOT_FOUND, "Grammar '$grammarName' is missing or empty.")
            }
            text.toByteArray(Charsets.UTF_8)
        } else {
            if (config.guardInvalidGrammar) {
                state = SlmState.FAILED
                return SlmOutcome.Failure(SlmError.GRAMMAR_NOT_FOUND, "Grammar guard requires a grammar file.")
            }
            null
        }

        val modelFile = try {
            store.prepareModel(config.modelFileName)
        } catch (e: IOException) {
            state = SlmState.FAILED
            return SlmOutcome.Failure(
                SlmError.MODEL_LOAD_FAILED,
                "Could not copy the model file: ${e.message}"
            )
        }

        if (modelFile == null) {
            state = SlmState.FAILED
            return SlmOutcome.Failure(
                SlmError.MODEL_NOT_FOUND,
                "Model file '${config.modelFileName}' not found. Put it in: ${store.describeLocations()}"
            )
        }

        val newHandle = try {
            native.nativeLoad(
                modelFile.absolutePath.toByteArray(Charsets.UTF_8),
                config.contextSize,
                config.batchSize,
                config.threads,
                config.gpuLayers,
                config.useMmap,
                config.useExtraBufferTypes
            )
        } catch (e: UnsatisfiedLinkError) {
            state = SlmState.FAILED
            return SlmOutcome.Failure(
                SlmError.NATIVE_LIBRARY_MISSING,
                "The native llama library could not be loaded: ${e.message}"
            )
        }

        if (newHandle == 0L) {
            state = SlmState.FAILED
            val reason = try {
                String(native.nativeLastError(), Charsets.UTF_8).ifEmpty {
                    "Unknown error"
                }
            } catch (e: UnsatisfiedLinkError) {
                "Native library is unavailable"
            }

            return SlmOutcome.Failure(
                SlmError.MODEL_LOAD_FAILED,
                reason
            )
        }

        handle = newHandle
        grammarBytes = grammar
        native.nativeSetGrammarGuard(newHandle, config.guardInvalidGrammar)

        promptBuilder = PromptBuilder(
            config = config,
            applyChatTemplate = ::applyModelChatTemplate
        )

        if (config.cacheSystemPrompt) {
            val prefix = promptBuilder?.reusablePrefix()
            // A unique path prevents another engine's state from being loaded.
            val cacheFile = if (prefix != null) PrefixCacheFiles.acquire(cacheDir) else null
            prefixCacheFile = cacheFile
            native.nativeConfigurePrefix(
                newHandle,
                prefix?.toByteArray(Charsets.UTF_8),
                cacheFile?.absolutePath?.toByteArray(Charsets.UTF_8),
                config.addSpecialTokens
            )
        }

        val info = SlmLoadInfo(
            modelPath = modelFile.absolutePath,
            modelDescription = native.nativeModelDesc(newHandle)
                ?.let { String(it, Charsets.UTF_8) }
                .orEmpty(),
            loadTimeMs = SystemClock.elapsedRealtime() - started,
            contextSize = config.contextSize,
            threads = config.threads,
            systemInfo = systemInfo()
        )

        loadInfo = info
        state = SlmState.READY

        return SlmOutcome.Success(info)
    }

    private fun applyModelChatTemplate(
        system: String?,
        user: String
    ): String? {
        val h = handle
        if (h == 0L) return null

        val bytes = native.nativeApplyChatTemplate(
            h,
            system?.toByteArray(Charsets.UTF_8),
            user.toByteArray(Charsets.UTF_8)
        )

        return bytes?.let { String(it, Charsets.UTF_8) }
    }

    private fun runModel(
        prompt: String,
        listener: SlmTokenListener?,
        options: SlmGenerationOptions
    ): SlmOutcome<SlmResult> {
        val stats = LongArray(6)

        val callback: NativeTokenCallback? = listener?.let { tokenListener ->
            NativeTokenCallback { bytes ->
                tokenListener.onToken(String(bytes, Charsets.UTF_8))
            }
        }

        val bytes = native.nativeGenerate(
            handle,
            prompt.toByteArray(Charsets.UTF_8),
            options.maxNewTokens,
            options.temperature,
            options.topK,
            options.topP,
            options.seed,
            grammarBytes,
            config.addSpecialTokens,
            callback,
            stats
        )

        val status = stats[4].toInt()

        if (bytes == null || status < 0) {
            return SlmOutcome.Failure(
                SlmError.INFERENCE_FAILED,
                "Model run failed (code $status)."
            )
        }

        val text = String(bytes, Charsets.UTF_8)

        val finishReason = when (status) {
            0 -> FinishReason.END_OF_TEXT
            1 -> FinishReason.MAX_TOKENS
            2 -> FinishReason.CANCELLED
            4 -> FinishReason.GRAMMAR_REJECTED
            else -> FinishReason.STOPPED_BY_LISTENER
        }

        return SlmOutcome.Success(
            SlmResult(
                text = text,
                promptTokens = stats[0].toInt(),
                generatedTokens = stats[1].toInt(),
                promptEvalMs = stats[2],
                generationMs = stats[3],
                finishReason = finishReason,
                cachedPromptTokens = stats[5].toInt()
            )
        )
    }

    companion object {
        @Volatile
        private var instance: SlmEngine? = null

        fun getInstance(
            context: Context,
            config: SlmConfig = SlmConfig()
        ): SlmEngine = synchronized(this) {
            val current = instance
            if (current != null && current.config == config) current else {
                current?.unload()
                SlmEngine(context, config).also { instance = it }
            }
        }
    }
}

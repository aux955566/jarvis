package com.bot.assistant.core.ai

import com.bot.assistant.core.domain.AssistantResult
import com.bot.assistant.core.security.ModelIntegrityVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

data class LlmTurn(
    val role: String, // "user" or "assistant"
    val content: String
)

data class QwenModelSpec(
    val displayName: String = "Qwen2.5 1.5B Instruct (Q4_K_M GGUF)",
    val approxFileSizeBytes: Long = 1_120_000_000L,
    val defaultContextTokens: Int = 2048,
    val benchmarkedMaxContextTokens: Int = 4096,
    val recommendedMinDeviceRamMb: Long = 6_144L
)

data class LocalModelState(
    val isRuntimeLinked: Boolean = false,
    val isModelLoaded: Boolean = false,
    val modelPath: String? = null,
    val modelName: String? = null,
    val modelFileSizeBytes: Long = 0L,
    val verifiedSha256: String? = null,
    val contextTokens: Int = 2048,
    val accelerationLabel: String = "CPU (arm64-v8a; GPU not enabled)",
    val statusDetail: String = "No GGUF model loaded. Import or download a .gguf model in Settings.",
    val spec: QwenModelSpec = QwenModelSpec()
)

data class ModelCompatibilityReport(
    val isCompatible: Boolean,
    val summary: String,
    val guidance: String = ""
)

/**
 * Contract for on-device llama.cpp GGUF inference with streaming token output & history.
 */
interface LlamaCppRuntimeBridge {
    val isNativeLibraryAvailable: Boolean
    val lastErrorMessage: String
    suspend fun loadModel(filePath: String, contextTokens: Int, threads: Int = 4): Boolean
    fun generateStream(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int
    ): Flow<String>
    fun generateStreamWithHistory(
        systemPrompt: String,
        history: List<LlmTurn>,
        maxTokens: Int,
        temperature: Float = 0.7f,
        topP: Float = 0.9f
    ): Flow<String> = generateStream(systemPrompt, history.lastOrNull()?.content.orEmpty(), maxTokens)
    suspend fun generate(systemPrompt: String, userPrompt: String, maxTokens: Int): String?
    fun stopGeneration()
    suspend fun unload()
}

/**
 * Real JNI-backed bridge calling official ggml-org/llama.cpp (`libjarvis_llama_jni.so`).
 */
class NativeLlamaCppRuntimeBridge : LlamaCppRuntimeBridge {
    override val isNativeLibraryAvailable: Boolean
        get() = LlamaCppNative.isLibraryLoaded

    override var lastErrorMessage: String = ""
        private set

    override suspend fun loadModel(filePath: String, contextTokens: Int, threads: Int): Boolean =
        withContext(Dispatchers.IO) {
            if (!isNativeLibraryAvailable) {
                lastErrorMessage = "Native libjarvis_llama_jni.so could not load (arm64-v8a device required)."
                return@withContext false
            }
            val f = File(filePath)
            if (!f.exists() || !f.canRead() || f.length() == 0L) {
                lastErrorMessage = "Model file missing or unreadable: ${f.absolutePath}"
                return@withContext false
            }
            if (!LocalLLMManager.hasValidGgufMagic(f)) {
                lastErrorMessage = "'${f.name}' is not a valid GGUF file (bad header — check download completed)."
                return@withContext false
            }
            val ok = LlamaCppNative.nativeLoadModel(f.absolutePath, contextTokens, threads)
            lastErrorMessage = if (ok) "" else LlamaCppNative.nativeGetLastError().ifBlank {
                "llama.cpp failed to load '${f.name}'. Check quantization & free RAM."
            }
            ok
        }

    override fun generateStream(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int
    ): Flow<String> = generateStreamWithHistory(
        systemPrompt = systemPrompt,
        history = listOf(LlmTurn("user", userPrompt)),
        maxTokens = maxTokens,
        temperature = 0.7f,
        topP = 0.9f
    )

    override fun generateStreamWithHistory(
        systemPrompt: String,
        history: List<LlmTurn>,
        maxTokens: Int,
        temperature: Float,
        topP: Float
    ): Flow<String> = channelFlow {
        if (!isNativeLibraryAvailable || !LlamaCppNative.nativeIsLoaded()) {
            lastErrorMessage = "Local LLM model is not loaded."
            close()
            return@channelFlow
        }
        lastErrorMessage = ""
        val roles = history.map { it.role }.toTypedArray()
        val contents = history.map { it.content }.toTypedArray()
        LlamaCppNative.nativeGenerateWithHistory(
            systemPrompt = systemPrompt,
            roles = roles,
            contents = contents,
            maxTokens = maxTokens,
            temperature = temperature,
            topP = topP,
            callback = LlamaTokenCallback { piece ->
                if (isClosedForSend) {
                    false
                } else {
                    // Use trySendBlocking on Dispatchers.IO so backpressure pauses cleanly instead of aborting generation.
                    trySendBlocking(piece).isSuccess
                }
            }
        )
        val nativeErr = runCatching { LlamaCppNative.nativeGetLastError() }.getOrDefault("")
        if (nativeErr.isNotBlank()) {
            lastErrorMessage = nativeErr
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun generate(systemPrompt: String, userPrompt: String, maxTokens: Int): String? =
        withContext(Dispatchers.IO) {
            if (!isNativeLibraryAvailable || !LlamaCppNative.nativeIsLoaded()) return@withContext null
            lastErrorMessage = ""
            val out = LlamaCppNative.nativeGenerateWithHistory(
                systemPrompt = systemPrompt,
                roles = arrayOf("user"),
                contents = arrayOf(userPrompt),
                maxTokens = maxTokens,
                temperature = 0.7f,
                topP = 0.9f,
                callback = LlamaTokenCallback { true }
            )
            val nativeErr = runCatching { LlamaCppNative.nativeGetLastError() }.getOrDefault("")
            if (nativeErr.isNotBlank()) lastErrorMessage = nativeErr
            out.ifBlank { null }
        }

    override fun stopGeneration() {
        if (isNativeLibraryAvailable) {
            LlamaCppNative.nativeRequestStop()
        }
    }

    override suspend fun unload() {
        withContext(Dispatchers.IO) {
            if (isNativeLibraryAvailable) {
                LlamaCppNative.nativeUnloadModel()
            }
        }
    }
}

/**
 * Manages real on-device llama.cpp + GGUF model lifecycle (Qwen2.5 0.5B/1.5B, Llama 3.2 1B, etc.).
 * - Verifies GGUF integrity (and optional SHA-256 digest via [ModelIntegrityVerifier]).
 * - Supports bounded multi-turn conversation history, configurable temperature, maxTokens & context.
 * - Never silently falls back to cloud AI.
 */
class LocalLLMManager(
    private val runtimeBridge: LlamaCppRuntimeBridge = NativeLlamaCppRuntimeBridge(),
    val spec: QwenModelSpec = QwenModelSpec()
) : OfflineAssistantEngine {

    override val providerName: String = "llama.cpp (CPU arm64-v8a)"

    var state: LocalModelState = LocalModelState(
        isRuntimeLinked = runtimeBridge.isNativeLibraryAvailable,
        spec = spec
    )
        private set

    fun lastError(): String = runtimeBridge.lastErrorMessage

    override suspend fun initialize(config: LocalModelConfig?): EngineStatus {
        val hasNative = runtimeBridge.isNativeLibraryAvailable
        if (config == null || config.modelPath.isBlank()) {
            state = state.copy(
                isRuntimeLinked = hasNative,
                isModelLoaded = false,
                modelPath = null,
                modelName = null,
                modelFileSizeBytes = 0L,
                statusDetail = if (hasNative) {
                    "llama.cpp JNI ready (CPU). Import or download a .gguf model in Settings."
                } else {
                    "llama.cpp native runtime unavailable on this CPU ABI (arm64-v8a required)."
                }
            )
            return if (hasNative) EngineStatus.ModelMissing(state.statusDetail)
            else EngineStatus.Unavailable(state.statusDetail)
        }

        val file = File(config.modelPath)
        if (!file.exists() || !file.canRead()) {
            state = state.copy(
                isRuntimeLinked = hasNative,
                isModelLoaded = false,
                statusDetail = "Selected GGUF file not found: ${file.name}"
            )
            return EngineStatus.ModelMissing(state.statusDetail)
        }

        // Security integrity verification when expectedSha256 is supplied
        if (config.expectedSha256.isNotBlank()) {
            val check = withContext(Dispatchers.IO) {
                ModelIntegrityVerifier.verifyGgufFile(file, config.expectedSha256, minBytes = 4L)
            }
            if (!check.isValid) {
                state = state.copy(
                    isRuntimeLinked = hasNative,
                    isModelLoaded = false,
                    statusDetail = "Model security check failed: ${check.message}"
                )
                return EngineStatus.Unavailable(state.statusDetail)
            }
        }

        val ctxTokens = config.maxContextTokens.coerceIn(512, spec.benchmarkedMaxContextTokens)
        val threads = recommendedThreads()
        val ok = runtimeBridge.loadModel(file.absolutePath, ctxTokens, threads = threads)
        state = state.copy(
            isRuntimeLinked = hasNative,
            isModelLoaded = ok,
            modelPath = file.absolutePath,
            modelName = file.name,
            modelFileSizeBytes = file.length(),
            verifiedSha256 = config.expectedSha256.takeIf { ok && it.isNotBlank() },
            contextTokens = ctxTokens,
            statusDetail = if (ok) {
                "Loaded & active: ${file.name} (${formatBytes(file.length())}, ctx=$ctxTokens, $threads CPU threads)."
            } else {
                runtimeBridge.lastErrorMessage.ifBlank {
                    "Uploaded '${file.name}' (${formatBytes(file.length())}), but llama.cpp failed to load it."
                }
            }
        )
        return if (ok) EngineStatus.Ready else EngineStatus.Unavailable(state.statusDetail)
    }

    override fun isReady(): Boolean = runtimeBridge.isNativeLibraryAvailable && state.isModelLoaded

    fun generateStream(userText: String, maxTokens: Int = 256): Flow<String> =
        generateStreamWithHistory(
            history = listOf(LlmTurn("user", userText)),
            maxTokens = maxTokens,
            temperature = 0.7f
        )

    fun generateStreamWithHistory(
        history: List<LlmTurn>,
        maxTokens: Int = 256,
        temperature: Float = 0.7f,
        topP: Float = 0.9f
    ): Flow<String> =
        runtimeBridge.generateStreamWithHistory(
            systemPrompt = JarvisPersonality.SYSTEM_PROMPT,
            history = history,
            maxTokens = maxTokens.coerceIn(32, 1024),
            temperature = temperature.coerceIn(0.0f, 1.5f),
            topP = topP.coerceIn(0.1f, 1.0f)
        )

    fun stopGeneration() = runtimeBridge.stopGeneration()

    /** Low-temperature one-shot call with its own system prompt, used by the agents. */
    suspend fun complete(system: String, user: String, maxTokens: Int): String? {
        if (!isReady()) return null
        val out = StringBuilder()
        runtimeBridge.generateStreamWithHistory(
            systemPrompt = system,
            history = listOf(LlmTurn("user", user)),
            maxTokens = maxTokens,
            temperature = 0.1f,
            topP = 0.9f
        ).collect { out.append(it) }
        return out.toString().trim().ifEmpty { null }
    }

    override suspend fun respond(request: AssistantRequest): AssistantResult {
        if (!isReady()) {
            return AssistantResult.Refused(state.statusDetail)
        }
        val raw = runtimeBridge.generate(
            systemPrompt = JarvisPersonality.SYSTEM_PROMPT,
            userPrompt = request.text,
            maxTokens = 256
        ) ?: return AssistantResult.Refused(
            runtimeBridge.lastErrorMessage.ifBlank { "Local model returned no output." }
        )
        return AssistantResult.Message(raw.trim())
    }

    override suspend fun close() {
        runtimeBridge.unload()
        state = state.copy(
            isModelLoaded = false,
            statusDetail = if (state.modelName != null) {
                "Model saved (${state.modelName}) • unloaded from RAM."
            } else {
                "No GGUF model loaded."
            }
        )
    }

    fun inspectCompatibility(file: File, totalRamMb: Long, availableRamMb: Long): ModelCompatibilityReport {
        if (!file.exists()) return ModelCompatibilityReport(false, "Missing file", "Import or download a .gguf model.")
        if (!file.name.endsWith(".gguf", ignoreCase = true)) {
            return ModelCompatibilityReport(
                false,
                "Unsupported format (.${file.extension})",
                "llama.cpp only runs .gguf files. Safetensors/PyTorch .bin files require conversion to GGUF first."
            )
        }
        if (!hasValidGgufMagic(file)) {
            return ModelCompatibilityReport(
                false,
                "Corrupt or incomplete GGUF header",
                "Delete this file and re-download cleanly from Hugging Face."
            )
        }
        val fileMb = file.length() / (1024L * 1024L)
        return when {
            availableRamMb in 1 until (fileMb + 400L) -> ModelCompatibilityReport(
                true,
                "Warning: Low free RAM ($availableRamMb MB free for $fileMb MB model)",
                "Close background apps, use context 1024, or try Qwen2.5 0.5B (~398 MB)."
            )
            totalRamMb in 1 until 4096L && fileMb > 700L -> ModelCompatibilityReport(
                true,
                "Tight RAM ($totalRamMb MB total)",
                "Models above 700 MB may OOM on <4 GB RAM phones. Use Qwen2.5 0.5B Q4_K_M."
            )
            else -> ModelCompatibilityReport(
                true,
                "Compatible GGUF (${formatBytes(file.length())})",
                "Ready for CPU inference on arm64-v8a."
            )
        }
    }

    fun inspectRamAdequacy(totalRamMb: Long): String = when {
        totalRamMb <= 0L -> "RAM unknown — benchmark before loading a 1.5B GGUF model."
        totalRamMb < 4_096L -> "Low RAM (${totalRamMb} MB): Qwen2.5 1.5B Q4_K_M (~1.12 GB) may OOM; try a 0.5B model or ctx 1024."
        totalRamMb < spec.recommendedMinDeviceRamMb -> "Moderate RAM (${totalRamMb} MB): start strictly at 2048 context tokens."
        else -> "RAM OK (${totalRamMb} MB): 2048 default; 4096 available after benchmark."
    }

    fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        fun recommendedThreads(): Int {
            val cores = Runtime.getRuntime().availableProcessors()
            return (cores / 2).coerceIn(2, 4)
        }

        fun hasValidGgufMagic(file: File): Boolean = runCatching {
            if (file.length() < 4L) return@runCatching false
            FileInputStream(file).use { input ->
                val magic = ByteArray(4)
                val read = input.read(magic)
                read == 4 &&
                    magic[0] == 'G'.code.toByte() &&
                    magic[1] == 'G'.code.toByte() &&
                    magic[2] == 'U'.code.toByte() &&
                    magic[3] == 'F'.code.toByte()
            }
        }.getOrDefault(false)

        fun formatBytes(bytes: Long): String = when {
            bytes >= 1_073_741_824L -> "%.2f GB".format(bytes / 1_073_741_824.0)
            bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
            bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
            else -> "$bytes B"
        }

        fun trimHistory(turns: List<LlmTurn>, maxTurns: Int): List<LlmTurn> {
            if (maxTurns <= 0) return emptyList()
            val maxItems = maxTurns * 2
            return if (turns.size > maxItems) turns.takeLast(maxItems) else turns
        }
    }
}

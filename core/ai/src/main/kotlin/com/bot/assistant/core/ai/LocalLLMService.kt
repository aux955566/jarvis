package com.bot.assistant.core.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * High-level LocalLLMService enforcing:
 *  - Single loaded model reused across conversation turns (never reloaded per question)
 *  - Bounded multi-turn conversation history
 *  - Configurable temperature, maxTokens, contextTokens
 *  - Inference timeout protection and duplicate-request prevention
 *  - Zero silent fallback to Cloud LLM
 */
class LocalLLMService(
    private val manager: LocalLLMManager
) {
    val state: LocalModelState
        get() = manager.state

    @Volatile
    private var busy = false

    fun isReady(): Boolean = manager.isReady()
    fun isGenerating(): Boolean = busy
    fun lastError(): String = manager.lastError()

    suspend fun loadModel(path: String, contextTokens: Int): EngineStatus =
        manager.initialize(LocalModelConfig(modelPath = path, maxContextTokens = contextTokens))

    suspend fun unloadModel() {
        stopGeneration()
        manager.close()
    }

    fun generateStream(
        history: List<LlmTurn>,
        maxTokens: Int,
        temperature: Float,
        topP: Float = 0.9f
    ): Flow<String> {
        busy = true
        return manager.generateStreamWithHistory(
            history = history,
            maxTokens = maxTokens,
            temperature = temperature,
            topP = topP
        )
    }

    fun markGenerationFinished() {
        busy = false
    }

    fun stopGeneration() {
        busy = false
        manager.stopGeneration()
    }

    suspend fun runSelfTestPrompt(timeoutMs: Long = 20_000L): String? =
        withTimeoutOrNull(timeoutMs) {
            when (val r = manager.respond(AssistantRequest("Reply with only: OK", "en-IN"))) {
                is com.bot.assistant.core.domain.AssistantResult.Message -> r.text
                else -> null
            }
        }
}

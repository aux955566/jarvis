package com.bot.assistant.core.ai

import com.bot.assistant.core.domain.AssistantResult

data class AssistantRequest(
    val text: String,
    val localeTag: String,
    val conversationContext: List<String> = emptyList()
)

sealed interface EngineStatus {
    data object Ready : EngineStatus
    data class ModelMissing(val explanation: String) : EngineStatus
    data class Disabled(val explanation: String) : EngineStatus
    data class Unavailable(val explanation: String) : EngineStatus
}

data class LocalModelConfig(
    val modelPath: String,
    val expectedSha256: String = "",
    val maxContextTokens: Int = 2048
)

/**
 * Offline/on-device assistant engine contract.
 * Implementations must never open network sockets or fall back to cloud AI.
 */
interface OfflineAssistantEngine {
    val providerName: String
    suspend fun initialize(config: LocalModelConfig? = null): EngineStatus
    fun isReady(): Boolean
    suspend fun respond(request: AssistantRequest): AssistantResult
    suspend fun close()
}

/**
 * Optional future cloud AI adapter contract (disabled by default; Phase 2+3 ships zero INTERNET permission).
 */
interface CloudAssistantEngine {
    val providerName: String
    val isConfigured: Boolean
    val isEnabledByUser: Boolean
    suspend fun respond(request: AssistantRequest): AssistantResult
}

class DisabledCloudAssistantEngine : CloudAssistantEngine {
    override val providerName: String = "Cloud Adapter (Disabled)"
    override val isConfigured: Boolean = false
    override val isEnabledByUser: Boolean = false

    override suspend fun respond(request: AssistantRequest): AssistantResult =
        AssistantResult.Refused(
            "Cloud AI is disabled. JARVIS runs offline-only with zero INTERNET permission."
        )
}

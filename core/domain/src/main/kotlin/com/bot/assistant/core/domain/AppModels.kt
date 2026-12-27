package com.bot.assistant.core.domain

import java.time.Instant

enum class AppLanguage(val tag: String, val displayLabel: String) {
    ENGLISH("en-IN", "English"),
    HINDI("hi-IN", "हिन्दी"),
    HINGLISH("hi-Latn-IN", "Hinglish")
}

enum class OperationMode(val displayLabel: String) {
    MANUAL("Manual"),
    AUTO("Auto")
}

enum class MessageSender { USER, ASSISTANT, SYSTEM }

enum class OutputMode(val displayLabel: String) {
    TEXT_ONLY("Text Only"),
    VOICE_ONLY("Voice Only"),
    TEXT_AND_VOICE("Text + Voice")
}

data class ConversationSummary(
    val id: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val messageCount: Int = 0
)

data class ChatMessage(
    val id: String,
    val sender: MessageSender,
    val text: String,
    val timestamp: Instant,
    val conversationId: String = DEFAULT_CONVERSATION_ID
) {
    companion object {
        const val DEFAULT_CONVERSATION_ID = "default"
    }
}

data class AuditEvent(
    val id: String,
    val proposalId: String?,
    val actionType: String,
    val outcome: String,
    val risk: RiskLevel?,
    val detail: String,
    val timestamp: Instant
)

data class ReminderItem(
    val id: String,
    val title: String,
    val dueNote: String,
    val createdAt: Instant,
    val isDone: Boolean = false
)

data class TimerItem(
    val id: String,
    val label: String,
    val durationSeconds: Long,
    val createdAt: Instant,
    val endsAt: Instant,
    val isCompleted: Boolean = false
)

data class NoteItem(
    val id: String,
    val content: String,
    val createdAt: Instant
)

data class InstalledAppInfo(
    val packageName: String,
    val label: String
)

data class BatteryStatus(
    val percentage: Int,
    val isCharging: Boolean,
    val chargingSource: String,
    val temperatureC: Float = -1f,
    val health: String = "Unknown"
)

data class DeviceResourceStatus(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val totalStorageGb: Float,
    val freeStorageGb: Float,
    val abi: String
)

enum class AssistantNetworkMode(val displayLabel: String) {
    OFFLINE("Offline"),
    HYBRID("Hybrid"),
    ONLINE("Online")
}

enum class OnlineAiProvider(val displayLabel: String, val defaultModel: String, val defaultBaseUrl: String) {
    GEMINI("Google Gemini", "gemini-2.5-flash", "https://generativelanguage.googleapis.com"),
    OPENAI_COMPATIBLE("OpenAI / Groq / Ollama", "gpt-4o-mini", "https://api.openai.com/v1")
}

data class UserSettings(
    val language: AppLanguage = AppLanguage.HINGLISH,
    val operationMode: OperationMode = OperationMode.MANUAL,
    val networkMode: AssistantNetworkMode = AssistantNetworkMode.OFFLINE,
    val outputMode: OutputMode = OutputMode.TEXT_AND_VOICE,
    val onlineProvider: OnlineAiProvider = OnlineAiProvider.GEMINI,
    val onlineApiKey: String = "",
    val onlineBaseUrl: String = OnlineAiProvider.GEMINI.defaultBaseUrl,
    val onlineModelName: String = OnlineAiProvider.GEMINI.defaultModel,
    val historyEnabled: Boolean = true,
    val ttsEnabled: Boolean = true,
    val selectedAndroidTtsVoiceName: String? = null,
    val preferSherpaTts: Boolean = true,
    val ttsSpeechRate: Float = 1.0f,
    val ttsVolume: Float = 1.0f,
    val reduceMotion: Boolean = false,
    val wakeWordEnabled: Boolean = false,
    val cloudAdapterEnabled: Boolean = false,
    val screenSecurityEnabled: Boolean = false,
    val lockScreenProtectionEnabled: Boolean = true,
    val llmContextTokens: Int = 2048,
    val llmTemperature: Float = 0.7f,
    val llmMaxTokens: Int = 256,
    val maxContextTurns: Int = 6,
    val savedGgufModelPath: String? = null,
    val savedWhisperModelPath: String? = null,
    val savedPiperTtsDir: String? = null,
    val optedInLowRiskActions: Set<String> = setOf(
        ActionType.SHOW_TIME.wireName,
        ActionType.SHOW_BATTERY.wireName,
        ActionType.SHOW_DEVICE_STATUS.wireName,
        ActionType.CALCULATE.wireName,
        ActionType.CONVERT_UNIT.wireName,
        ActionType.LIST_TIMERS.wireName,
        ActionType.LIST_REMINDERS.wireName,
        ActionType.LIST_NOTES.wireName,
        ActionType.LIST_APPS.wireName,
        ActionType.COPY_OR_TYPE_TEXT.wireName,
        ActionType.READ_CLIPBOARD.wireName
    )
)

package com.bot.assistant.core.domain

import kotlinx.coroutines.flow.Flow

interface HistoryRepository {
    fun observeMessages(): Flow<List<ChatMessage>>
    fun observeMessagesForConversation(conversationId: String): Flow<List<ChatMessage>>
    fun observeConversations(): Flow<List<ConversationSummary>>
    suspend fun createConversation(id: String, title: String)
    suspend fun renameConversation(id: String, title: String)
    suspend fun deleteConversation(id: String)
    suspend fun clearConversationMessages(conversationId: String)
    suspend fun addMessage(message: ChatMessage)
    suspend fun clearAllMessages()
}

interface AuditRepository {
    fun observeEvents(): Flow<List<AuditEvent>>
    suspend fun recordEvent(event: AuditEvent)
    suspend fun clearAllEvents()
}

interface TaskRepository {
    fun observeReminders(): Flow<List<ReminderItem>>
    fun observeTimers(): Flow<List<TimerItem>>
    fun observeNotes(): Flow<List<NoteItem>>
    suspend fun addReminder(item: ReminderItem)
    suspend fun toggleReminderDone(id: String, done: Boolean)
    suspend fun deleteReminder(id: String)
    suspend fun addTimer(item: TimerItem)
    suspend fun clearTimers()
    suspend fun addNote(item: NoteItem)
    suspend fun deleteNote(id: String)
    suspend fun clearAllTasks()
}

interface SettingsRepository {
    fun observeSettings(): Flow<UserSettings>
    suspend fun setLanguage(language: AppLanguage)
    suspend fun setOperationMode(mode: OperationMode)
    suspend fun setNetworkMode(mode: AssistantNetworkMode)
    suspend fun setOutputMode(mode: OutputMode)
    suspend fun setOnlineProvider(provider: OnlineAiProvider)
    suspend fun setOnlineApiKey(apiKey: String)
    suspend fun setOnlineBaseUrl(baseUrl: String)
    suspend fun setOnlineModelName(modelName: String)
    suspend fun setHistoryEnabled(enabled: Boolean)
    suspend fun setTtsEnabled(enabled: Boolean)
    suspend fun setSelectedAndroidTtsVoice(voiceName: String?)
    suspend fun setPreferSherpaTts(prefer: Boolean)
    suspend fun setTtsSpeechRate(rate: Float)
    suspend fun setTtsVolume(volume: Float)
    suspend fun setReduceMotion(enabled: Boolean)
    suspend fun setWakeWordEnabled(enabled: Boolean)
    suspend fun setScreenSecurityEnabled(enabled: Boolean)
    suspend fun setLockScreenProtectionEnabled(enabled: Boolean)
    suspend fun setLlmContextTokens(tokens: Int)
    suspend fun setLlmTemperature(temperature: Float)
    suspend fun setLlmMaxTokens(maxTokens: Int)
    suspend fun setMaxContextTurns(turns: Int)
    suspend fun setSavedGgufModelPath(path: String?)
    suspend fun setSavedWhisperModelPath(path: String?)
    suspend fun setSavedPiperTtsDir(path: String?)
    suspend fun setLowRiskOptIn(actionType: String, optedIn: Boolean)
}

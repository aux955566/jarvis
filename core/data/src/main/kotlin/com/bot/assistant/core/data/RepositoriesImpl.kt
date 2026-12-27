package com.bot.assistant.core.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bot.assistant.core.data.security.SecureVault
import com.bot.assistant.core.domain.ActionType
import com.bot.assistant.core.domain.AppLanguage
import com.bot.assistant.core.domain.AssistantNetworkMode
import com.bot.assistant.core.domain.AuditEvent
import com.bot.assistant.core.domain.AuditRepository
import com.bot.assistant.core.domain.ChatMessage
import com.bot.assistant.core.domain.ConversationSummary
import com.bot.assistant.core.domain.HistoryRepository
import com.bot.assistant.core.domain.MessageSender
import com.bot.assistant.core.domain.NoteItem
import com.bot.assistant.core.domain.OnlineAiProvider
import com.bot.assistant.core.domain.OperationMode
import com.bot.assistant.core.domain.OutputMode
import com.bot.assistant.core.domain.ReminderItem
import com.bot.assistant.core.domain.RiskLevel
import com.bot.assistant.core.domain.SettingsRepository
import com.bot.assistant.core.domain.TaskRepository
import com.bot.assistant.core.domain.TimerItem
import com.bot.assistant.core.domain.UserSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant

private val Context.botSettingsDataStore by preferencesDataStore(name = "bot_settings")

class LocalHistoryRepository(private val dao: BotDao) : HistoryRepository {
    override fun observeMessages(): Flow<List<ChatMessage>> =
        dao.observeMessages().map { list ->
            list.map {
                ChatMessage(
                    id = it.id,
                    sender = runCatching { MessageSender.valueOf(it.sender) }.getOrDefault(MessageSender.SYSTEM),
                    text = it.text,
                    timestamp = Instant.ofEpochMilli(it.timestampEpochMs),
                    conversationId = it.conversationId
                )
            }
        }

    override fun observeMessagesForConversation(conversationId: String): Flow<List<ChatMessage>> =
        dao.observeMessagesForConversation(conversationId).map { list ->
            list.map {
                ChatMessage(
                    id = it.id,
                    sender = runCatching { MessageSender.valueOf(it.sender) }.getOrDefault(MessageSender.SYSTEM),
                    text = it.text,
                    timestamp = Instant.ofEpochMilli(it.timestampEpochMs),
                    conversationId = it.conversationId
                )
            }
        }

    override fun observeConversations(): Flow<List<ConversationSummary>> =
        dao.observeConversations().map { list ->
            list.map {
                ConversationSummary(
                    id = it.id,
                    title = it.title,
                    createdAt = Instant.ofEpochMilli(it.createdAtEpochMs),
                    updatedAt = Instant.ofEpochMilli(it.updatedAtEpochMs),
                    messageCount = dao.countMessagesForConversation(it.id)
                )
            }
        }

    override suspend fun createConversation(id: String, title: String) {
        val now = System.currentTimeMillis()
        dao.insertConversation(ConversationEntity(id, title.ifBlank { "New Chat" }, now, now))
    }

    override suspend fun renameConversation(id: String, title: String) {
        val clean = title.trim().ifBlank { "Chat" }
        dao.renameConversation(id, clean, System.currentTimeMillis())
    }

    override suspend fun deleteConversation(id: String) {
        dao.deleteMessagesForConversation(id)
        dao.deleteConversation(id)
    }

    override suspend fun clearConversationMessages(conversationId: String) {
        dao.deleteMessagesForConversation(conversationId)
    }

    override suspend fun addMessage(message: ChatMessage) {
        val now = message.timestamp.toEpochMilli()
        dao.insertMessage(
            ChatMessageEntity(
                id = message.id,
                sender = message.sender.name,
                text = message.text,
                timestampEpochMs = now,
                conversationId = message.conversationId
            )
        )
        dao.touchConversation(message.conversationId, now)
    }

    override suspend fun clearAllMessages() {
        dao.deleteAllMessages()
    }
}

class LocalAuditRepository(private val dao: BotDao) : AuditRepository {
    override fun observeEvents(): Flow<List<AuditEvent>> =
        dao.observeAuditEvents().map { list ->
            list.map {
                AuditEvent(
                    id = it.id,
                    proposalId = it.proposalId,
                    actionType = it.actionType,
                    outcome = it.outcome,
                    risk = it.risk?.let { r -> runCatching { RiskLevel.valueOf(r) }.getOrNull() },
                    detail = it.detail,
                    timestamp = Instant.ofEpochMilli(it.timestampEpochMs)
                )
            }
        }

    override suspend fun recordEvent(event: AuditEvent) {
        dao.insertAuditEvent(
            AuditEventEntity(
                event.id, event.proposalId, event.actionType, event.outcome,
                event.risk?.name, event.detail, event.timestamp.toEpochMilli()
            )
        )
    }

    override suspend fun clearAllEvents() = dao.deleteAllAuditEvents()
}

class LocalTaskRepository(private val dao: BotDao) : TaskRepository {
    override fun observeReminders(): Flow<List<ReminderItem>> =
        dao.observeReminders().map { list ->
            list.map {
                ReminderItem(it.id, it.title, it.dueNote, Instant.ofEpochMilli(it.createdAtEpochMs), it.isDone)
            }
        }

    override fun observeTimers(): Flow<List<TimerItem>> =
        dao.observeTimers().map { list ->
            list.map {
                TimerItem(
                    it.id, it.label, it.durationSeconds,
                    Instant.ofEpochMilli(it.createdAtEpochMs),
                    Instant.ofEpochMilli(it.endsAtEpochMs),
                    it.isCompleted
                )
            }
        }

    override fun observeNotes(): Flow<List<NoteItem>> =
        dao.observeNotes().map { list ->
            list.map { NoteItem(it.id, it.content, Instant.ofEpochMilli(it.createdAtEpochMs)) }
        }

    override suspend fun addReminder(item: ReminderItem) {
        dao.insertReminder(ReminderEntity(item.id, item.title, item.dueNote, item.createdAt.toEpochMilli(), item.isDone))
    }

    override suspend fun toggleReminderDone(id: String, done: Boolean) = dao.updateReminderDone(id, done)

    override suspend fun deleteReminder(id: String) = dao.deleteReminder(id)

    override suspend fun addTimer(item: TimerItem) {
        dao.insertTimer(
            TimerEntity(
                item.id, item.label, item.durationSeconds,
                item.createdAt.toEpochMilli(), item.endsAt.toEpochMilli(), item.isCompleted
            )
        )
    }

    override suspend fun clearTimers() = dao.deleteAllTimers()

    override suspend fun addNote(item: NoteItem) {
        dao.insertNote(NoteEntity(item.id, item.content, item.createdAt.toEpochMilli()))
    }

    override suspend fun deleteNote(id: String) = dao.deleteNote(id)

    override suspend fun clearAllTasks() {
        dao.deleteAllReminders()
        dao.deleteAllTimers()
        dao.deleteAllNotes()
    }
}

class DataStoreSettingsRepository(private val context: Context) : SettingsRepository {
    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val OPERATION_MODE = stringPreferencesKey("operation_mode")
        val NETWORK_MODE = stringPreferencesKey("network_mode")
        val OUTPUT_MODE = stringPreferencesKey("output_mode")
        val ONLINE_PROVIDER = stringPreferencesKey("online_provider")
        val ONLINE_API_KEY = stringPreferencesKey("online_api_key")
        val ONLINE_BASE_URL = stringPreferencesKey("online_base_url")
        val ONLINE_MODEL_NAME = stringPreferencesKey("online_model_name")
        val HISTORY_ENABLED = booleanPreferencesKey("history_enabled")
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val SELECTED_ANDROID_VOICE = stringPreferencesKey("selected_android_tts_voice")
        val PREFER_SHERPA_TTS = booleanPreferencesKey("prefer_sherpa_tts")
        val TTS_SPEECH_RATE = floatPreferencesKey("tts_speech_rate")
        val TTS_VOLUME = floatPreferencesKey("tts_volume")
        val REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
        val WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val SCREEN_SECURITY_ENABLED = booleanPreferencesKey("screen_security_enabled")
        val LOCK_SCREEN_PROTECTION_ENABLED = booleanPreferencesKey("lock_screen_protection_enabled")
        val LLM_CONTEXT_TOKENS = intPreferencesKey("llm_context_tokens")
        val LLM_TEMPERATURE = floatPreferencesKey("llm_temperature")
        val LLM_MAX_TOKENS = intPreferencesKey("llm_max_tokens")
        val MAX_CONTEXT_TURNS = intPreferencesKey("max_context_turns")
        val SAVED_GGUF_PATH = stringPreferencesKey("saved_gguf_path")
        val SAVED_WHISPER_PATH = stringPreferencesKey("saved_whisper_path")
        val SAVED_PIPER_DIR = stringPreferencesKey("saved_piper_dir")
        val OPTED_IN_LOW_RISK = stringSetPreferencesKey("opted_in_low_risk")
    }

    private val defaultLowRisk = setOf(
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

    override fun observeSettings(): Flow<UserSettings> =
        context.botSettingsDataStore.data.map { prefs ->
            val lang = prefs[Keys.LANGUAGE]?.let {
                runCatching { AppLanguage.valueOf(it) }.getOrNull()
            } ?: AppLanguage.HINGLISH
            val mode = prefs[Keys.OPERATION_MODE]?.let {
                runCatching { OperationMode.valueOf(it) }.getOrNull()
            } ?: OperationMode.MANUAL
            val netMode = prefs[Keys.NETWORK_MODE]?.let {
                runCatching { AssistantNetworkMode.valueOf(it) }.getOrNull()
            } ?: AssistantNetworkMode.OFFLINE
            val outMode = prefs[Keys.OUTPUT_MODE]?.let {
                runCatching { OutputMode.valueOf(it) }.getOrNull()
            } ?: OutputMode.TEXT_AND_VOICE
            val provider = prefs[Keys.ONLINE_PROVIDER]?.let {
                runCatching { OnlineAiProvider.valueOf(it) }.getOrNull()
            } ?: OnlineAiProvider.GEMINI
            UserSettings(
                language = lang,
                operationMode = mode,
                networkMode = netMode,
                outputMode = outMode,
                onlineProvider = provider,
                onlineApiKey = SecureVault.decrypt(prefs[Keys.ONLINE_API_KEY].orEmpty()),
                onlineBaseUrl = prefs[Keys.ONLINE_BASE_URL]?.ifBlank { provider.defaultBaseUrl } ?: provider.defaultBaseUrl,
                onlineModelName = prefs[Keys.ONLINE_MODEL_NAME]?.ifBlank { provider.defaultModel } ?: provider.defaultModel,
                historyEnabled = prefs[Keys.HISTORY_ENABLED] ?: true,
                ttsEnabled = prefs[Keys.TTS_ENABLED] ?: true,
                selectedAndroidTtsVoiceName = prefs[Keys.SELECTED_ANDROID_VOICE]?.ifBlank { null },
                preferSherpaTts = prefs[Keys.PREFER_SHERPA_TTS] ?: true,
                ttsSpeechRate = prefs[Keys.TTS_SPEECH_RATE] ?: 1.0f,
                ttsVolume = prefs[Keys.TTS_VOLUME] ?: 1.0f,
                reduceMotion = prefs[Keys.REDUCE_MOTION] ?: false,
                wakeWordEnabled = prefs[Keys.WAKE_WORD_ENABLED] ?: false,
                cloudAdapterEnabled = netMode != AssistantNetworkMode.OFFLINE,
                screenSecurityEnabled = prefs[Keys.SCREEN_SECURITY_ENABLED] ?: false,
                lockScreenProtectionEnabled = prefs[Keys.LOCK_SCREEN_PROTECTION_ENABLED] ?: true,
                llmContextTokens = prefs[Keys.LLM_CONTEXT_TOKENS] ?: 2048,
                llmTemperature = prefs[Keys.LLM_TEMPERATURE] ?: 0.7f,
                llmMaxTokens = prefs[Keys.LLM_MAX_TOKENS] ?: 256,
                maxContextTurns = prefs[Keys.MAX_CONTEXT_TURNS] ?: 6,
                savedGgufModelPath = prefs[Keys.SAVED_GGUF_PATH]?.ifBlank { null },
                savedWhisperModelPath = prefs[Keys.SAVED_WHISPER_PATH]?.ifBlank { null },
                savedPiperTtsDir = prefs[Keys.SAVED_PIPER_DIR]?.ifBlank { null },
                optedInLowRiskActions = prefs[Keys.OPTED_IN_LOW_RISK] ?: defaultLowRisk
            )
        }

    override suspend fun setLanguage(language: AppLanguage) {
        context.botSettingsDataStore.edit { it[Keys.LANGUAGE] = language.name }
    }

    override suspend fun setOperationMode(mode: OperationMode) {
        context.botSettingsDataStore.edit { it[Keys.OPERATION_MODE] = mode.name }
    }

    override suspend fun setNetworkMode(mode: AssistantNetworkMode) {
        context.botSettingsDataStore.edit { it[Keys.NETWORK_MODE] = mode.name }
    }

    override suspend fun setOutputMode(mode: OutputMode) {
        context.botSettingsDataStore.edit { it[Keys.OUTPUT_MODE] = mode.name }
    }

    override suspend fun setOnlineProvider(provider: OnlineAiProvider) {
        context.botSettingsDataStore.edit {
            it[Keys.ONLINE_PROVIDER] = provider.name
            it[Keys.ONLINE_BASE_URL] = provider.defaultBaseUrl
            it[Keys.ONLINE_MODEL_NAME] = provider.defaultModel
        }
    }

    override suspend fun setOnlineApiKey(apiKey: String) {
        val cleaned = apiKey.trim()
        val encrypted = if (cleaned.isEmpty()) "" else SecureVault.encrypt(cleaned)
        context.botSettingsDataStore.edit { it[Keys.ONLINE_API_KEY] = encrypted }
    }

    override suspend fun setOnlineBaseUrl(baseUrl: String) {
        context.botSettingsDataStore.edit { it[Keys.ONLINE_BASE_URL] = baseUrl.trim() }
    }

    override suspend fun setOnlineModelName(modelName: String) {
        context.botSettingsDataStore.edit { it[Keys.ONLINE_MODEL_NAME] = modelName.trim() }
    }

    override suspend fun setHistoryEnabled(enabled: Boolean) {
        context.botSettingsDataStore.edit { it[Keys.HISTORY_ENABLED] = enabled }
    }

    override suspend fun setTtsEnabled(enabled: Boolean) {
        context.botSettingsDataStore.edit { it[Keys.TTS_ENABLED] = enabled }
    }

    override suspend fun setSelectedAndroidTtsVoice(voiceName: String?) {
        context.botSettingsDataStore.edit { it[Keys.SELECTED_ANDROID_VOICE] = voiceName.orEmpty() }
    }

    override suspend fun setPreferSherpaTts(prefer: Boolean) {
        context.botSettingsDataStore.edit { it[Keys.PREFER_SHERPA_TTS] = prefer }
    }

    override suspend fun setTtsSpeechRate(rate: Float) {
        context.botSettingsDataStore.edit { it[Keys.TTS_SPEECH_RATE] = rate.coerceIn(0.6f, 1.5f) }
    }

    override suspend fun setTtsVolume(volume: Float) {
        context.botSettingsDataStore.edit { it[Keys.TTS_VOLUME] = volume.coerceIn(0.0f, 1.0f) }
    }

    override suspend fun setReduceMotion(enabled: Boolean) {
        context.botSettingsDataStore.edit { it[Keys.REDUCE_MOTION] = enabled }
    }

    override suspend fun setWakeWordEnabled(enabled: Boolean) {
        context.botSettingsDataStore.edit { it[Keys.WAKE_WORD_ENABLED] = enabled }
    }

    override suspend fun setScreenSecurityEnabled(enabled: Boolean) {
        context.botSettingsDataStore.edit { it[Keys.SCREEN_SECURITY_ENABLED] = enabled }
    }

    override suspend fun setLockScreenProtectionEnabled(enabled: Boolean) {
        context.botSettingsDataStore.edit { it[Keys.LOCK_SCREEN_PROTECTION_ENABLED] = enabled }
    }

    override suspend fun setLlmContextTokens(tokens: Int) {
        context.botSettingsDataStore.edit { it[Keys.LLM_CONTEXT_TOKENS] = tokens }
    }

    override suspend fun setLlmTemperature(temperature: Float) {
        context.botSettingsDataStore.edit { it[Keys.LLM_TEMPERATURE] = temperature.coerceIn(0.0f, 1.5f) }
    }

    override suspend fun setLlmMaxTokens(maxTokens: Int) {
        context.botSettingsDataStore.edit { it[Keys.LLM_MAX_TOKENS] = maxTokens.coerceIn(64, 1024) }
    }

    override suspend fun setMaxContextTurns(turns: Int) {
        context.botSettingsDataStore.edit { it[Keys.MAX_CONTEXT_TURNS] = turns.coerceIn(0, 16) }
    }

    override suspend fun setSavedGgufModelPath(path: String?) {
        context.botSettingsDataStore.edit { it[Keys.SAVED_GGUF_PATH] = path.orEmpty() }
    }

    override suspend fun setSavedWhisperModelPath(path: String?) {
        context.botSettingsDataStore.edit { it[Keys.SAVED_WHISPER_PATH] = path.orEmpty() }
    }

    override suspend fun setSavedPiperTtsDir(path: String?) {
        context.botSettingsDataStore.edit { it[Keys.SAVED_PIPER_DIR] = path.orEmpty() }
    }

    override suspend fun setLowRiskOptIn(actionType: String, optedIn: Boolean) {
        context.botSettingsDataStore.edit { prefs ->
            val current = (prefs[Keys.OPTED_IN_LOW_RISK] ?: defaultLowRisk).toMutableSet()
            if (optedIn) current.add(actionType.lowercase()) else current.remove(actionType.lowercase())
            prefs[Keys.OPTED_IN_LOW_RISK] = current
        }
    }
}

package com.bot.assistant

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Context
import com.bot.assistant.core.ai.CloudAssistantEngine
import com.bot.assistant.core.ai.DisabledCloudAssistantEngine
import com.bot.assistant.core.ai.LocalLLMManager
import com.bot.assistant.core.ai.OfflineAssistantEngine
import com.bot.assistant.core.ai.OnlineAiEngine
import com.bot.assistant.core.ai.RuleBasedAssistantEngine
import com.bot.assistant.core.common.Clock
import com.bot.assistant.core.common.IdGenerator
import com.bot.assistant.core.common.SystemClock
import com.bot.assistant.core.common.UuidGenerator
import com.bot.assistant.core.data.BotDatabase
import com.bot.assistant.core.data.DataStoreSettingsRepository
import com.bot.assistant.core.data.LocalAuditRepository
import com.bot.assistant.core.data.LocalHistoryRepository
import com.bot.assistant.core.data.LocalTaskRepository
import com.bot.assistant.core.domain.AuditRepository
import com.bot.assistant.core.domain.ConversationManager
import com.bot.assistant.core.domain.HistoryRepository
import com.bot.assistant.core.domain.SettingsRepository
import com.bot.assistant.core.domain.TaskRepository
import com.bot.assistant.core.voice.AudioCaptureManager
import com.bot.assistant.core.voice.SherpaOnnxWakeWordEngine
import com.bot.assistant.core.voice.SpeechRecognitionManager
import com.bot.assistant.core.voice.TextToSpeechManager
import com.bot.assistant.core.voice.VoiceForegroundService
import com.bot.assistant.platform.android.AndroidActionBoundary
import com.bot.assistant.platform.android.AndroidPlatformExecutor

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    private val database: BotDatabase = BotDatabase.build(appContext)
    private val dao = database.botDao()

    val clock: Clock = SystemClock
    val idGenerator: IdGenerator = UuidGenerator

    val historyRepository: HistoryRepository = LocalHistoryRepository(dao)
    val auditRepository: AuditRepository = LocalAuditRepository(dao)
    val taskRepository: TaskRepository = LocalTaskRepository(dao)
    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(appContext)

    val actionBoundary: AndroidActionBoundary = AndroidPlatformExecutor(appContext)
    val assistantEngine: OfflineAssistantEngine = RuleBasedAssistantEngine(
        clock = clock,
        idGenerator = idGenerator,
        installedAppsProvider = { actionBoundary.listLaunchableApps() }
    )
    val localLLMManager: LocalLLMManager = LocalLLMManager()
    val localLLMService: com.bot.assistant.core.ai.LocalLLMService = com.bot.assistant.core.ai.LocalLLMService(localLLMManager)
    val onlineAiEngine: OnlineAiEngine = OnlineAiEngine()
    val cloudAssistantEngine: CloudAssistantEngine = DisabledCloudAssistantEngine()

    val permissionService: PermissionService = PermissionService(appContext)
    val audioCaptureManager: AudioCaptureManager = AudioCaptureManager(appContext)
    val wakeWordManager: SherpaOnnxWakeWordEngine = SherpaOnnxWakeWordEngine(
        context = appContext,
        audioCaptureManager = audioCaptureManager
    )
    val speechRecognitionManager: SpeechRecognitionManager = SpeechRecognitionManager(
        context = appContext,
        audioCaptureManager = audioCaptureManager
    )
    val textToSpeechManager: TextToSpeechManager = TextToSpeechManager(appContext)
    val conversationManager: ConversationManager = ConversationManager()

    init {
        VoiceForegroundService.activeWakeWordManager = wakeWordManager
    }

    fun isDeviceLocked(): Boolean {
        val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return km?.isKeyguardLocked == true
    }

    fun getDeviceTotalRamMb(): Long {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return 0L
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem / (1024L * 1024L)
    }
}

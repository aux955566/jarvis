package com.bot.assistant

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.bot.assistant.core.domain.OperationMode
import com.bot.assistant.feature.assistant.AssistantScreen
import com.bot.assistant.feature.history.HistoryScreen
import com.bot.assistant.feature.hud.BotHudPalette
import com.bot.assistant.feature.settings.SettingsScreen
import com.bot.assistant.feature.settings.VoiceDiagnosticsUi

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as BotApplication).container
        setContent { BotAppRoot(container = container) }
    }
}

private val BotDarkScheme = darkColorScheme(
    primary = BotHudPalette.CyanAccent,
    onPrimary = BotHudPalette.Background,
    secondary = BotHudPalette.CyanSoft,
    background = BotHudPalette.Background,
    surface = BotHudPalette.Surface,
    onBackground = BotHudPalette.TextPrimary,
    onSurface = BotHudPalette.TextPrimary,
    error = BotHudPalette.Crimson,
    outline = BotHudPalette.Outline
)

private enum class BotRoute(val route: String, val label: String) {
    ASSISTANT("assistant", "JARVIS"),
    HISTORY("history", "History"),
    SETTINGS("settings", "Models & TTS")
}

@Composable
fun BotAppRoot(container: AppContainer) {
    val vm: BotViewModel = viewModel(factory = BotViewModel.Factory(container))
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: BotRoute.ASSISTANT.route

    var lastRequestedPerm by remember { mutableStateOf("") }

    // Recheck permissions automatically whenever user returns from System Settings.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.refreshPermissions(activity)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val appName = stringResource(R.string.app_name)
    val assistantState by vm.assistantState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()

    LaunchedEffect(settings.screenSecurityEnabled, activity) {
        val window = activity?.window ?: return@LaunchedEffect
        if (settings.screenSecurityEnabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
    val messages by vm.messages.collectAsStateWithLifecycle()
    val auditEvents by vm.auditEvents.collectAsStateWithLifecycle()
    val reminders by vm.reminders.collectAsStateWithLifecycle()
    val timers by vm.timers.collectAsStateWithLifecycle()
    val notes by vm.notes.collectAsStateWithLifecycle()
    val llmSummary by vm.llmSummary.collectAsStateWithLifecycle()
    val whisperSummary by vm.whisperSummary.collectAsStateWithLifecycle()
    val androidVoices by vm.androidOfflineVoices.collectAsStateWithLifecycle()
    val ttsStatus by vm.ttsStatusText.collectAsStateWithLifecycle()
    val sherpaTtsLabel by vm.sherpaTtsLabel.collectAsStateWithLifecycle()
    val sttStatus by vm.sttStatusText.collectAsStateWithLifecycle()
    val wakeWordStatus by vm.wakeWordStatusText.collectAsStateWithLifecycle()
    val ramWarning by vm.ramWarningText.collectAsStateWithLifecycle()
    val ramStatus by vm.ramStatusText.collectAsStateWithLifecycle()
    val fgRunning by vm.foregroundServiceRunning.collectAsStateWithLifecycle()
    val micGranted by vm.micPermissionGranted.collectAsStateWithLifecycle()
    val permissions by vm.permissions.collectAsStateWithLifecycle()
    val voiceDiag by vm.voiceDiagnostics.collectAsStateWithLifecycle()
    val internetAvailable by vm.internetAvailable.collectAsStateWithLifecycle()
    val selfTestResults by vm.selfTestResults.collectAsStateWithLifecycle()
    val selfTestBusy by vm.selfTestBusy.collectAsStateWithLifecycle()
    val hfDownloadState by vm.hfDownloadState.collectAsStateWithLifecycle()

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        vm.markPermissionRequested(Manifest.permission.RECORD_AUDIO, activity)
        vm.onMicPermissionResult(granted)
    }

    val singlePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (lastRequestedPerm.isNotBlank()) {
            vm.markPermissionRequested(lastRequestedPerm, activity)
        } else {
            vm.refreshPermissions(activity)
        }
    }

    val wakeWordPermissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        grants.keys.forEach { vm.markPermissionRequested(it, activity) }
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        vm.refreshDiagnostics()
        if (micOk) vm.toggleWakeWordService(true)
    }

    val ggufPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) vm.importGgufFromUri(uri) }

    val whisperPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) vm.importWhisperFromUri(uri) }

    val customTtsFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri -> if (treeUri != null) vm.importCustomTtsFromTreeUri(treeUri) }

    MaterialTheme(colorScheme = BotDarkScheme) {
        Scaffold(
            containerColor = BotHudPalette.Background,
            bottomBar = {
                NavigationBar(containerColor = BotHudPalette.Surface, contentColor = BotHudPalette.TextPrimary) {
                    BotRoute.entries.forEach { dest ->
                        val icon = when (dest) {
                            BotRoute.ASSISTANT -> Icons.Outlined.AutoAwesome
                            BotRoute.HISTORY -> Icons.Outlined.History
                            BotRoute.SETTINGS -> Icons.Outlined.Settings
                        }
                        NavigationBarItem(
                            selected = currentRoute == dest.route,
                            onClick = {
                                if (currentRoute != dest.route) {
                                    navController.navigate(dest.route) {
                                        popUpTo(BotRoute.ASSISTANT.route) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = { Icon(icon, contentDescription = dest.label) },
                            label = { Text(dest.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = BotHudPalette.CyanAccent,
                                selectedTextColor = BotHudPalette.CyanAccent,
                                unselectedIconColor = BotHudPalette.TextMuted,
                                unselectedTextColor = BotHudPalette.TextMuted,
                                indicatorColor = BotHudPalette.CyanSoft.copy(alpha = 0.25f)
                            )
                        )
                    }
                }
            }
        ) { innerPadding ->
            NavHost(navController = navController, startDestination = BotRoute.ASSISTANT.route, modifier = Modifier.padding(innerPadding)) {
                composable(BotRoute.ASSISTANT.route) {
                    AssistantScreen(
                        state = assistantState.copy(appName = appName),
                        onInputChange = vm::onInputChange,
                        onSend = { vm.submitCommand() },
                        onQuickCommand = { vm.submitCommand(it) },
                        onApprove = vm::approveProposal,
                        onCancelProposal = vm::cancelProposal,
                        onMicTapped = {
                            val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            if (hasMic) vm.onMicButtonPressed() else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onStopListening = vm::stopListening,
                        onSpeakLastReply = vm::speakLastReply,
                        onStopSpeaking = vm::stopSpeaking,
                        onPauseResumeSpeech = vm::pauseResumeSpeech,
                        onOperationModeSelected = { mode ->
                            vm.setOperationMode(mode)
                            if (mode == OperationMode.AUTO) {
                                val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (!hasMic) {
                                    val perms = buildList {
                                        add(Manifest.permission.RECORD_AUDIO)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    wakeWordPermissionsLauncher.launch(perms.toTypedArray())
                                }
                            }
                        },
                        onNetworkModeSelected = vm::setNetworkMode,
                        onOutputModeSelected = vm::setOutputMode,
                        onNewConversation = vm::createNewConversation,
                        onSelectConversation = vm::selectConversation,
                        onRenameConversation = vm::renameConversation,
                        onDeleteConversation = vm::deleteConversation,
                        onClearConversation = vm::clearActiveConversation,
                        onOpenVoiceModal = {
                            vm.openVoiceModal()
                            val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            if (!hasMic) micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onCloseVoiceModal = vm::closeVoiceModal,
                        onRunSelfCheckClick = {
                            vm.runAllSelfTests()
                            navController.navigate(BotRoute.SETTINGS.route) {
                                popUpTo(BotRoute.ASSISTANT.route) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    )
                }
                composable(BotRoute.HISTORY.route) {
                    HistoryScreen(
                        messages = messages,
                        auditEvents = auditEvents,
                        reminders = reminders,
                        timers = timers,
                        notes = notes,
                        onToggleReminder = vm::toggleReminder,
                        onDeleteNote = vm::deleteNote,
                        onClearAllHistory = vm::clearAllHistory
                    )
                }
                composable(BotRoute.SETTINGS.route) {
                    SettingsScreen(
                        settings = settings,
                        llmSummary = llmSummary,
                        whisperSummary = whisperSummary,
                        sherpaTtsLabel = sherpaTtsLabel,
                        androidOfflineVoices = androidVoices,
                        ttsStatusText = ttsStatus,
                        sttStatusText = sttStatus,
                        wakeWordStatusText = wakeWordStatus,
                        ramWarningText = ramWarning,
                        ramStatusText = ramStatus,
                        foregroundServiceRunning = fgRunning,
                        micPermissionGranted = micGranted,
                        internetAvailable = internetAvailable,
                        selfTestResults = selfTestResults,
                        selfTestBusy = selfTestBusy,
                        hfPresets = vm.hfPresets,
                        hfDownloadState = hfDownloadState,
                        permissions = permissions,
                        voiceDiagnostics = VoiceDiagnosticsUi(
                            micStatus = voiceDiag.micStatus,
                            micPermission = voiceDiag.micPermission,
                            whisperStatus = voiceDiag.whisperStatus,
                            whisperInferenceStatus = voiceDiag.whisperInferenceStatus,
                            whisperLatencyMs = voiceDiag.whisperLatencyMs,
                            detectedLanguage = voiceDiag.detectedLanguage,
                            lastRawTranscript = voiceDiag.lastRawTranscript,
                            lastCleanedTranscript = voiceDiag.lastCleanedTranscript,
                            qwenStatus = voiceDiag.qwenStatus,
                            qwenLatencyMs = voiceDiag.qwenLatencyMs,
                            ttsStatus = voiceDiag.ttsStatus,
                            ttsLatencyMs = voiceDiag.ttsLatencyMs,
                            inputDevice = voiceDiag.inputDevice,
                            outputDevice = voiceDiag.outputDevice,
                            lastErrorOrRecovery = voiceDiag.lastErrorOrRecovery,
                            pipelineLog = voiceDiag.pipelineLog
                        ),
                        onLanguageSelected = vm::setLanguage,
                        onOperationModeSelected = { mode ->
                            vm.setOperationMode(mode)
                            if (mode == OperationMode.AUTO) {
                                val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (!hasMic) {
                                    val perms = buildList {
                                        add(Manifest.permission.RECORD_AUDIO)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    wakeWordPermissionsLauncher.launch(perms.toTypedArray())
                                }
                            }
                        },
                        onNetworkModeSelected = vm::setNetworkMode,
                        onOutputModeSelected = vm::setOutputMode,
                        onOnlineProviderSelected = vm::setOnlineProvider,
                        onSaveOnlineConfig = vm::saveOnlineConfig,
                        onRunAllSelfTests = vm::runAllSelfTests,
                        onDownloadHfPreset = vm::downloadHfPreset,
                        onDownloadHfCustomUrl = vm::downloadHfCustomUrl,
                        onCancelHfDownload = vm::cancelHfDownload,
                        onImportGgufClick = { ggufPickerLauncher.launch(arrayOf("*/*")) },
                        onToggleLoadGguf = vm::toggleLoadGguf,
                        onRemoveGguf = vm::removeGguf,
                        onRescanModels = vm::rescanStoredModels,
                        onContextTokensSelected = vm::setLlmContextTokens,
                        onTemperatureChange = vm::setLlmTemperature,
                        onMaxTokensSelected = vm::setLlmMaxTokens,
                        onContextTurnsSelected = vm::setMaxContextTurns,
                        onImportWhisperClick = { whisperPickerLauncher.launch(arrayOf("*/*")) },
                        onDownloadWhisperPreset = vm::downloadWhisperPreset,
                        onCancelWhisperDownload = vm::cancelWhisperDownload,
                        onUnloadWhisper = vm::unloadWhisper,
                        onRemoveWhisper = vm::removeWhisper,
                        onPreferSherpaTtsToggle = vm::setPreferSherpaTts,
                        onImportCustomTtsFolder = { customTtsFolderLauncher.launch(null) },
                        onResetBundledTts = vm::resetToBundledTts,
                        onUnloadTts = vm::unloadTts,
                        onAndroidVoiceSelected = vm::setSelectedAndroidVoice,
                        onSpeechRateChange = vm::setSpeechRate,
                        onTtsVolumeChange = vm::setTtsVolume,
                        onTestTtsClick = vm::testTtsVoice,
                        onOpenInstallTtsData = vm::openInstallTtsData,
                        onCheckTts = vm::checkLocalTts,
                        onTtsToggle = vm::setTtsEnabled,
                        onWakeWordToggle = { enable ->
                            if (!enable) vm.toggleWakeWordService(false)
                            else {
                                val perms = buildList {
                                    add(Manifest.permission.RECORD_AUDIO)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                wakeWordPermissionsLauncher.launch(perms.toTypedArray())
                            }
                        },
                        onRequestPermission = { perm ->
                            lastRequestedPerm = perm
                            singlePermissionLauncher.launch(perm)
                        },
                        onOpenAppSettings = vm::openAppSettings,
                        onOpenBatterySettings = vm::openBatterySettings,
                        onHistoryToggle = vm::setHistoryEnabled,
                        onScreenSecurityToggle = vm::setScreenSecurityEnabled,
                        onLockScreenProtectionToggle = vm::setLockScreenProtectionEnabled,
                        onReduceMotionToggle = vm::setReduceMotion,
                        onRefreshDiagnostics = vm::refreshDiagnostics
                    )
                }
            }
        }
    }
}

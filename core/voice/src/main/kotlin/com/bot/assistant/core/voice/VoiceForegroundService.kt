package com.bot.assistant.core.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Android 14+ (targetSdk 35) compliant foreground microphone service.
 * - NEVER started automatically at app launch or boot.
 * - Started only when user explicitly enables optional Wake-Word standby and grants RECORD_AUDIO.
 * - Displays persistent notification with immediate "Stop Listening" action.
 */
class VoiceForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_LISTENING) {
            stopAndNotify()
            return START_NOT_STICKY
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            _isServiceRunning.value = false
            _statusNote.value = "Stopped: RECORD_AUDIO permission missing."
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification(
            contentText = "Offline microphone active • Tap Stop Listening anytime."
        )

        val startedFg = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.getOrElse { err ->
            _statusNote.value = "Foreground mic service blocked by Android: ${err.message}"
            false
        }

        if (!startedFg) {
            _isServiceRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        _isServiceRunning.value = true
        _statusNote.value = "Listening service active (offline only)."

        startWakeWordLoop()
        return START_NOT_STICKY
    }

    private fun startWakeWordLoop() {
        val manager = activeWakeWordManager ?: return
        serviceScope.launch {
            val ok = manager.start {
                onWakeWordCallback?.invoke()
            }
            if (!ok) {
                _statusNote.value = manager.availabilityDetail()
            }
        }
    }

    override fun onDestroy() {
        serviceScope.launch {
            activeWakeWordManager?.stop()
        }
        _isServiceRunning.value = false
        super.onDestroy()
    }

    private fun stopAndNotify() {
        serviceScope.launch {
            activeWakeWordManager?.stop()
        }
        _isServiceRunning.value = false
        _statusNote.value = "Listening band kar di hai."
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "JARVIS Microphone Listening",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent status while JARVIS offline microphone listening is active."
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val stopIntent = Intent(this, VoiceForegroundService::class.java).apply {
            action = ACTION_STOP_LISTENING
        }
        val stopPending = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS — Offline Voice")
            .setContentText(contentText)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                android.R.drawable.ic_media_pause,
                "Stop Listening",
                stopPending
            )
            .build()
    }

    companion object {
        const val CHANNEL_ID = "jarvis_voice_channel"
        const val NOTIFICATION_ID = 4102
        const val ACTION_START_LISTENING = "com.bot.assistant.action.START_LISTENING"
        const val ACTION_STOP_LISTENING = "com.bot.assistant.action.STOP_LISTENING"

        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        private val _statusNote = MutableStateFlow("Service OFF")
        val statusNote: StateFlow<String> = _statusNote.asStateFlow()

        @Volatile
        var activeWakeWordManager: SherpaOnnxWakeWordEngine? = null

        @Volatile
        var onWakeWordCallback: (() -> Unit)? = null

        fun start(context: Context) {
            val intent = Intent(context, VoiceForegroundService::class.java).apply {
                action = ACTION_START_LISTENING
            }
            ContextCompat.startForegroundService(context, intent)
        }

        /**
         * Safely stops the foreground service without calling startService() from background
         * (which throws IllegalStateException on Android 8+ when backgrounded).
         */
        fun stop(context: Context) {
            _isServiceRunning.value = false
            _statusNote.value = "Listening band kar di hai."
            runCatching {
                context.stopService(Intent(context, VoiceForegroundService::class.java))
            }
        }

        /**
         * Resumes wake-word microphone standby after a speech recognition turn finishes,
         * provided the foreground service is still enabled.
         */
        suspend fun resumeWakeWordIfRunning() {
            if (!_isServiceRunning.value) return
            val manager = activeWakeWordManager ?: return
            val ok = manager.start {
                onWakeWordCallback?.invoke()
            }
            if (ok) {
                _statusNote.value = "Listening service active (offline only)."
            }
        }
    }
}

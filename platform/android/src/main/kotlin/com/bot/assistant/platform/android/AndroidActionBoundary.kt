package com.bot.assistant.platform.android

import android.Manifest
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.bot.assistant.core.domain.BatteryStatus
import com.bot.assistant.core.domain.DeviceResourceStatus
import com.bot.assistant.core.domain.InstalledAppInfo
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

sealed interface ActionExecution {
    data class Succeeded(val detail: String) : ActionExecution
    data class Rejected(val reason: String) : ActionExecution
    data class Failed(val reason: String) : ActionExecution
}

interface AndroidActionBoundary {
    fun listLaunchableApps(): List<InstalledAppInfo>
    fun getBatteryStatus(): BatteryStatus
    fun getDeviceResources(): DeviceResourceStatus
    fun getFormattedLocalDateTime(): String
    fun isInternetAvailable(): Boolean
    suspend fun copyTextToClipboard(text: String): ActionExecution
    suspend fun readClipboardText(): ActionExecution
    suspend fun openCamera(): ActionExecution
    suspend fun createCalendarEvent(title: String): ActionExecution
    suspend fun openWebSearch(query: String): ActionExecution
    suspend fun openYouTubeSearch(query: String): ActionExecution
    suspend fun openMapsSearch(query: String): ActionExecution
    suspend fun openUrl(url: String): ActionExecution
    suspend fun openEmailDraft(recipient: String, subject: String, body: String): ActionExecution
    suspend fun toggleFlashlight(enabled: Boolean): ActionExecution
    suspend fun adjustVolume(direction: String): ActionExecution
    suspend fun controlMedia(command: String): ActionExecution
    suspend fun setAlarm(hour: Int, minute: Int, label: String): ActionExecution
    suspend fun openUserSelectedApp(packageName: String): ActionExecution
    suspend fun openSettingsPanel(panelKey: String): ActionExecution
    suspend fun shareText(text: String): ActionExecution
    suspend fun openDialer(phoneNumber: String): ActionExecution
    suspend fun placeCallOrDial(phoneNumber: String): ActionExecution
    suspend fun openSmsComposer(recipient: String, message: String): ActionExecution
    suspend fun openWhatsAppDraft(recipient: String, message: String): ActionExecution
}

class AndroidPlatformExecutor(private val context: Context) : AndroidActionBoundary {

    override fun listLaunchableApps(): List<InstalledAppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0).mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == context.packageName) return@mapNotNull null
            val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isEmpty()) null else InstalledAppInfo(pkg, label)
        }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
    }

    override fun getBatteryStatus(): BatteryStatus {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val source = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            else -> if (isCharging) "Charging" else "Battery"
        }
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val tempC = if (tempTenths > 0) tempTenths / 10f else -1f
        val healthCode = intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1
        val health = when (healthCode) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
            else -> "Unknown"
        }
        return BatteryStatus(pct, isCharging, source, tempC, health)
    }

    override fun getDeviceResources(): DeviceResourceStatus {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val stat = StatFs(Environment.getDataDirectory().path)
        val gb = 1024.0 * 1024.0 * 1024.0
        return DeviceResourceStatus(
            totalRamMb = mi.totalMem / (1024L * 1024L),
            availableRamMb = mi.availMem / (1024L * 1024L),
            totalStorageGb = (stat.totalBytes / gb).toFloat(),
            freeStorageGb = (stat.availableBytes / gb).toFloat(),
            abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        )
    }

    override fun getFormattedLocalDateTime(): String =
        ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEEE, dd MMM yyyy • hh:mm a z"))

    override fun isInternetAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    override suspend fun copyTextToClipboard(text: String): ActionExecution {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return ActionExecution.Failed("ClipboardManager unavailable.")
        cm.setPrimaryClip(ClipData.newPlainText("JARVIS Text", text))
        return ActionExecution.Succeeded("Text clipboard mein copy kar diya hai — kahin bhi paste kar sakte hain:\n\"$text\"")
    }

    override suspend fun readClipboardText(): ActionExecution {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return ActionExecution.Failed("ClipboardManager unavailable.")
        val clip = cm.primaryClip
        val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(context)?.toString().orEmpty() else ""
        return if (text.isNotBlank()) ActionExecution.Succeeded("Clipboard text:\n\"$text\"")
        else ActionExecution.Succeeded("Clipboard abhi khali hai.")
    }

    override suspend fun openCamera(): ActionExecution =
        startIntentSafely(
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            "Camera open kar diya hai."
        )

    override suspend fun createCalendarEvent(title: String): ActionExecution {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startIntentSafely(intent, "Calendar event draft open kar diya hai: '$title'.")
    }

    override suspend fun openWebSearch(query: String): ActionExecution {
        val url = "https://www.google.com/search?q=${Uri.encode(query)}"
        return startIntentSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Google search open kiya: '$query'.")
    }

    override suspend fun openYouTubeSearch(query: String): ActionExecution {
        val url = "https://www.youtube.com/results?search_query=${Uri.encode(query)}"
        return startIntentSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "YouTube pe '$query' search kiya.")
    }

    override suspend fun openMapsSearch(query: String): ActionExecution {
        val uri = Uri.parse("geo:0,0?q=${Uri.encode(query)}")
        return startIntentSafely(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Maps mein '$query' open kiya.")
    }

    override suspend fun openUrl(url: String): ActionExecution {
        val clean = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        return startIntentSafely(Intent(Intent.ACTION_VIEW, Uri.parse(clean)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Opened $clean.")
    }

    override suspend fun openEmailDraft(recipient: String, subject: String, body: String): ActionExecution {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(recipient)}")).apply {
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startIntentSafely(intent, "Email draft open kar diya hai for '$recipient'.")
    }

    override suspend fun toggleFlashlight(enabled: Boolean): ActionExecution {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return ActionExecution.Failed("CameraManager unavailable.")
        return try {
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return ActionExecution.Failed("No flashlight hardware detected.")
            cm.setTorchMode(cameraId, enabled)
            ActionExecution.Succeeded(if (enabled) "Flashlight ON kar di hai." else "Flashlight OFF kar di hai.")
        } catch (e: Exception) {
            ActionExecution.Failed(e.message ?: "Unable to toggle flashlight.")
        }
    }

    override suspend fun adjustVolume(direction: String): ActionExecution {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionExecution.Failed("AudioManager unavailable.")
        return try {
            val stream = AudioManager.STREAM_MUSIC
            when (direction.lowercase()) {
                "up" -> { audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); ActionExecution.Succeeded("Volume badha diya hai.") }
                "down" -> { audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); ActionExecution.Succeeded("Volume kam kar diya hai.") }
                "mute" -> { audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI); ActionExecution.Succeeded("Volume mute kar diya hai.") }
                "max" -> { audio.setStreamVolume(stream, audio.getStreamMaxVolume(stream), AudioManager.FLAG_SHOW_UI); ActionExecution.Succeeded("Volume max par set kar diya hai.") }
                else -> ActionExecution.Rejected("Unsupported direction: $direction")
            }
        } catch (e: Exception) {
            ActionExecution.Failed(e.message ?: "Unable to adjust volume.")
        }
    }

    override suspend fun controlMedia(command: String): ActionExecution {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionExecution.Failed("AudioManager unavailable.")
        val keyCode = when (command.lowercase()) {
            "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return ActionExecution.Rejected("Unknown media command: $command")
        }
        return try {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            ActionExecution.Succeeded("Media command bhej diya hai: $command.")
        } catch (e: Exception) {
            ActionExecution.Failed(e.message ?: "Unable to send media command.")
        }
    }

    override suspend fun setAlarm(hour: Int, minute: Int, label: String): ActionExecution {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "JARVIS Alarm" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startIntentSafely(intent, "Alarm screen open kar diya: %02d:%02d.".format(hour, minute))
    }

    override suspend fun openUserSelectedApp(packageName: String): ActionExecution {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: return ActionExecution.Rejected("App '$packageName' not installed or has no launchable activity.")
        return startIntentSafely(launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Launched $packageName")
    }

    override suspend fun openSettingsPanel(panelKey: String): ActionExecution {
        val intent = when (panelKey.lowercase()) {
            "wifi" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_WIFI) else Intent(Settings.ACTION_WIFI_SETTINGS)
            "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "display" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "sound" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            "airplane" -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            "location" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "dnd" -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            "tts" -> Intent("com.android.settings.TTS_SETTINGS")
            "apps" -> Intent(Settings.ACTION_APPLICATION_SETTINGS)
            "battery" -> Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
            "date" -> Intent(Settings.ACTION_DATE_SETTINGS)
            "hotspot" -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
            "storage" -> Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
            "battery_saver" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            else -> return ActionExecution.Rejected("Unknown settings panel: $panelKey")
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return startIntentSafely(intent, "Opened Android $panelKey settings.")
    }

    override suspend fun shareText(text: String): ActionExecution {
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
        return startIntentSafely(Intent.createChooser(send, "Share from JARVIS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Opened share sheet.")
    }

    override suspend fun openDialer(phoneNumber: String): ActionExecution =
        startIntentSafely(
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phoneNumber)}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            "Opened dialer with $phoneNumber."
        )

    override suspend fun placeCallOrDial(phoneNumber: String): ActionExecution {
        val hasCallPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        if (!hasCallPerm) return openDialer(phoneNumber)
        return startIntentSafely(
            Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(phoneNumber)}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            "Calling $phoneNumber."
        )
    }

    override suspend fun openSmsComposer(recipient: String, message: String): ActionExecution {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(recipient)}")).apply {
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startIntentSafely(intent, "Opened SMS composer for '$recipient'.")
    }

    override suspend fun openWhatsAppDraft(recipient: String, message: String): ActionExecution {
        val digits = recipient.filter { it.isDigit() }
        val intent = if (digits.length >= 7) {
            Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits?text=${Uri.encode(message)}"))
        } else {
            Intent(Intent.ACTION_SEND).apply { type = "text/plain"; setPackage("com.whatsapp"); putExtra(Intent.EXTRA_TEXT, message) }
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return startIntentSafely(intent, "Opened WhatsApp draft for '$recipient'.")
    }

    private fun startIntentSafely(intent: Intent, successDetail: String): ActionExecution =
        try {
            // Avoid resolveActivity() gate which fails silently on Android 11+ package visibility.
            context.startActivity(intent)
            ActionExecution.Succeeded(successDetail)
        } catch (_: ActivityNotFoundException) {
            ActionExecution.Failed("Compatible Android app/screen not found on this device.")
        } catch (e: Exception) {
            ActionExecution.Failed(e.message ?: "Unable to launch system intent.")
        }
}

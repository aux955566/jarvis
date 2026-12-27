package com.bot.assistant

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.bot.assistant.feature.settings.PermissionItemUi

/**
 * Dedicated PermissionService managing runtime checks, rationale, permanently-denied detection,
 * and deep links to Android system settings. Never falsely reports a permission as granted.
 */
class PermissionService(private val context: Context) {

    fun inspectAll(activity: Activity? = null, requestedSet: Set<String> = emptySet()): List<PermissionItemUi> {
        val list = mutableListOf<PermissionItemUi>()

        list += buildRuntimePermission(
            permission = Manifest.permission.RECORD_AUDIO,
            title = "Microphone (RECORD_AUDIO)",
            whyRequired = "Required for manual voice recording, automatic listening, and optional 'Hey JARVIS' wake word.",
            activity = activity,
            requestedSet = requestedSet
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list += buildRuntimePermission(
                permission = Manifest.permission.POST_NOTIFICATIONS,
                title = "Notifications (POST_NOTIFICATIONS)",
                whyRequired = "Shows the mandatory persistent foreground notification with a Stop Listening button when Wake Word is active.",
                activity = activity,
                requestedSet = requestedSet
            )
        }

        list += buildRuntimePermission(
            permission = Manifest.permission.CALL_PHONE,
            title = "Phone Call (CALL_PHONE)",
            whyRequired = "Optional for placing direct calls ONLY after explicit two-step HIGH-risk confirmation (falls back to Dialer if denied).",
            activity = activity,
            requestedSet = requestedSet
        )

        val internetGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED
        list += PermissionItemUi(
            permissionKey = Manifest.permission.INTERNET,
            title = "Network (INTERNET — Download / Optional)",
            status = if (internetGranted) "NORMAL (IDLE IN OFFLINE)" else "NOT GRANTED",
            whyRequired = "Used only when you explicitly download Hugging Face models or turn ON Hybrid/Online mode. Zero calls in Offline mode.",
            isGranted = internetGranted,
            isRequestable = false
        )

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoringBattery = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        } else true
        list += PermissionItemUi(
            permissionKey = "battery_optimization",
            title = "Battery Optimization",
            status = if (ignoringBattery) "UNRESTRICTED" else "OPTIMIZED",
            whyRequired = "Optional guidance to prevent Android from killing long local LLM/TTS tasks or Wake Word standby.",
            isGranted = ignoringBattery,
            isRequestable = false
        )

        return list
    }

    private fun buildRuntimePermission(
        permission: String,
        title: String,
        whyRequired: String,
        activity: Activity?,
        requestedSet: Set<String>
    ): PermissionItemUi {
        val granted = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        val status = when {
            granted -> "GRANTED"
            permission in requestedSet && activity != null &&
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, permission) -> "DENIED (OPEN SETTINGS)"
            permission in requestedSet -> "DENIED"
            else -> "NOT REQUESTED"
        }
        return PermissionItemUi(
            permissionKey = permission,
            title = title,
            status = status,
            whyRequired = whyRequired,
            isGranted = granted,
            isRequestable = !granted
        )
    }

    fun openAppSettingsIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun openBatterySettingsIntent(): Intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
}

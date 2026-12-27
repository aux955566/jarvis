package com.bot.assistant.core.domain

import java.time.Duration
import java.time.Instant

sealed interface RouteValidationResult {
    data class Valid(val actionType: ActionType, val proposal: ActionProposal) : RouteValidationResult
    data class Rejected(val reason: String) : RouteValidationResult
}

/**
 * Validates every proposed action against the explicit allowlist and required parameters.
 * Any unknown action type, risk downgrade, or malformed parameter fails closed.
 */
object AllowlistedCommandRouter {
    val DEFAULT_APPROVAL_TTL: Duration = Duration.ofSeconds(60)
    private val SAFE_PACKAGE_REGEX = Regex("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$")
    private val SAFE_PHONE_REGEX = Regex("^[+0-9*#\\-\\s()]{2,25}$")

    fun validate(proposal: ActionProposal, now: Instant): RouteValidationResult {
        val actionType = ActionType.fromWireName(proposal.actionType)
            ?: return RouteValidationResult.Rejected(
                "Unknown or disallowed action type: '${proposal.actionType}'."
            )

        if (proposal.risk.ordinal < actionType.baseRisk.ordinal) {
            return RouteValidationResult.Rejected(
                "Risk downgrade rejected for '${actionType.wireName}' (required >= ${actionType.baseRisk})."
            )
        }

        if (now.isAfter(proposal.expiresAt)) {
            return RouteValidationResult.Rejected("Proposal expired before validation.")
        }

        val validationError = when (actionType) {
            ActionType.SHOW_TIME,
            ActionType.SHOW_BATTERY,
            ActionType.SHOW_DEVICE_STATUS,
            ActionType.LIST_TIMERS,
            ActionType.CANCEL_TIMERS,
            ActionType.LIST_REMINDERS,
            ActionType.LIST_NOTES,
            ActionType.LIST_APPS,
            ActionType.OPEN_WIFI_SETTINGS,
            ActionType.OPEN_BLUETOOTH_SETTINGS,
            ActionType.OPEN_DISPLAY_SETTINGS,
            ActionType.OPEN_SOUND_SETTINGS,
            ActionType.OPEN_AIRPLANE_SETTINGS,
            ActionType.OPEN_LOCATION_SETTINGS,
            ActionType.OPEN_DND_SETTINGS,
            ActionType.OPEN_TTS_SETTINGS,
            ActionType.OPEN_APPS_SETTINGS,
            ActionType.OPEN_BATTERY_SETTINGS,
            ActionType.OPEN_DATE_SETTINGS,
            ActionType.OPEN_HOTSPOT_SETTINGS,
            ActionType.OPEN_STORAGE_SETTINGS,
            ActionType.OPEN_BATTERY_SAVER_SETTINGS,
            ActionType.READ_CLIPBOARD,
            ActionType.OPEN_CAMERA -> null

            ActionType.COPY_OR_TYPE_TEXT -> {
                if (proposal.parameters["text"].isNullOrBlank()) "Requires text to copy/type." else null
            }

            ActionType.CREATE_CALENDAR_EVENT -> {
                if (proposal.parameters["title"].isNullOrBlank()) "Calendar event requires title." else null
            }

            ActionType.WEB_SEARCH,
            ActionType.YOUTUBE_SEARCH,
            ActionType.OPEN_MAPS_SEARCH -> {
                if (proposal.parameters["query"].isNullOrBlank()) "Search requires query." else null
            }

            ActionType.OPEN_URL -> {
                val url = proposal.parameters["url"]?.trim().orEmpty()
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    "URL must start with http:// or https://."
                } else null
            }

            ActionType.DRAFT_EMAIL_HANDOFF -> {
                if (proposal.parameters["recipient"].isNullOrBlank() || proposal.parameters["body"].isNullOrBlank()) {
                    "Email draft requires recipient and body."
                } else null
            }

            ActionType.TOGGLE_FLASHLIGHT -> {
                val mode = proposal.parameters["enabled"]?.lowercase()
                if (mode != "true" && mode != "false") "Flashlight requires enabled=true or false." else null
            }

            ActionType.ADJUST_VOLUME -> {
                val op = proposal.parameters["direction"]?.lowercase()
                if (op !in setOf("up", "down", "mute", "max")) "Volume requires direction=up|down|mute|max." else null
            }

            ActionType.MEDIA_CONTROL -> {
                val cmd = proposal.parameters["command"]?.lowercase()
                if (cmd !in setOf("play_pause", "next", "previous", "stop")) {
                    "Media control requires command=play_pause|next|previous|stop."
                } else null
            }

            ActionType.CALCULATE -> {
                if (proposal.parameters["expression"].isNullOrBlank()) "Calculator requires expression." else null
            }

            ActionType.CONVERT_UNIT -> {
                if (proposal.parameters["query"].isNullOrBlank()) "Unit conversion requires query." else null
            }

            ActionType.START_TIMER -> {
                val secs = proposal.parameters["duration_seconds"]?.toLongOrNull()
                if (secs == null || secs <= 0L || secs > 86_400L) {
                    "Timer duration_seconds must be between 1 and 86400."
                } else null
            }

            ActionType.SET_ALARM -> {
                val h = proposal.parameters["hour"]?.toIntOrNull()
                val m = proposal.parameters["minute"]?.toIntOrNull()
                if (h == null || h !in 0..23 || m == null || m !in 0..59) {
                    "Alarm requires hour (0..23) and minute (0..59)."
                } else null
            }

            ActionType.CREATE_REMINDER -> {
                val title = proposal.parameters["title"]?.trim()
                if (title.isNullOrEmpty() || title.length > 200) {
                    "Reminder title must be non-empty and at most 200 characters."
                } else null
            }

            ActionType.COMPLETE_REMINDER,
            ActionType.DELETE_REMINDER,
            ActionType.DELETE_NOTE -> {
                if (proposal.parameters["id"].isNullOrBlank() && proposal.parameters["query"].isNullOrBlank()) {
                    "Requires item id or search query."
                } else null
            }

            ActionType.SAVE_NOTE -> {
                val content = proposal.parameters["content"]?.trim()
                if (content.isNullOrEmpty() || content.length > 1000) {
                    "Note content must be non-empty and at most 1000 characters."
                } else null
            }

            ActionType.OPEN_APP -> {
                val pkg = proposal.parameters["package_name"]?.trim()
                if (pkg.isNullOrEmpty() || !SAFE_PACKAGE_REGEX.matches(pkg)) {
                    "Invalid package_name format for open_app."
                } else null
            }

            ActionType.SHARE_TEXT -> {
                if (proposal.parameters["text"]?.trim().isNullOrEmpty()) "Share requires non-empty text." else null
            }

            ActionType.DIAL_NUMBER,
            ActionType.CALL_NUMBER -> {
                val num = proposal.parameters["phone_number"]?.trim()
                if (num.isNullOrEmpty() || !SAFE_PHONE_REGEX.matches(num)) {
                    "Requires a valid phone_number."
                } else null
            }

            ActionType.DRAFT_MESSAGE_HANDOFF,
            ActionType.DRAFT_WHATSAPP_HANDOFF -> {
                val body = proposal.parameters["message"]?.trim()
                val recipient = proposal.parameters["recipient"]?.trim()
                if (body.isNullOrEmpty() || recipient.isNullOrEmpty()) {
                    "Message handoff requires exact recipient and message parameters."
                } else null
            }

            ActionType.BLOCKED_CRITICAL ->
                "Critical actions (payments, purchases, account deletion, security changes) are permanently blocked."
        }

        return if (validationError != null) {
            RouteValidationResult.Rejected(validationError)
        } else {
            RouteValidationResult.Valid(actionType, proposal)
        }
    }
}

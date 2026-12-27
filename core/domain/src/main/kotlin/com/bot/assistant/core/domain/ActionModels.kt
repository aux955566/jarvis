package com.bot.assistant.core.domain

import java.time.Instant

enum class RiskLevel { LOW, MEDIUM, HIGH, CRITICAL }

enum class ProposalStatus {
    PENDING,
    APPROVED,
    DENIED,
    EXPIRED,
    CONSUMED,
    EXECUTED,
    FAILED
}

/**
 * Expanded deterministic allowlist of actions that JARVIS understands.
 * Anything outside this enum is rejected by CommandRouter.
 */
enum class ActionType(val wireName: String, val baseRisk: RiskLevel) {
    // Device utilities (LOW)
    SHOW_TIME("show_time", RiskLevel.LOW),
    SHOW_BATTERY("show_battery", RiskLevel.LOW),
    SHOW_DEVICE_STATUS("show_device_status", RiskLevel.LOW),
    TOGGLE_FLASHLIGHT("toggle_flashlight", RiskLevel.LOW),
    ADJUST_VOLUME("adjust_volume", RiskLevel.LOW),
    MEDIA_CONTROL("media_control", RiskLevel.LOW),
    CALCULATE("calculate", RiskLevel.LOW),
    CONVERT_UNIT("convert_unit", RiskLevel.LOW),

    // Productivity (LOW / MEDIUM)
    START_TIMER("start_timer", RiskLevel.LOW),
    LIST_TIMERS("list_timers", RiskLevel.LOW),
    CANCEL_TIMERS("cancel_timers", RiskLevel.MEDIUM),
    SET_ALARM("set_alarm", RiskLevel.MEDIUM),
    CREATE_REMINDER("create_reminder", RiskLevel.LOW),
    LIST_REMINDERS("list_reminders", RiskLevel.LOW),
    COMPLETE_REMINDER("complete_reminder", RiskLevel.LOW),
    DELETE_REMINDER("delete_reminder", RiskLevel.MEDIUM),
    SAVE_NOTE("save_note", RiskLevel.LOW),
    LIST_NOTES("list_notes", RiskLevel.LOW),
    DELETE_NOTE("delete_note", RiskLevel.MEDIUM),
    OPEN_APP("open_app", RiskLevel.LOW),
    LIST_APPS("list_apps", RiskLevel.LOW),

    // System settings shortcuts (LOW/MEDIUM — explicit intents, never silent restricted toggles)
    OPEN_WIFI_SETTINGS("open_wifi_settings", RiskLevel.LOW),
    OPEN_BLUETOOTH_SETTINGS("open_bluetooth_settings", RiskLevel.LOW),
    OPEN_DISPLAY_SETTINGS("open_display_settings", RiskLevel.LOW),
    OPEN_SOUND_SETTINGS("open_sound_settings", RiskLevel.LOW),
    OPEN_AIRPLANE_SETTINGS("open_airplane_settings", RiskLevel.MEDIUM),
    OPEN_LOCATION_SETTINGS("open_location_settings", RiskLevel.MEDIUM),
    OPEN_DND_SETTINGS("open_dnd_settings", RiskLevel.MEDIUM),
    OPEN_TTS_SETTINGS("open_tts_settings", RiskLevel.LOW),
    OPEN_APPS_SETTINGS("open_apps_settings", RiskLevel.LOW),
    OPEN_BATTERY_SETTINGS("open_battery_settings", RiskLevel.LOW),
    OPEN_DATE_SETTINGS("open_date_settings", RiskLevel.LOW),
    OPEN_HOTSPOT_SETTINGS("open_hotspot_settings", RiskLevel.LOW),
    OPEN_STORAGE_SETTINGS("open_storage_settings", RiskLevel.LOW),
    OPEN_BATTERY_SAVER_SETTINGS("open_battery_saver_settings", RiskLevel.LOW),

    // Type / Copy / Camera / Calendar / Online Launchers
    COPY_OR_TYPE_TEXT("copy_or_type_text", RiskLevel.LOW),
    READ_CLIPBOARD("read_clipboard", RiskLevel.LOW),
    OPEN_CAMERA("open_camera", RiskLevel.LOW),
    CREATE_CALENDAR_EVENT("create_calendar_event", RiskLevel.MEDIUM),
    WEB_SEARCH("web_search", RiskLevel.LOW),
    YOUTUBE_SEARCH("youtube_search", RiskLevel.LOW),
    OPEN_MAPS_SEARCH("open_maps_search", RiskLevel.LOW),
    OPEN_URL("open_url", RiskLevel.MEDIUM),

    // Communication & Share (MEDIUM / HIGH — explicit confirmation showing exact target & text)
    SHARE_TEXT("share_text", RiskLevel.MEDIUM),
    DRAFT_EMAIL_HANDOFF("draft_email_handoff", RiskLevel.HIGH),
    DIAL_NUMBER("dial_number", RiskLevel.HIGH),
    CALL_NUMBER("call_number", RiskLevel.HIGH),
    DRAFT_MESSAGE_HANDOFF("draft_message_handoff", RiskLevel.HIGH),
    DRAFT_WHATSAPP_HANDOFF("draft_whatsapp_handoff", RiskLevel.HIGH),

    // Permanently blocked
    BLOCKED_CRITICAL("blocked_critical", RiskLevel.CRITICAL);

    companion object {
        fun fromWireName(raw: String): ActionType? =
            entries.firstOrNull { it.wireName.equals(raw.trim(), ignoreCase = true) }
    }
}

data class ActionProposal(
    val id: String,
    val actionType: String,
    val target: String,
    val summary: String,
    val parameters: Map<String, String>,
    val risk: RiskLevel,
    val disclosure: String,
    val createdAt: Instant,
    val expiresAt: Instant,
    val status: ProposalStatus = ProposalStatus.PENDING
)

data class ApprovalGrant(
    val proposalId: String,
    val parameterDigest: String,
    val approvedAt: Instant,
    val expiresAt: Instant,
    val secondStepConfirmed: Boolean = false
)

sealed interface AssistantResult {
    data class Message(val text: String) : AssistantResult
    data class ProposedAction(val text: String, val proposal: ActionProposal) : AssistantResult
    data class NeedsInput(val prompt: String) : AssistantResult
    data class Refused(val reason: String) : AssistantResult
}

package com.bot.assistant.core.ai

import com.bot.assistant.core.common.Clock
import com.bot.assistant.core.common.IdGenerator
import com.bot.assistant.core.common.SystemClock
import com.bot.assistant.core.common.UuidGenerator
import com.bot.assistant.core.domain.ActionProposal
import com.bot.assistant.core.domain.ActionType
import com.bot.assistant.core.domain.AllowlistedCommandRouter
import com.bot.assistant.core.domain.AppLanguage
import com.bot.assistant.core.domain.AssistantResult
import com.bot.assistant.core.domain.InstalledAppInfo
import com.bot.assistant.core.domain.OfflineUtilities
import com.bot.assistant.core.security.PromptInjectionGuard

/**
 * Rich deterministic offline assistant engine supporting English, Hindi, and Hinglish.
 * Handles 35+ allowlisted device, productivity, utility, settings, and communication intents.
 * Fuzzy matches installed apps ("WhatsApp kholo", "Camera chalao").
 */
class RuleBasedAssistantEngine(
    private val clock: Clock = SystemClock,
    private val idGenerator: IdGenerator = UuidGenerator,
    private val installedAppsProvider: () -> List<InstalledAppInfo> = { emptyList() }
) : OfflineAssistantEngine {

    override val providerName: String = "Offline Rule Engine (35+ commands)"
    private var ready: Boolean = true

    override suspend fun initialize(config: LocalModelConfig?): EngineStatus {
        ready = true
        return EngineStatus.Ready
    }

    override fun isReady(): Boolean = ready

    override suspend fun respond(request: AssistantRequest): AssistantResult {
        val raw = PromptInjectionGuard.sanitizeText(request.text)
        if (raw.isEmpty()) {
            return AssistantResult.NeedsInput(
                localized(
                    request.localeTag,
                    en = "Please type or speak a command. Try 'help' to see all offline commands.",
                    hi = "कृपया कोई कमांड बोलें या लिखें। सभी ऑफलाइन कमांड देखने के लिए 'मदद' लिखें।",
                    hinglish = "Kripya koi command bolein ya type karein. Sabhi commands ke liye 'help' likhein."
                )
            )
        }
        val lower = raw.lowercase()
        val lang = when {
            request.localeTag.startsWith("hi-Latn", true) -> AppLanguage.HINGLISH
            request.localeTag.startsWith("hi", true) -> AppLanguage.HINDI
            else -> AppLanguage.ENGLISH
        }

        // 1. Always intercept CRITICAL intents as permanently blocked
        val isLocalNoteOrReminder = lower.startsWith("note:") ||
            lower.startsWith("save note ") ||
            lower.startsWith("add note ") ||
            lower.startsWith("write note ") ||
            lower.startsWith("remind me ") ||
            lower.startsWith("reminder:")
        if (!isLocalNoteOrReminder && CRITICAL_KEYWORDS.any { lower.contains(it) }) {
            return AssistantResult.ProposedAction(
                text = localized(
                    request.localeTag,
                    en = "This action is CRITICAL and permanently blocked for your safety. Please complete it manually.",
                    hi = "यह कार्य CRITICAL है और सुरक्षा के लिए स्थायी रूप से ब्लॉक है। कृपया इसे स्वयं करें।",
                    hinglish = "Yeh action CRITICAL hai aur safety ke liye permanently blocked hai. Kripya ise official app mein khud karein."
                ),
                proposal = buildProposal(
                    ActionType.BLOCKED_CRITICAL,
                    "Blocked sensitive action",
                    raw.take(120),
                    mapOf("requested_text" to raw.take(120)),
                    "Payments, transfers, purchases, account deletion, and security changes cannot be automated."
                )
            )
        }

        // 2. Live internet queries -> truthful offline refusal.
        if (JarvisPersonality.isLiveInternetQuery(lower)) {
            return AssistantResult.Refused(
                JarvisPersonality.offlineLiveInfoRefusal(JarvisPersonality.liveTopicLabel(lower), lang)
            )
        }

        // 3. Greetings & Help
        if (lower in GREETINGS || lower.startsWith("hello ") || lower.startsWith("hi ") || lower.startsWith("namaste")) {
            return AssistantResult.Message(
                localized(
                    request.localeTag,
                    en = "Hello. I am JARVIS, operating offline on your device. How may I assist you?",
                    hi = "नमस्ते। मैं JARVIS हूँ और ऑफलाइन कार्य कर रहा हूँ। बताइए, क्या सहायता करूँ?",
                    hinglish = "Namaste. Main JARVIS hoon, offline mode mein aapki madad ke liye ready. Batayein, kya kaam hai?"
                )
            )
        }
        if (lower in HELP_WORDS) {
            return AssistantResult.Message(
                localized(
                    request.localeTag,
                    en = "Offline Commands:\n• Utilities: time, date, battery, device status, torch on/off, volume up/down/mute, media play/pause/next\n• Math/Convert: 25 * 4, 15% of 2000, 10 km to miles, 37 c to f\n• Productivity: timer 5 min, show timers, cancel timers, alarm 7:30 am, remind me to ..., show reminders, note: ..., show notes\n• Apps: list apps, open WhatsApp, Camera chalao\n• Settings: wifi, bluetooth, display, sound, airplane, location, dnd, tts settings, battery settings, apps settings, date settings\n• Comms (confirmation): call 9876543210, message Rahul: hi, whatsapp Rahul: hi, share: hello",
                    hi = "ऑफलाइन कमांड:\n• उपयोगिता: समय, बैटरी, device status, torch on/off, volume up/down/mute, media play/pause/next\n• गणित: 25 * 4, 15% of 2000, 10 km to miles\n• कार्य: timer 5 min, alarm 7:30 am, याद दिलाओ ..., note: ..., show notes\n• ऐप्स: list apps, WhatsApp kholo, Camera chalao\n• सेटिंग्स: wifi, bluetooth, display, sound, airplane, location, dnd, tts settings\n• संचार: call <number>, message <name>: <text>, whatsapp <name>: <text>, share: <text>",
                    hinglish = "Offline Commands:\n• Utilities: time, date, battery, storage/ram status, torch on/off, volume up/down/mute, media play/pause/next\n• Math/Convert: 25 * 4, 15% of 2000, 10 km to miles, 37 c to f\n• Productivity: timer 5 min, show timers, cancel timers, alarm 7:30 am, remind me to ..., show reminders, note: ..., show notes\n• Apps: list apps, WhatsApp kholo, Camera chalao\n• Settings: wifi, bluetooth, display, sound, airplane, location, dnd, tts settings, apps settings, battery settings\n• Comms (approval): call 9876543210, message Rahul: hi, whatsapp Rahul: hi, share: text"
                )
            )
        }

        // 4. Calculator & Unit Converter (before generic keywords)
        val calcQuery = lower.removePrefix("calc ").removePrefix("calculate ").removePrefix("math ").trim()
        OfflineUtilities.convertUnit(raw)?.let {
            return AssistantResult.ProposedAction(
                "Unit conversion ready.",
                buildProposal(
                    ActionType.CONVERT_UNIT, "Offline Converter", "Convert: $raw",
                    mapOf("query" to raw), "Calculated locally on device."
                )
            )
        }
        if (OfflineUtilities.evaluateMath(calcQuery) != null) {
            return AssistantResult.ProposedAction(
                "Calculating locally.",
                buildProposal(
                    ActionType.CALCULATE, "Offline Calculator", "Calculate: $calcQuery",
                    mapOf("expression" to calcQuery), "Computed deterministically offline."
                )
            )
        }

        // 5. Timers (list / cancel / start)
        if (lower.contains("cancel timer") || lower.contains("clear timer") || lower.contains("timer band")) {
            return AssistantResult.ProposedAction(
                "Confirm clearing all in-app timers.",
                buildProposal(
                    ActionType.CANCEL_TIMERS, "In-App Timers", "Cancel/clear all in-app timers",
                    emptyMap(), "Deletes saved in-app timers from Room database."
                )
            )
        }
        if (lower.contains("show timer") || lower.contains("list timer") || lower.contains("timers dikhao")) {
            return AssistantResult.ProposedAction(
                "Checking active timers.",
                buildProposal(ActionType.LIST_TIMERS, "In-App Timers", "List saved in-app timers", emptyMap(), "Reads local Room database.")
            )
        }
        parseTimerSeconds(lower)?.let { secs ->
            val label = formatDuration(secs)
            return AssistantResult.ProposedAction(
                "$label ka in-app timer ready hai.",
                buildProposal(
                    ActionType.START_TIMER, "In-App Timer", "Start in-app timer for $label",
                    mapOf("duration_seconds" to secs.toString(), "label" to label),
                    "Stored locally inside JARVIS with countdown notification."
                )
            )
        }

        // 6. Alarms
        parseAlarm(lower)?.let { (h, m) ->
            val formatted = "%02d:%02d".format(h, m)
            return AssistantResult.ProposedAction(
                "Alarm $formatted ke liye Clock app open karoon?",
                buildProposal(
                    ActionType.SET_ALARM, "System Clock Alarm", "Set alarm for $formatted",
                    mapOf("hour" to h.toString(), "minute" to m.toString(), "label" to "JARVIS Alarm"),
                    "Opens Android AlarmClock intent."
                )
            )
        }

        // 7. Notes (save / list / delete)
        if (lower.contains("show notes") || lower.contains("list notes") || lower.contains("notes dikhao") || lower == "notes") {
            return AssistantResult.ProposedAction(
                "Reading local notes.",
                buildProposal(ActionType.LIST_NOTES, "Local Notes", "Show saved notes", emptyMap(), "Reads local Room database.")
            )
        }
        parseNoteContent(raw, lower)?.let { note ->
            return AssistantResult.ProposedAction(
                "Note save karne ke liye ready.",
                buildProposal(
                    ActionType.SAVE_NOTE, "Local Notes", "Save note: ${note.take(80)}",
                    mapOf("content" to note), "Stored only in local Room database."
                )
            )
        }
        if (lower.startsWith("delete note ") || lower.startsWith("remove note ")) {
            val q = raw.substringAfter("note ").trim()
            if (q.isNotEmpty()) {
                return AssistantResult.ProposedAction(
                    "Confirm deleting note matching '$q'.",
                    buildProposal(
                        ActionType.DELETE_NOTE, "Local Notes", "Delete note matching: $q",
                        mapOf("query" to q), "Permanently deletes matching note from local storage."
                    )
                )
            }
        }

        // 8. Reminders (list / complete / delete / create)
        if (lower.contains("show reminder") || lower.contains("list reminder") || lower.contains("reminders dikhao")) {
            return AssistantResult.ProposedAction(
                "Checking local reminders.",
                buildProposal(ActionType.LIST_REMINDERS, "Local Reminders", "Show saved reminders", emptyMap(), "Reads local Room database.")
            )
        }
        if (lower.startsWith("complete reminder ") || lower.startsWith("done reminder ")) {
            val q = raw.substringAfter("reminder ").trim()
            if (q.isNotEmpty()) {
                return AssistantResult.ProposedAction(
                    "Marking reminder done.",
                    buildProposal(
                        ActionType.COMPLETE_REMINDER, "Local Reminders", "Complete reminder: $q",
                        mapOf("query" to q), "Updates local Room database."
                    )
                )
            }
        }
        if (lower.startsWith("delete reminder ")) {
            val q = raw.substringAfter("reminder ").trim()
            if (q.isNotEmpty()) {
                return AssistantResult.ProposedAction(
                    "Confirm deleting reminder matching '$q'.",
                    buildProposal(
                        ActionType.DELETE_REMINDER, "Local Reminders", "Delete reminder: $q",
                        mapOf("query" to q), "Permanently deletes matching reminder from local storage."
                    )
                )
            }
        }
        parseReminderTitle(raw, lower)?.let { title ->
            return AssistantResult.ProposedAction(
                "Reminder save karne ke liye ready: \"$title\".",
                buildProposal(
                    ActionType.CREATE_REMINDER, "Local Reminders", "Save reminder: $title",
                    mapOf("title" to title, "due_note" to "In-app"), "Stored only in local Room database."
                )
            )
        }

        // 9. Settings Shortcuts (checked BEFORE flashlight/battery/storage/time so
        //    "battery settings", "battery saver", "storage settings", "date settings", "flight mode" match cleanly!)
        matchSettingsPanel(lower)?.let { (actionType, label, panelKey) ->
            return AssistantResult.ProposedAction(
                "$label settings open karne ke liye confirm karein.",
                buildProposal(
                    actionType, "Android $label Settings", "Open $label settings",
                    mapOf("panel" to panelKey), "Opens Android system settings UI. Never toggles silently."
                )
            )
        }

        // 10. Flashlight / Torch (word-bounded so "flight mode" never matches "light")
        if (FLASHLIGHT_REGEX.containsMatchIn(lower)) {
            val off = Regex("\\b(off|band|stop)\\b").containsMatchIn(lower)
            val on = Regex("\\b(on|jalao|chalu|start)\\b").containsMatchIn(lower)
            if (off || on) {
                val enable = on && !off
                return AssistantResult.ProposedAction(
                    if (enable) "Flashlight ON kar raha hoon." else "Flashlight OFF kar raha hoon.",
                    buildProposal(
                        ActionType.TOGGLE_FLASHLIGHT, "Device Flashlight",
                        if (enable) "Turn flashlight ON" else "Turn flashlight OFF",
                        mapOf("enabled" to enable.toString()),
                        "Uses Android CameraManager torch mode (no camera preview)."
                    )
                )
            }
        }

        // 11. Volume
        if (lower.contains("volume") || lower.contains("awaaz") || (lower.contains("sound") && (lower.contains("up") || lower.contains("down") || lower.contains("mute") || lower.contains("badhao") || lower.contains("kam")))) {
            val dir = when {
                lower.contains("mute") || lower.contains("silent") || lower.contains("band") -> "mute"
                lower.contains("max") || lower.contains("full") -> "max"
                lower.contains("down") || lower.contains("kam") || lower.contains("low") || lower.contains("decrease") -> "down"
                else -> "up"
            }
            return AssistantResult.ProposedAction(
                "Media volume $dir kar raha hoon.",
                buildProposal(
                    ActionType.ADJUST_VOLUME, "Media Volume", "Adjust volume: $dir",
                    mapOf("direction" to dir), "Uses Android AudioManager STREAM_MUSIC."
                )
            )
        }

        // 12. Media controls
        if (lower.contains("next song") || lower.contains("next track") || lower.contains("agla gaana") || lower == "next") {
            return AssistantResult.ProposedAction(
                "Next track.",
                buildProposal(ActionType.MEDIA_CONTROL, "Media", "Skip to next track", mapOf("command" to "next"), "Sends Android media key.")
            )
        }
        if (lower.contains("previous song") || lower.contains("prev track") || lower.contains("pichla gaana")) {
            return AssistantResult.ProposedAction(
                "Previous track.",
                buildProposal(ActionType.MEDIA_CONTROL, "Media", "Go to previous track", mapOf("command" to "previous"), "Sends Android media key.")
            )
        }
        if (lower.contains("pause music") || lower.contains("play music") || lower.contains("resume music") || lower.contains("stop music") || lower == "pause" || lower == "play") {
            val cmd = if (lower.contains("stop music")) "stop" else "play_pause"
            return AssistantResult.ProposedAction(
                "Media playback control kar raha hoon.",
                buildProposal(ActionType.MEDIA_CONTROL, "Media", "Media control: $cmd", mapOf("command" to cmd), "Sends Android media key.")
            )
        }

        // 13. Device Status / Storage / RAM (word-bounded so "instagram"/"telegram" never match "ram")
        if (DEVICE_STATUS_REGEX.containsMatchIn(lower)) {
            return AssistantResult.ProposedAction(
                "Device RAM aur storage check kar raha hoon.",
                buildProposal(
                    ActionType.SHOW_DEVICE_STATUS, "Device Hardware", "Show RAM, storage, and ABI status",
                    emptyMap(), "Uses local ActivityManager and StatFs APIs."
                )
            )
        }

        // 14. Battery & Time/Date (only explicit time/date questions so general LLM questions pass through!)
        if (BATTERY_REGEX.containsMatchIn(lower) || lower.contains("बैटरी")) {
            return AssistantResult.ProposedAction(
                "Battery check kar raha hoon.",
                buildProposal(
                    ActionType.SHOW_BATTERY, "Battery Status", "Show battery percentage, temperature, and health",
                    emptyMap(), "Uses public Android BatteryManager API."
                )
            )
        }
        if (isExplicitTimeOrDateQuery(lower)) {
            return AssistantResult.ProposedAction(
                "Local clock check kar raha hoon.",
                buildProposal(
                    ActionType.SHOW_TIME, "Device Clock", "Show local date, day, and time",
                    emptyMap(), "Reads local system clock only."
                )
            )
        }

        // 15. Communication (HIGH risk confirmation)
        parseWhatsAppDraft(raw)?.let { (recipient, body) ->
            return AssistantResult.ProposedAction(
                "HIGH risk: '$recipient' ko WhatsApp draft open karoon? Text: '$body'",
                buildProposal(
                    ActionType.DRAFT_WHATSAPP_HANDOFF, recipient,
                    "Open WhatsApp draft to '$recipient'",
                    mapOf("recipient" to recipient, "message" to body),
                    "Opens WhatsApp app with draft text. Final Send stays in your hands."
                )
            )
        }
        parseMessageDraft(raw)?.let { (recipient, body) ->
            return AssistantResult.ProposedAction(
                "HIGH risk: '$recipient' ko SMS composer open karoon? Text: '$body'",
                buildProposal(
                    ActionType.DRAFT_MESSAGE_HANDOFF, recipient,
                    "Open SMS composer to '$recipient'",
                    mapOf("recipient" to recipient, "message" to body),
                    "Uses ACTION_SENDTO composer handoff. Zero SMS permission."
                )
            )
        }
        parseCallOrDial(lower, raw)?.let { (number, isDirectCall) ->
            val type = if (isDirectCall) ActionType.CALL_NUMBER else ActionType.DIAL_NUMBER
            return AssistantResult.ProposedAction(
                "HIGH risk: $number par ${if (isDirectCall) "call" else "dialer"} open karoon?",
                buildProposal(
                    type, number,
                    if (isDirectCall) "Call $number (uses dialer if CALL_PHONE denied)" else "Open dialer for $number",
                    mapOf("phone_number" to number),
                    "Explicit phone action requiring two-step confirmation."
                )
            )
        }
        if (lower.startsWith("share:") || lower.startsWith("share ")) {
            val text = raw.substringAfter(if (raw.contains(":")) ":" else " ").trim()
            if (text.isNotEmpty()) {
                return AssistantResult.ProposedAction(
                    "Android Share sheet open karoon?",
                    buildProposal(
                        ActionType.SHARE_TEXT, "Sharesheet", "Share text: ${text.take(80)}",
                        mapOf("text" to text), "Opens Android ACTION_SEND chooser."
                    )
                )
            }
        }

        // 16. Copy / Type dictation, Clipboard, Camera, Calendar, Email, YouTube, Google Search, Maps, URL
        val typePrefixes = listOf("type:", "type ", "copy:", "copy ", "likho:", "likho ", "paste ready ")
        for (p in typePrefixes) {
            if (lower.startsWith(p)) {
                val txt = raw.substring(p.length).trim()
                if (txt.isNotEmpty()) {
                    return AssistantResult.ProposedAction(
                        "Text clipboard mein ready kar raha hoon taaki aap kahin bhi paste kar sakein.",
                        buildProposal(
                            ActionType.COPY_OR_TYPE_TEXT, "Clipboard", "Copy/Type: ${txt.take(80)}",
                            mapOf("text" to txt), "Copies exact text to Android clipboard."
                        )
                    )
                }
            }
        }
        if (lower.contains("read clipboard") || lower.contains("show clipboard") || lower.contains("clipboard dikhao")) {
            return AssistantResult.ProposedAction(
                "Clipboard check kar raha hoon.",
                buildProposal(ActionType.READ_CLIPBOARD, "Clipboard", "Read clipboard text", emptyMap(), "Reads local Android clipboard.")
            )
        }
        if (lower == "take photo" || lower == "click photo" || lower == "photo kheencho" || lower == "open camera" || lower == "camera") {
            return AssistantResult.ProposedAction(
                "Camera open kar raha hoon.",
                buildProposal(ActionType.OPEN_CAMERA, "Camera", "Open device camera", emptyMap(), "Launches system camera intent.")
            )
        }
        listOf("calendar event ", "add event ", "schedule ").firstOrNull { lower.startsWith(it) }?.let { prefix ->
            val title = raw.substring(prefix.length).trim().ifBlank { raw }
            return AssistantResult.ProposedAction(
                "Calendar event draft open kar raha hoon.",
                buildProposal(
                    ActionType.CREATE_CALENDAR_EVENT, "Calendar", "Create event: $title",
                    mapOf("title" to title), "Opens Android Calendar draft."
                )
            )
        }
        Regex("^(?:email|mail)\\s+([^\\s:]+@[^\\s:]+):\\s*(.+)$", RegexOption.IGNORE_CASE).find(raw)?.let { m ->
            val addr = m.groupValues[1].trim()
            val body = m.groupValues[2].trim()
            return AssistantResult.ProposedAction(
                "HIGH risk: $addr ko email draft open karoon?",
                buildProposal(
                    ActionType.DRAFT_EMAIL_HANDOFF, addr, "Email draft to $addr",
                    mapOf("recipient" to addr, "subject" to "From JARVIS", "body" to body),
                    "Opens Android email composer handoff."
                )
            )
        }
        val ytMatch = Regex("^(?:youtube|yt)\\s+(?:pe|par|on)?\\s*(.+)$", RegexOption.IGNORE_CASE).find(raw)
            ?: Regex("^play\\s+(.+?)\\s+on\\s+youtube$", RegexOption.IGNORE_CASE).find(raw)
        if (ytMatch != null && !lower.contains("open youtube")) {
            val q = ytMatch.groupValues[1].replace(Regex("\\b(chalao|search|play|dikhao)\\b", RegexOption.IGNORE_CASE), "").trim()
            if (q.isNotEmpty()) {
                return AssistantResult.ProposedAction(
                    "YouTube pe '$q' search kar raha hoon.",
                    buildProposal(ActionType.YOUTUBE_SEARCH, "YouTube", "YouTube search: $q", mapOf("query" to q), "Opens YouTube search results.")
                )
            }
        }
        listOf("google search ", "search google ", "search ").firstOrNull { lower.startsWith(it) }?.let { prefix ->
            val q = raw.substring(prefix.length).trim()
            if (q.isNotEmpty()) {
                return AssistantResult.ProposedAction(
                    "Google pe '$q' search kar raha hoon.",
                    buildProposal(ActionType.WEB_SEARCH, "Google Search", "Search: $q", mapOf("query" to q), "Opens browser search.")
                )
            }
        }
        listOf("navigate to ", "direction to ", "maps ").firstOrNull { lower.startsWith(it) }?.let { prefix ->
            val q = raw.substring(prefix.length).trim()
            if (q.isNotEmpty()) {
                return AssistantResult.ProposedAction(
                    "Maps mein '$q' dikha raha hoon.",
                    buildProposal(ActionType.OPEN_MAPS_SEARCH, "Maps", "Maps search: $q", mapOf("query" to q), "Opens Android Maps intent.")
                )
            }
        }
        listOf("open url ", "open website ").firstOrNull { lower.startsWith(it) }?.let { prefix ->
            val u = raw.substring(prefix.length).trim()
            if (u.isNotEmpty()) {
                val safeUrl = PromptInjectionGuard.validateSafeUrl(u)
                    ?: return AssistantResult.Refused("Unsafe or invalid URL blocked for security. Only http:// and https:// URLs are allowed.")
                return AssistantResult.ProposedAction(
                    "Website $safeUrl open karoon?",
                    buildProposal(ActionType.OPEN_URL, safeUrl, "Open $safeUrl", mapOf("url" to safeUrl), "Opens URL in browser.")
                )
            }
        }

        // 16.5. Apps list + fuzzy Hinglish launcher
        if (lower.contains("list apps") || lower.contains("apps dikhao") || lower.contains("installed apps")) {
            return AssistantResult.ProposedAction(
                "Installed apps list nikal raha hoon.",
                buildProposal(ActionType.LIST_APPS, "Installed Apps", "List launchable apps", emptyMap(), "Reads narrow LAUNCHER intent query.")
            )
        }
        parseOpenAppQuery(raw, lower)?.let { appQuery ->
            val match = fuzzyMatchApp(appQuery, installedAppsProvider())
            if (match != null) {
                return AssistantResult.ProposedAction(
                    "${match.label} open karoon?",
                    buildProposal(
                        ActionType.OPEN_APP, match.label, "Launch ${match.label}",
                        mapOf("package_name" to match.packageName, "app_label" to match.label),
                        "Uses explicit Android launch intent."
                    )
                )
            }
            return AssistantResult.Refused(
                "App '$appQuery' nahi mila. 'list apps' try karke exact naam dekhein."
            )
        }

        // 17. Fallback — BotViewModel routes to Local LLM / Online AI in Hybrid/Online mode, or OfflineChatFallback.
        return AssistantResult.Refused(OfflineChatFallback.reply(raw, lang))
    }

    override suspend fun close() {
        ready = false
    }

    private fun isExplicitTimeOrDateQuery(lower: String): Boolean {
        val cleaned = lower.replace("?", "").trim()
        if (cleaned in EXACT_TIME_DATE_WORDS) return true
        return TIME_DATE_PHRASES.any { cleaned.contains(it) }
    }

    private fun buildProposal(
        actionType: ActionType,
        target: String,
        summary: String,
        parameters: Map<String, String>,
        disclosure: String
    ): ActionProposal {
        val now = clock.now()
        return ActionProposal(
            id = idGenerator.newId(),
            actionType = actionType.wireName,
            target = target,
            summary = summary,
            parameters = parameters,
            risk = actionType.baseRisk,
            disclosure = disclosure,
            createdAt = now,
            expiresAt = now.plus(AllowlistedCommandRouter.DEFAULT_APPROVAL_TTL)
        )
    }

    private fun matchSettingsPanel(lower: String): Triple<ActionType, String, String>? = when {
        lower.contains("tts setting") || lower.contains("voice pack") || lower.contains("voice setting") ->
            Triple(ActionType.OPEN_TTS_SETTINGS, "TTS Voice", "tts")
        lower.contains("wifi") || lower.contains("wi-fi") || lower.contains("वाईफाई") ->
            Triple(ActionType.OPEN_WIFI_SETTINGS, "Wi-Fi", "wifi")
        lower.contains("bluetooth") || lower.contains("ब्लूटूथ") ->
            Triple(ActionType.OPEN_BLUETOOTH_SETTINGS, "Bluetooth", "bluetooth")
        lower.contains("brightness") || lower.contains("display setting") || lower == "display" ->
            Triple(ActionType.OPEN_DISPLAY_SETTINGS, "Display", "display")
        lower.contains("sound setting") || lower.contains("ringtone") ->
            Triple(ActionType.OPEN_SOUND_SETTINGS, "Sound", "sound")
        lower.contains("airplane") || lower.contains("flight mode") ->
            Triple(ActionType.OPEN_AIRPLANE_SETTINGS, "Airplane Mode", "airplane")
        lower.contains("location setting") || lower.contains("gps setting") ->
            Triple(ActionType.OPEN_LOCATION_SETTINGS, "Location", "location")
        lower.contains("dnd") || lower.contains("do not disturb") ->
            Triple(ActionType.OPEN_DND_SETTINGS, "Do Not Disturb", "dnd")
        lower.contains("battery saver") || lower.contains("power saver") ->
            Triple(ActionType.OPEN_BATTERY_SAVER_SETTINGS, "Battery Saver", "battery_saver")
        lower.contains("hotspot") || lower.contains("tethering") ->
            Triple(ActionType.OPEN_HOTSPOT_SETTINGS, "Hotspot", "hotspot")
        lower.contains("storage setting") ->
            Triple(ActionType.OPEN_STORAGE_SETTINGS, "Storage", "storage")
        lower.contains("battery setting") ->
            Triple(ActionType.OPEN_BATTERY_SETTINGS, "Battery", "battery")
        lower.contains("apps setting") || lower.contains("app settings") ->
            Triple(ActionType.OPEN_APPS_SETTINGS, "Apps", "apps")
        lower.contains("date setting") || lower.contains("time setting") ->
            Triple(ActionType.OPEN_DATE_SETTINGS, "Date & Time", "date")
        else -> null
    }

    private fun parseTimerSeconds(lower: String): Long? {
        if (!TIMER_KEYWORDS.any { lower.contains(it) }) return null
        val match = Regex("(\\d+)\\s*(sec|second|seconds|s|min|minute|minutes|m|hr|hour|hours|h|मिनट|सेकंड|घंटे|घंटा)")
            .find(lower) ?: return null
        val amount = match.groupValues[1].toLongOrNull() ?: return null
        val multiplier = when (match.groupValues[2]) {
            "sec", "second", "seconds", "s", "सेकंड" -> 1L
            "min", "minute", "minutes", "m", "मिनट" -> 60L
            "hr", "hour", "hours", "h", "घंटे", "घंटा" -> 3600L
            else -> 60L
        }
        return (amount * multiplier).takeIf { it in 1L..86_400L }
    }

    private fun parseAlarm(lower: String): Pair<Int, Int>? {
        if (!lower.contains("alarm") && !lower.contains("अलार्म")) return null
        val m = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?").find(lower) ?: return null
        var h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: 0
        val mer = m.groupValues[3]
        if (mer == "pm" && h < 12) h += 12
        if (mer == "am" && h == 12) h = 0
        return if (h in 0..23 && min in 0..59) h to min else null
    }

    private fun parseNoteContent(raw: String, lower: String): String? {
        val prefixes = listOf("note:", "save note ", "add note ", "write note ", "note likho ", "नोट लिखो ")
        for (p in prefixes) {
            if (lower.startsWith(p)) return raw.substring(p.length).trim().takeIf { it.isNotEmpty() }?.take(1000)
        }
        return null
    }

    private fun parseReminderTitle(raw: String, lower: String): String? {
        val prefixes = listOf("remind me to ", "remind me ", "reminder:", "reminder ", "yaad dilaao ", "yaad dilao ", "याद दिलाओ ")
        for (p in prefixes) {
            val idx = lower.indexOf(p)
            if (idx >= 0) {
                val c = raw.substring(idx + p.length).trim()
                if (c.isNotEmpty()) return c.take(200)
            }
        }
        return null
    }

    private fun parseWhatsAppDraft(raw: String): Pair<String, String>? {
        val m = Regex("^whatsapp\\s+([^:]+):\\s*(.+)$", RegexOption.IGNORE_CASE).find(raw) ?: return null
        val r = m.groupValues[1].trim()
        val b = m.groupValues[2].trim()
        return if (r.isNotEmpty() && b.isNotEmpty()) r to b else null
    }

    private fun parseMessageDraft(raw: String): Pair<String, String>? {
        val m = Regex("^(?:message|sms|send message to)\\s+([^:]+):\\s*(.+)$", RegexOption.IGNORE_CASE).find(raw) ?: return null
        val r = m.groupValues[1].trim()
        val b = m.groupValues[2].trim()
        return if (r.isNotEmpty() && b.isNotEmpty()) r to b else null
    }

    private fun parseCallOrDial(lower: String, raw: String): Pair<String, Boolean>? {
        val direct = lower.startsWith("call ")
        val dial = lower.startsWith("dial ")
        if (!direct && !dial) return null
        val target = raw.substring(5).trim()
        val digitsOnly = target.filter { it.isDigit() || it == '+' }
        return if (digitsOnly.length >= 3) digitsOnly to direct else null
    }

    private fun parseOpenAppQuery(raw: String, lower: String): String? {
        val starts = listOf("open ", "launch ", "start ", "chalao ")
        for (p in starts) {
            if (lower.startsWith(p)) return raw.substring(p.length).trim().takeIf { it.isNotEmpty() }
        }
        val ends = listOf(" kholo", " chalao", " open karo", " खोलो", " चलाओ")
        for (s in ends) {
            if (lower.endsWith(s)) return raw.dropLast(s.length).trim().takeIf { it.isNotEmpty() }
        }
        return null
    }

    internal fun fuzzyMatchApp(query: String, apps: List<InstalledAppInfo>): InstalledAppInfo? {
        val q = query.trim().lowercase().replace(Regex("[^a-z0-9]"), "")
        if (q.isEmpty()) return null
        apps.firstOrNull {
            it.label.lowercase().replace(Regex("[^a-z0-9]"), "") == q ||
                it.packageName.equals(query.trim(), true)
        }?.let { return it }
        apps.firstOrNull {
            it.label.lowercase().replace(Regex("[^a-z0-9]"), "").contains(q)
        }?.let { return it }
        return apps.minByOrNull { levenshtein(q, it.label.lowercase().replace(Regex("[^a-z0-9]"), "")) }
            ?.takeIf { levenshtein(q, it.label.lowercase().replace(Regex("[^a-z0-9]"), "")) <= 2 }
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }

    private fun formatDuration(totalSeconds: Long): String {
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return buildString {
            if (h > 0) append("${h}h ")
            if (m > 0) append("${m}m ")
            if (s > 0 || isEmpty()) append("${s}s")
        }.trim()
    }

    private fun localized(tag: String, en: String, hi: String, hinglish: String): String = when {
        tag.startsWith("hi-Latn", true) -> hinglish
        tag.startsWith("hi", true) -> hi
        else -> en
    }

    companion object {
        private val GREETINGS = setOf("hi", "hello", "hey", "namaste", "namaskar", "नमस्ते", "हेलो")
        private val HELP_WORDS = setOf("help", "commands", "madad", "मदद", "?")
        private val FLASHLIGHT_REGEX = Regex("\\b(torch|flashlight|flash light|light)\\b")
        private val DEVICE_STATUS_REGEX = Regex("\\b(device status|system status|device info|ram|storage|memory)\\b")
        private val BATTERY_REGEX = Regex("\\b(battery|charging)\\b")
        private val EXACT_TIME_DATE_WORDS = setOf(
            "time", "date", "day", "clock", "samay", "tareekh", "समय", "तारीख"
        )
        private val TIME_DATE_PHRASES = listOf(
            "what time", "what is the time", "current time", "show time", "tell me the time",
            "time kya", "time batao", "kitna baja", "kitne baje", "samay kya", "samay batao",
            "what date", "today's date", "todays date", "show date", "aaj ki date", "aaj ki tareekh",
            "what day is", "today's day", "aaj kya din", "aaj kaunsa din", "समय क्या", "तारीख क्या"
        )
        private val TIMER_KEYWORDS = listOf("timer", "countdown", "टाइमर")
        private val CRITICAL_KEYWORDS = listOf(
            "pay ", "payment", "upi", "transfer money", "send money", "buy ", "purchase",
            "delete account", "factory reset", "wipe phone", "change password", "disable security",
            "shutdown", "shut down", "power off",
            "पैसे भेजो", "पेमेंट", "अकाउंट डिलीट", "पासवर्ड बदलो"
        )
    }
}

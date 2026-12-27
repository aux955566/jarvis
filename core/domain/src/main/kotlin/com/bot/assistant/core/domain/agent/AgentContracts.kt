package com.bot.assistant.core.domain.agent

/** One-shot LLM call. Returns null when no model is available or generation failed. */
fun interface LlmCompleter {
    suspend fun complete(system: String, user: String, maxTokens: Int): String?
}

data class ScreenElement(
    val id: Int,
    val label: String,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val password: Boolean = false
)

data class ScreenSnapshot(val packageName: String, val elements: List<ScreenElement>)

enum class GlobalKey { BACK, HOME, RECENTS, NOTIFICATIONS }

/** Implemented by the Android AccessibilityService. Faked in unit tests. */
interface DeviceController {
    fun isLocked(): Boolean
    suspend fun snapshot(): ScreenSnapshot?
    suspend fun tap(element: ScreenElement): Boolean
    suspend fun type(element: ScreenElement, text: String): Boolean
    suspend fun scroll(down: Boolean): Boolean
    /** Keyboard Enter / Search on a text field (Android 11+). */
    suspend fun enter(element: ScreenElement): Boolean
    suspend fun press(key: GlobalKey): Boolean
    suspend fun openApp(name: String): Boolean
    /** Package that [openApp] would launch for [name], or null when unknown. */
    fun resolvePackage(name: String): String?
    /** Shows an Allow / Deny prompt on top of the current app. Timeout counts as Deny. */
    suspend fun confirm(message: String): Boolean
}

enum class StepStatus { DONE, FAILED, NEEDS_APPROVAL, STOPPED, NOT_HANDLED }

data class StepResult(val status: StepStatus, val message: String)

/** Sub-agent that runs one natural-language goal. */
fun interface SubAgent {
    suspend fun run(goal: String, originalRequest: String): StepResult
}

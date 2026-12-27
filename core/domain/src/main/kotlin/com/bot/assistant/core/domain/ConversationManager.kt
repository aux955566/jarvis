package com.bot.assistant.core.domain

import java.time.Duration
import java.time.Instant

enum class ConversationPhase {
    IDLE,
    WAKE_WORD_STANDBY,
    LISTENING,
    PROCESSING,
    SPEAKING,
    AWAITING_CONFIRMATION
}

data class ConversationSnapshot(
    val phase: ConversationPhase = ConversationPhase.IDLE,
    val wakeWordEnabled: Boolean = false,
    val lastTranscript: String = "",
    val lastResponse: String = "",
    val pendingProposalId: String? = null,
    val lastActivityAt: Instant? = null,
    val inactivityTimeout: Duration = Duration.ofSeconds(15),
    val deviceLocked: Boolean = false
)

sealed interface ConversationEvent {
    data object WakeWordResponse : ConversationEvent
    data object StartListening : ConversationEvent
    data object StopListening : ConversationEvent
    data object InterruptSpeech : ConversationEvent
    data object CancelActiveAction : ConversationEvent
    data object ConfirmedPendingAction : ConversationEvent
    data class RejectUncertainConfirmation(val reason: String) : ConversationEvent
    data class ProcessUserText(val text: String, val confidence: Float = 1.0f) : ConversationEvent
    data object ReturnedToIdleByTimeout : ConversationEvent
}

/**
 * Pure Kotlin state machine for JARVIS voice and text conversation flow.
 * Enforces cancellation phrases, barge-in interruption, inactivity timeout,
 * and strict affirmative-only confirmation (never accepts silence or uncertain speech),
 * while allowing a brand-new user command to cleanly supersede a stale pending proposal.
 */
class ConversationManager(
    val inactivityTimeout: Duration = Duration.ofSeconds(15),
    val minConfirmationConfidence: Float = 0.80f
) {
    var snapshot: ConversationSnapshot = ConversationSnapshot(inactivityTimeout = inactivityTimeout)
        private set

    fun onWakeWordDetected(now: Instant): ConversationEvent {
        if (!snapshot.wakeWordEnabled) {
            return ConversationEvent.StopListening
        }
        snapshot = snapshot.copy(
            phase = ConversationPhase.LISTENING,
            lastResponse = WAKE_WORD_RESPONSE,
            lastActivityAt = now
        )
        return ConversationEvent.WakeWordResponse
    }

    fun onManualMicButtonPressed(now: Instant): ConversationEvent {
        if (snapshot.phase == ConversationPhase.SPEAKING) {
            snapshot = snapshot.copy(phase = ConversationPhase.LISTENING, lastActivityAt = now)
            return ConversationEvent.InterruptSpeech
        }
        snapshot = snapshot.copy(phase = ConversationPhase.LISTENING, lastActivityAt = now)
        return ConversationEvent.StartListening
    }

    fun onStopListeningPressed(now: Instant): ConversationEvent {
        val nextPhase = if (snapshot.wakeWordEnabled) {
            ConversationPhase.WAKE_WORD_STANDBY
        } else {
            ConversationPhase.IDLE
        }
        snapshot = snapshot.copy(
            phase = nextPhase,
            lastResponse = STOP_LISTENING_RESPONSE,
            lastActivityAt = now
        )
        return ConversationEvent.StopListening
    }

    fun onSpeechOutputStarted(text: String, now: Instant) {
        snapshot = snapshot.copy(
            phase = ConversationPhase.SPEAKING,
            lastResponse = text,
            lastActivityAt = now
        )
    }

    fun onSpeechOutputFinished(now: Instant) {
        val nextPhase = when {
            snapshot.pendingProposalId != null -> ConversationPhase.AWAITING_CONFIRMATION
            snapshot.wakeWordEnabled -> ConversationPhase.WAKE_WORD_STANDBY
            else -> ConversationPhase.IDLE
        }
        snapshot = snapshot.copy(phase = nextPhase, lastActivityAt = now)
    }

    fun onInterruptSpeech(now: Instant): ConversationEvent {
        val nextPhase = if (snapshot.pendingProposalId != null) {
            ConversationPhase.AWAITING_CONFIRMATION
        } else if (snapshot.wakeWordEnabled) {
            ConversationPhase.WAKE_WORD_STANDBY
        } else {
            ConversationPhase.IDLE
        }
        snapshot = snapshot.copy(phase = nextPhase, lastActivityAt = now)
        return ConversationEvent.InterruptSpeech
    }

    fun setWakeWordEnabled(enabled: Boolean, now: Instant) {
        val nextPhase = when {
            !enabled && snapshot.phase == ConversationPhase.WAKE_WORD_STANDBY -> ConversationPhase.IDLE
            enabled && snapshot.phase == ConversationPhase.IDLE -> ConversationPhase.WAKE_WORD_STANDBY
            else -> snapshot.phase
        }
        snapshot = snapshot.copy(wakeWordEnabled = enabled, phase = nextPhase, lastActivityAt = now)
    }

    fun setDeviceLocked(locked: Boolean) {
        snapshot = snapshot.copy(deviceLocked = locked)
    }

    fun setPendingProposal(proposalId: String?, now: Instant) {
        val nextPhase = when {
            proposalId != null -> ConversationPhase.AWAITING_CONFIRMATION
            snapshot.wakeWordEnabled -> ConversationPhase.WAKE_WORD_STANDBY
            else -> ConversationPhase.IDLE
        }
        snapshot = snapshot.copy(
            pendingProposalId = proposalId,
            phase = nextPhase,
            lastActivityAt = now
        )
    }

    fun checkInactivityTimeout(now: Instant): ConversationEvent? {
        val last = snapshot.lastActivityAt ?: return null
        if (snapshot.phase != ConversationPhase.LISTENING &&
            snapshot.phase != ConversationPhase.AWAITING_CONFIRMATION
        ) {
            return null
        }
        if (Duration.between(last, now) >= inactivityTimeout) {
            val nextPhase = if (snapshot.wakeWordEnabled) {
                ConversationPhase.WAKE_WORD_STANDBY
            } else {
                ConversationPhase.IDLE
            }
            snapshot = snapshot.copy(
                phase = nextPhase,
                pendingProposalId = null,
                lastActivityAt = now
            )
            return ConversationEvent.ReturnedToIdleByTimeout
        }
        return null
    }

    /**
     * Handles an utterance from either typed input or offline STT.
     * - Recognizes standalone "cancel", "stop", "rehne do" immediately.
     * - Treats silence, noise, vague affirmatives, or uncertain STT (< minConfirmationConfidence) as NEVER confirming.
     * - Allows a brand-new unrelated command to supersede an unanswered pending proposal so users are never stuck.
     */
    fun onUserUtterance(
        text: String,
        confidence: Float,
        isFromSpeech: Boolean,
        now: Instant
    ): ConversationEvent {
        val trimmed = text.trim()
        snapshot = snapshot.copy(lastTranscript = trimmed, lastActivityAt = now)

        if (trimmed.isEmpty()) {
            return if (snapshot.pendingProposalId != null) {
                ConversationEvent.RejectUncertainConfirmation("Silence cannot confirm an action.")
            } else {
                onStopListeningPressed(now)
            }
        }

        if (isCancellationPhrase(trimmed)) {
            val hadPending = snapshot.pendingProposalId != null
            snapshot = snapshot.copy(
                pendingProposalId = null,
                phase = if (snapshot.wakeWordEnabled) ConversationPhase.WAKE_WORD_STANDBY else ConversationPhase.IDLE,
                lastResponse = if (hadPending) "Action cancel kar diya hai." else STOP_LISTENING_RESPONSE
            )
            return if (hadPending) {
                ConversationEvent.CancelActiveAction
            } else {
                ConversationEvent.StopListening
            }
        }

        if (snapshot.pendingProposalId != null && snapshot.phase == ConversationPhase.AWAITING_CONFIRMATION) {
            if (isClearAffirmative(trimmed)) {
                if (isFromSpeech && confidence < minConfirmationConfidence) {
                    return ConversationEvent.RejectUncertainConfirmation(
                        "Voice recognition uncertain (confidence=${"%.2f".format(confidence)}). Kripya dobara boliye ya screen par tap karein."
                    )
                }
                return ConversationEvent.ConfirmedPendingAction
            }
            if (isAmbiguousConfirmationAttempt(trimmed)) {
                return ConversationEvent.RejectUncertainConfirmation(
                    "Confirmation unclear. Kripya 'haan confirm' boliye ya Approve tap karein; cancel ke liye 'rehne do' boliye."
                )
            }
            // A distinct new command supersedes the stale pending proposal instead of trapping the user.
            snapshot = snapshot.copy(pendingProposalId = null, phase = ConversationPhase.PROCESSING)
            return ConversationEvent.ProcessUserText(trimmed, confidence)
        }

        snapshot = snapshot.copy(phase = ConversationPhase.PROCESSING)
        return ConversationEvent.ProcessUserText(trimmed, confidence)
    }

    /**
     * Redacts sensitive spoken replies when the lock screen is active.
     */
    fun filterSpeechForLockScreen(fullText: String, containsPrivateData: Boolean): String {
        return if (snapshot.deviceLocked && containsPrivateData) {
            "Phone locked hai. Private details dekhne ke liye pehle unlock karein."
        } else {
            fullText
        }
    }

    companion object {
        const val WAKE_WORD_RESPONSE = "Ji, boliye."
        const val STOP_LISTENING_RESPONSE = "Listening band kar di hai."

        private val EXACT_CANCEL_PHRASES = setOf(
            "cancel", "cancel it", "cancel action", "cancel karo",
            "stop", "stop listening", "stop it", "stop jarvis",
            "rehne do", "rahne do", "band karo", "listening band karo",
            "ruko", "mat karo", "nahi", "no", "abort",
            "रद्द करो", "बंद करो", "रहने दो", "रुको", "नहीं"
        )

        private val CLEAR_AFFIRMATIVES = setOf(
            "yes confirm", "confirm", "haan confirm", "ha confirm", "haan kar do",
            "haan bhej do", "bhej do", "approve", "yes approve", "हाँ पुष्टि", "भेज दो", "कर दो"
        )

        private val AMBIGUOUS_CONFIRMATION_WORDS = setOf(
            "maybe", "okay", "ok", "haan", "ha", "yes", "yeah", "yup", "sure",
            "probably", "shayad", "theek hai", "thik hai", "maybe okay", "ok maybe",
            "hmm", "uh", "um", "achha", "accha"
        )

        fun isCancellationPhrase(text: String): Boolean {
            val normalized = text.trim().lowercase().replace(Regex("[^a-z\\u0900-\\u097f\\s]"), "").replace(Regex("\\s+"), " ").trim()
            return normalized in EXACT_CANCEL_PHRASES
        }

        fun isClearAffirmative(text: String): Boolean {
            val lower = text.trim().lowercase().replace(Regex("[^a-z\\u0900-\\u097f\\s]"), "").replace(Regex("\\s+"), " ").trim()
            return lower in CLEAR_AFFIRMATIVES
        }

        fun isAmbiguousConfirmationAttempt(text: String): Boolean {
            val normalized = text.trim().lowercase().replace(Regex("[^a-z\\u0900-\\u097f\\s]"), "").replace(Regex("\\s+"), " ").trim()
            if (normalized in AMBIGUOUS_CONFIRMATION_WORDS) return true
            val tokens = normalized.split(" ").filter { it.isNotBlank() }
            return tokens.isNotEmpty() && tokens.size <= 3 && tokens.all { it in AMBIGUOUS_CONFIRMATION_WORDS }
        }
    }
}

package com.bot.assistant.core.security

import com.bot.assistant.core.domain.ActionProposal
import com.bot.assistant.core.domain.ApprovalGrant
import com.bot.assistant.core.domain.ConversationManager
import java.time.Instant

/**
 * High-level approval engine wrapping deterministic [ApprovalPolicy].
 * Adds strict voice-confirmation rules:
 * - Never treats silence, noise, or uncertain speech recognition as approval.
 * - Requires clear affirmative response bound to the immediately preceding proposal.
 * - Recognizes "cancel", "stop", and "rehne do" as immediate denial.
 */
object ApprovalEngine {
    const val MIN_SPEECH_CONFIRMATION_CONFIDENCE = 0.80f

    sealed interface SpeechApprovalOutcome {
        data class Approved(val grant: ApprovalGrant) : SpeechApprovalOutcome
        data class Cancelled(val reason: String) : SpeechApprovalOutcome
        data class Rejected(val reason: String) : SpeechApprovalOutcome
    }

    fun evaluateExecution(
        proposal: ActionProposal,
        grant: ApprovalGrant?,
        now: Instant,
        currentParameterDigest: String,
        optedInLowRiskActions: Set<String> = emptySet(),
        consumedProposalIds: Set<String> = emptySet(),
        deviceLocked: Boolean = false
    ): PolicyDecision = ApprovalPolicy.evaluate(
        proposal = proposal,
        grant = grant,
        now = now,
        currentParameterDigest = currentParameterDigest,
        optedInLowRiskActions = optedInLowRiskActions,
        consumedProposalIds = consumedProposalIds,
        deviceLocked = deviceLocked
    )

    fun evaluateSpokenConfirmation(
        proposal: ActionProposal,
        spokenText: String,
        speechConfidence: Float,
        now: Instant,
        isHighRiskSecondStepConfirmed: Boolean = false
    ): SpeechApprovalOutcome {
        if (ApprovalPolicy.isCriticalBlocked(proposal)) {
            return SpeechApprovalOutcome.Rejected(
                "CRITICAL action is permanently blocked and cannot be confirmed by voice."
            )
        }
        val trimmed = PromptInjectionGuard.sanitizeText(spokenText)
        if (trimmed.isEmpty()) {
            return SpeechApprovalOutcome.Rejected("Silence cannot authorize an action.")
        }
        if (ConversationManager.isCancellationPhrase(trimmed)) {
            return SpeechApprovalOutcome.Cancelled("Action cancelled by user voice command.")
        }
        if (now.isAfter(proposal.expiresAt)) {
            return SpeechApprovalOutcome.Rejected("Proposal expired; please request a fresh action.")
        }
        if (speechConfidence < MIN_SPEECH_CONFIRMATION_CONFIDENCE) {
            return SpeechApprovalOutcome.Rejected(
                "Uncertain speech recognition (${"%.2f".format(speechConfidence)}). Please speak clearly or tap Approve on screen."
            )
        }
        if (!ConversationManager.isClearAffirmative(trimmed)) {
            return SpeechApprovalOutcome.Rejected(
                "Confirmation was not a clear affirmative. Say 'haan confirm' to proceed or 'rehne do' to cancel."
            )
        }
        val grant = ApprovalPolicy.createGrant(
            proposal = proposal,
            now = now,
            secondStepConfirmed = isHighRiskSecondStepConfirmed
        )
        return SpeechApprovalOutcome.Approved(grant)
    }
}

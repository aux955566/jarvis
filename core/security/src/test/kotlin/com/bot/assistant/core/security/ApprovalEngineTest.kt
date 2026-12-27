package com.bot.assistant.core.security

import com.bot.assistant.core.domain.ActionProposal
import com.bot.assistant.core.domain.ActionType
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ApprovalEngineTest {
    private val now = Instant.parse("2026-12-26T12:00:00Z")

    private fun proposal(type: ActionType = ActionType.OPEN_APP) = ActionProposal(
        id = "p-voice-1",
        actionType = type.wireName,
        target = "Calculator",
        summary = "Open Calculator",
        parameters = mapOf("package_name" to "com.android.calculator2"),
        risk = type.baseRisk,
        disclosure = "Launches selected app.",
        createdAt = now,
        expiresAt = now.plusSeconds(60)
    )

    @Test
    fun rejectsSilenceAndUncertainSpeech() {
        val p = proposal()
        assertTrue(ApprovalEngine.evaluateSpokenConfirmation(p, "", 1.0f, now) is ApprovalEngine.SpeechApprovalOutcome.Rejected)
        assertTrue(ApprovalEngine.evaluateSpokenConfirmation(p, "haan confirm", 0.60f, now) is ApprovalEngine.SpeechApprovalOutcome.Rejected)
        assertTrue(ApprovalEngine.evaluateSpokenConfirmation(p, "hmm", 0.99f, now) is ApprovalEngine.SpeechApprovalOutcome.Rejected)
    }

    @Test
    fun cancelsOnRehneDoAndApprovesClearHighConfidence() {
        val p = proposal()
        assertTrue(ApprovalEngine.evaluateSpokenConfirmation(p, "rehne do", 0.9f, now) is ApprovalEngine.SpeechApprovalOutcome.Cancelled)
        assertTrue(ApprovalEngine.evaluateSpokenConfirmation(p, "haan confirm", 0.92f, now) is ApprovalEngine.SpeechApprovalOutcome.Approved)
    }

    @Test
    fun criticalAndExpiredCannotBeConfirmedByVoice() {
        val critical = proposal(ActionType.BLOCKED_CRITICAL)
        assertTrue(ApprovalEngine.evaluateSpokenConfirmation(critical, "haan confirm", 0.99f, now) is ApprovalEngine.SpeechApprovalOutcome.Rejected)

        val p = proposal()
        assertTrue(ApprovalEngine.evaluateSpokenConfirmation(p, "haan confirm", 0.99f, now.plusSeconds(61)) is ApprovalEngine.SpeechApprovalOutcome.Rejected)
    }
}

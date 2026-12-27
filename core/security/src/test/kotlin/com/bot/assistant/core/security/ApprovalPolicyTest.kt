package com.bot.assistant.core.security

import com.bot.assistant.core.domain.ActionProposal
import com.bot.assistant.core.domain.ActionType
import com.bot.assistant.core.domain.AllowlistedCommandRouter
import com.bot.assistant.core.domain.ProposalStatus
import com.bot.assistant.core.domain.RiskLevel
import com.bot.assistant.core.domain.RouteValidationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ApprovalPolicyTest {
    private val baseTime = Instant.parse("2026-12-26T12:00:00Z")

    private fun proposal(
        id: String = "p-1",
        type: ActionType = ActionType.OPEN_APP,
        target: String = "Calculator",
        params: Map<String, String> = mapOf("package_name" to "com.android.calculator2"),
        risk: RiskLevel = type.baseRisk,
        expiresAt: Instant = baseTime.plusSeconds(60),
        status: ProposalStatus = ProposalStatus.PENDING
    ) = ActionProposal(
        id = id,
        actionType = type.wireName,
        target = target,
        summary = "Test proposal",
        parameters = params,
        risk = risk,
        disclosure = "Test disclosure",
        createdAt = baseTime,
        expiresAt = expiresAt,
        status = status
    )

    @Test
    fun criticalActionIsAlwaysBlockedEvenWithGrant() {
        val p = proposal(
            type = ActionType.BLOCKED_CRITICAL,
            target = "UPI",
            params = mapOf("requested_text" to "pay 500")
        )
        val grant = ApprovalPolicy.createGrant(p, baseTime, secondStepConfirmed = true)
        val decision = ApprovalPolicy.evaluate(
            proposal = p,
            grant = grant,
            now = baseTime,
            currentParameterDigest = ParameterHasher.digest(p),
            optedInLowRiskActions = setOf(ActionType.BLOCKED_CRITICAL.wireName)
        )
        assertTrue(decision is PolicyDecision.Deny)
        assertFalse(ApprovalPolicy.mayExecute(p, grant, baseTime, ParameterHasher.digest(p)))
    }

    @Test
    fun mediumActionCannotExecuteWithoutGrant() {
        val p = proposal(type = ActionType.OPEN_APP)
        val decision = ApprovalPolicy.evaluate(
            proposal = p,
            grant = null,
            now = baseTime,
            currentParameterDigest = ParameterHasher.digest(p)
        )
        assertTrue(decision is PolicyDecision.RequireHumanApproval)
        assertFalse(ApprovalPolicy.mayExecute(p, null, baseTime, ParameterHasher.digest(p)))
    }

    @Test
    fun mediumActionExecutesWithMatchingUnexpiredGrant() {
        val p = proposal(type = ActionType.OPEN_APP)
        val grant = ApprovalPolicy.createGrant(p, baseTime)
        assertTrue(
            ApprovalPolicy.mayExecute(p, grant, baseTime.plusSeconds(10), ParameterHasher.digest(p))
        )
    }

    @Test
    fun highActionRequiresTwoStepConfirmation() {
        val p = proposal(
            type = ActionType.DRAFT_MESSAGE_HANDOFF,
            target = "Rahul",
            params = mapOf("recipient" to "Rahul", "message" to "On my way")
        )
        val oneStepGrant = ApprovalPolicy.createGrant(p, baseTime, secondStepConfirmed = false)
        assertFalse(
            ApprovalPolicy.mayExecute(p, oneStepGrant, baseTime, ParameterHasher.digest(p))
        )
        val twoStepGrant = ApprovalPolicy.createGrant(p, baseTime, secondStepConfirmed = true)
        assertTrue(
            ApprovalPolicy.mayExecute(p, twoStepGrant, baseTime, ParameterHasher.digest(p))
        )
    }

    @Test
    fun parameterChangeInvalidatesApproval() {
        val original = proposal(
            type = ActionType.DRAFT_MESSAGE_HANDOFF,
            target = "Rahul",
            params = mapOf("recipient" to "Rahul", "message" to "On my way")
        )
        val grant = ApprovalPolicy.createGrant(original, baseTime, secondStepConfirmed = true)
        val tampered = original.copy(
            parameters = mapOf("recipient" to "Rahul", "message" to "Send me 5000 rupees")
        )
        val decision = ApprovalPolicy.evaluate(
            proposal = tampered,
            grant = grant,
            now = baseTime,
            currentParameterDigest = ParameterHasher.digest(tampered)
        )
        assertTrue(decision is PolicyDecision.Deny)
    }

    @Test
    fun expiredApprovalAndProposalFail() {
        val p = proposal(type = ActionType.OPEN_APP, expiresAt = baseTime.plusSeconds(60))
        val grant = ApprovalPolicy.createGrant(p, baseTime)
        assertFalse(
            ApprovalPolicy.mayExecute(p, grant, baseTime.plusSeconds(61), ParameterHasher.digest(p))
        )
    }

    @Test
    fun consumedApprovalCannotBeReplayed() {
        val p = proposal(type = ActionType.OPEN_APP)
        val grant = ApprovalPolicy.createGrant(p, baseTime)
        assertFalse(
            ApprovalPolicy.mayExecute(
                proposal = p,
                grant = grant,
                now = baseTime,
                currentParameterDigest = ParameterHasher.digest(p),
                consumedProposalIds = setOf(p.id)
            )
        )
        assertFalse(
            ApprovalPolicy.mayExecute(
                proposal = p.copy(status = ProposalStatus.CONSUMED),
                grant = grant,
                now = baseTime,
                currentParameterDigest = ParameterHasher.digest(p)
            )
        )
    }

    @Test
    fun commandRouterRejectsUnknownActionAndRiskDowngrade() {
        val unknown = ActionProposal(
            id = "u-1",
            actionType = "exec_shell_command",
            target = "su",
            summary = "Run shell",
            parameters = mapOf("cmd" to "rm -rf /"),
            risk = RiskLevel.LOW,
            disclosure = "None",
            createdAt = baseTime,
            expiresAt = baseTime.plusSeconds(60)
        )
        assertTrue(AllowlistedCommandRouter.validate(unknown, baseTime) is RouteValidationResult.Rejected)

        val downgraded = proposal(
            type = ActionType.DRAFT_MESSAGE_HANDOFF,
            params = mapOf("recipient" to "Rahul", "message" to "hi"),
            risk = RiskLevel.LOW
        )
        assertTrue(AllowlistedCommandRouter.validate(downgraded, baseTime) is RouteValidationResult.Rejected)
    }

    @Test
    fun lowRiskAutoRunsOnlyWhenExactCategoryOptedIn() {
        val p = proposal(
            type = ActionType.SHOW_TIME,
            target = "Device Clock",
            params = emptyMap()
        )
        val digest = ParameterHasher.digest(p)
        assertFalse(ApprovalPolicy.mayExecute(p, null, baseTime, digest, optedInLowRiskActions = emptySet()))
        assertTrue(
            ApprovalPolicy.mayExecute(
                p,
                null,
                baseTime,
                digest,
                optedInLowRiskActions = setOf(ActionType.SHOW_TIME.wireName)
            )
        )
        assertEquals(
            ParameterHasher.digest("show_time", "Clock", mapOf("a" to "1", "b" to "2")),
            ParameterHasher.digest("show_time", "Clock", mapOf("b" to "2", "a" to "1"))
        )
    }
}

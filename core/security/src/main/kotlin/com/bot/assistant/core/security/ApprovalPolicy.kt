package com.bot.assistant.core.security

import com.bot.assistant.core.domain.ActionProposal
import com.bot.assistant.core.domain.ActionType
import com.bot.assistant.core.domain.AllowlistedCommandRouter
import com.bot.assistant.core.domain.ApprovalGrant
import com.bot.assistant.core.domain.ProposalStatus
import com.bot.assistant.core.domain.RiskLevel
import com.bot.assistant.core.domain.RouteValidationResult
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant

/**
 * Produces a collision-resistant SHA-256 digest bound to the exact action type,
 * target, and sorted parameters. Any modification invalidates existing approvals.
 */
object ParameterHasher {
    fun digest(proposal: ActionProposal): String =
        digest(proposal.actionType, proposal.target, proposal.parameters)

    fun digest(actionType: String, target: String, parameters: Map<String, String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        updateLengthPrefixed(md, actionType.trim().lowercase())
        updateLengthPrefixed(md, target)
        val sortedEntries = parameters.entries.sortedBy { it.key }
        updateLengthPrefixed(md, sortedEntries.size.toString())
        for ((k, v) in sortedEntries) {
            updateLengthPrefixed(md, k)
            updateLengthPrefixed(md, v)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun updateLengthPrefixed(md: MessageDigest, value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        md.update("${bytes.size}:".toByteArray(StandardCharsets.UTF_8))
        md.update(bytes)
        md.update(";".toByteArray(StandardCharsets.UTF_8))
    }
}

sealed interface PolicyDecision {
    data object Allow : PolicyDecision
    data class RequireHumanApproval(val requiresTwoStep: Boolean, val reason: String) : PolicyDecision
    data class Deny(val reason: String) : PolicyDecision
}

/**
 * Deterministic, fail-closed policy engine.
 * LLMs or rules may only produce ActionProposals; only this code authorizes execution.
 */
object ApprovalPolicy {
    fun isCriticalBlocked(proposal: ActionProposal): Boolean =
        proposal.risk == RiskLevel.CRITICAL ||
            ActionType.fromWireName(proposal.actionType) == ActionType.BLOCKED_CRITICAL

    fun requiresApproval(proposal: ActionProposal, optedInLowRiskActions: Set<String>): Boolean =
        when (proposal.risk) {
            RiskLevel.LOW -> proposal.actionType.lowercase() !in optedInLowRiskActions.map { it.lowercase() }.toSet()
            RiskLevel.MEDIUM, RiskLevel.HIGH, RiskLevel.CRITICAL -> true
        }

    fun evaluate(
        proposal: ActionProposal,
        grant: ApprovalGrant?,
        now: Instant,
        currentParameterDigest: String,
        optedInLowRiskActions: Set<String> = emptySet(),
        consumedProposalIds: Set<String> = emptySet(),
        deviceLocked: Boolean = false
    ): PolicyDecision {
        // 1. Validate against allowlist and schema first (fail closed).
        when (val route = AllowlistedCommandRouter.validate(proposal, now)) {
            is RouteValidationResult.Rejected -> return PolicyDecision.Deny(route.reason)
            is RouteValidationResult.Valid -> Unit
        }

        // 2. Always block critical actions regardless of grants or opt-ins.
        if (isCriticalBlocked(proposal)) {
            return PolicyDecision.Deny(
                "CRITICAL action is permanently blocked. Please complete this manually in the official app."
            )
        }

        // 2b. Validate URL and package-name safety for sensitive intents.
        val actionType = ActionType.fromWireName(proposal.actionType)
        if (actionType == ActionType.OPEN_URL) {
            val rawUrl = proposal.parameters["url"].orEmpty()
            if (PromptInjectionGuard.validateSafeUrl(rawUrl) == null) {
                return PolicyDecision.Deny("Blocked unsafe or malformed URL scheme.")
            }
        }
        if (actionType == ActionType.OPEN_APP) {
            val pkg = proposal.parameters["package_name"].orEmpty()
            if (pkg.isNotBlank() && !PromptInjectionGuard.isValidPackageName(pkg)) {
                return PolicyDecision.Deny("Blocked invalid Android package identifier.")
            }
        }

        // 2c. Lock-screen protection: never execute MEDIUM or HIGH actions while the device is locked.
        if (deviceLocked && proposal.risk != RiskLevel.LOW) {
            return PolicyDecision.Deny(
                "Phone locked hai. ${proposal.risk.name} risk action run karne ke liye pehle screen unlock karein."
            )
        }

        // 3. Reject non-pending or already-consumed proposals.
        if (proposal.id in consumedProposalIds || proposal.status == ProposalStatus.CONSUMED) {
            return PolicyDecision.Deny("Approval has already been consumed (one-time use).")
        }
        if (proposal.status != ProposalStatus.PENDING && proposal.status != ProposalStatus.APPROVED) {
            return PolicyDecision.Deny("Proposal status '${proposal.status}' cannot execute.")
        }

        // 4. Enforce proposal expiry.
        if (now.isAfter(proposal.expiresAt)) {
            return PolicyDecision.Deny("Proposal has expired.")
        }

        // 5. Low risk check: may auto-run only if exact category opted in.
        if (!requiresApproval(proposal, optedInLowRiskActions)) {
            return PolicyDecision.Allow
        }

        // 6. Human approval grant is required for MEDIUM/HIGH (and non-opted-in LOW).
        if (grant == null) {
            return PolicyDecision.RequireHumanApproval(
                requiresTwoStep = proposal.risk == RiskLevel.HIGH,
                reason = "Explicit user approval required for ${proposal.risk} risk action."
            )
        }
        if (grant.proposalId != proposal.id) {
            return PolicyDecision.Deny("Approval grant does not match proposal ID.")
        }
        if (now.isAfter(grant.expiresAt)) {
            return PolicyDecision.Deny("Approval grant has expired.")
        }
        if (grant.parameterDigest != currentParameterDigest) {
            return PolicyDecision.Deny("Action parameters changed after approval; re-approval required.")
        }
        if (proposal.risk == RiskLevel.HIGH && !grant.secondStepConfirmed) {
            return PolicyDecision.RequireHumanApproval(
                requiresTwoStep = true,
                reason = "HIGH risk action requires two-step confirmation of exact target and content."
            )
        }
        return PolicyDecision.Allow
    }

    fun mayExecute(
        proposal: ActionProposal,
        grant: ApprovalGrant?,
        now: Instant,
        currentParameterDigest: String,
        optedInLowRiskActions: Set<String> = emptySet(),
        consumedProposalIds: Set<String> = emptySet(),
        deviceLocked: Boolean = false
    ): Boolean = evaluate(
        proposal = proposal,
        grant = grant,
        now = now,
        currentParameterDigest = currentParameterDigest,
        optedInLowRiskActions = optedInLowRiskActions,
        consumedProposalIds = consumedProposalIds,
        deviceLocked = deviceLocked
    ) is PolicyDecision.Allow

    fun createGrant(
        proposal: ActionProposal,
        now: Instant,
        secondStepConfirmed: Boolean = false
    ): ApprovalGrant {
        val digest = ParameterHasher.digest(proposal)
        val grantExpiry = if (proposal.expiresAt.isBefore(now.plusSeconds(60))) {
            proposal.expiresAt
        } else {
            now.plusSeconds(60)
        }
        return ApprovalGrant(
            proposalId = proposal.id,
            parameterDigest = digest,
            approvedAt = now,
            expiresAt = grantExpiry,
            secondStepConfirmed = secondStepConfirmed
        )
    }
}

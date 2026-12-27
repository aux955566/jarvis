package com.bot.assistant.core.ai

import com.bot.assistant.core.domain.ActionProposal
import com.bot.assistant.core.domain.ActionType
import com.bot.assistant.core.domain.AllowlistedCommandRouter
import com.bot.assistant.core.domain.RouteValidationResult
import com.bot.assistant.core.security.PromptInjectionGuard
import java.time.Instant

/**
 * Strict parser for structured action proposals coming from untrusted text / LLMs.
 * Expects exact single-line envelope:
 *   ACTION:<wire_name>|TARGET:<target>|SUMMARY:<summary>|KEY=VALUE;KEY2=VALUE2
 * Never evaluates code, shell commands, or free-form instructions.
 */
object StructuredActionParser {
    private const val MAX_RAW_LENGTH = 1024

    sealed interface ParseOutcome {
        data class Parsed(val proposal: ActionProposal) : ParseOutcome
        data class Rejected(val reason: String) : ParseOutcome
    }

    fun parseProposal(
        rawOutput: String,
        proposalId: String,
        now: Instant
    ): ParseOutcome {
        val trimmed = PromptInjectionGuard.sanitizeText(rawOutput)
        if (trimmed.isEmpty() || trimmed.length > MAX_RAW_LENGTH) {
            return ParseOutcome.Rejected("Proposal output empty or exceeds max length.")
        }
        PromptInjectionGuard.inspectModelActionLine(trimmed)?.let { rejection ->
            return ParseOutcome.Rejected(rejection)
        }
        if (!trimmed.startsWith("ACTION:")) {
            return ParseOutcome.Rejected("Malformed proposal: missing ACTION prefix.")
        }

        val sections = trimmed.split("|")
        if (sections.size < 3) {
            return ParseOutcome.Rejected("Malformed proposal: expected ACTION|TARGET|SUMMARY(|PARAMS).")
        }

        val rawAction = sections[0].removePrefix("ACTION:").trim()
        val actionType = ActionType.fromWireName(rawAction)
            ?: return ParseOutcome.Rejected("Untrusted or unknown action '$rawAction' rejected.")

        if (!sections[1].startsWith("TARGET:") || !sections[2].startsWith("SUMMARY:")) {
            return ParseOutcome.Rejected("Malformed proposal: missing TARGET or SUMMARY segment.")
        }

        val target = PromptInjectionGuard.sanitizeText(sections[1].removePrefix("TARGET:"))
        val summary = PromptInjectionGuard.sanitizeText(sections[2].removePrefix("SUMMARY:"))
        val params = linkedMapOf<String, String>()
        if (sections.size >= 4 && sections[3].isNotBlank()) {
            for (pair in sections[3].split(";")) {
                val eq = pair.indexOf('=')
                if (eq <= 0 || eq >= pair.length - 1) {
                    return ParseOutcome.Rejected("Malformed parameter entry: '$pair'.")
                }
                val k = pair.substring(0, eq).trim()
                val v = PromptInjectionGuard.sanitizeText(pair.substring(eq + 1))
                if (!k.matches(Regex("^[a-z0-9_]{1,40}$"))) {
                    return ParseOutcome.Rejected("Invalid parameter key '$k'.")
                }
                params[k] = v
            }
        }

        // Security validation for URL and package parameters
        if (actionType == ActionType.OPEN_URL) {
            val safeUrl = PromptInjectionGuard.validateSafeUrl(params["url"].orEmpty())
                ?: return ParseOutcome.Rejected("Unsafe or unsupported URL scheme blocked.")
            params["url"] = safeUrl
        }
        if (actionType == ActionType.OPEN_APP) {
            val pkg = params["package_name"].orEmpty()
            if (pkg.isNotBlank() && !PromptInjectionGuard.isValidPackageName(pkg)) {
                return ParseOutcome.Rejected("Invalid Android package name blocked.")
            }
        }

        val proposal = ActionProposal(
            id = proposalId,
            actionType = actionType.wireName,
            target = target,
            summary = summary,
            parameters = params,
            risk = actionType.baseRisk,
            disclosure = "Parsed from structured assistant proposal. Requires policy validation before execution.",
            createdAt = now,
            expiresAt = now.plus(AllowlistedCommandRouter.DEFAULT_APPROVAL_TTL)
        )

        return when (val route = AllowlistedCommandRouter.validate(proposal, now)) {
            is RouteValidationResult.Valid -> ParseOutcome.Parsed(route.proposal)
            is RouteValidationResult.Rejected -> ParseOutcome.Rejected(route.reason)
        }
    }
}

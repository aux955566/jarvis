package com.bot.assistant.core.domain

import java.time.Instant

/**
 * Named facade over [AllowlistedCommandRouter] keeping deterministic validation
 * as the single mandatory gateway before execution.
 */
object CommandRouter {
    fun route(proposal: ActionProposal, now: Instant): RouteValidationResult =
        AllowlistedCommandRouter.validate(proposal, now)

    fun isAllowlisted(actionType: String): Boolean =
        ActionType.fromWireName(actionType) != null
}

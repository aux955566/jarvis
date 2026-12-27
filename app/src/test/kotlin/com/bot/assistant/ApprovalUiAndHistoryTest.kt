package com.bot.assistant

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.bot.assistant.core.data.BotDatabase
import com.bot.assistant.core.data.LocalHistoryRepository
import com.bot.assistant.core.domain.ActionProposal
import com.bot.assistant.core.domain.ActionType
import com.bot.assistant.core.domain.ChatMessage
import com.bot.assistant.core.domain.MessageSender
import com.bot.assistant.core.domain.RiskLevel
import com.bot.assistant.core.security.ParameterHasher
import com.bot.assistant.feature.approvals.ApprovalCard
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-xxhdpi")
class ApprovalUiAndHistoryTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val now = Instant.parse("2026-12-26T12:00:00Z")

    @Test
    fun criticalProposalShowsBlockedBannerAndNoApproveButton() {
        val critical = ActionProposal(
            id = "c-1",
            actionType = ActionType.BLOCKED_CRITICAL.wireName,
            target = "UPI",
            summary = "pay 500 via upi",
            parameters = mapOf("requested_text" to "pay 500"),
            risk = RiskLevel.CRITICAL,
            disclosure = "Blocked for safety.",
            createdAt = now,
            expiresAt = now.plusSeconds(60)
        )
        var dismissed = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ApprovalCard(
                proposal = critical,
                parameterDigest = ParameterHasher.digest(critical),
                isBusy = false,
                error = null,
                onApprove = { _, _ -> },
                onCancel = { dismissed = true },
                nowProvider = { now }
            )
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("critical_blocked_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("approval_approve_button").assertDoesNotExist()
        composeRule.onNodeWithTag("approval_cancel_button").performScrollTo().performClick()
        assertTrue(dismissed)
    }

    @Test
    fun highRiskProposalRequiresTwoStepCheckboxBeforeApproveEnabled() {
        val high = ActionProposal(
            id = "h-1",
            actionType = ActionType.DRAFT_MESSAGE_HANDOFF.wireName,
            target = "Rahul",
            summary = "Send SMS draft to Rahul",
            parameters = mapOf("recipient" to "Rahul", "message" to "On my way"),
            risk = RiskLevel.HIGH,
            disclosure = "Opens Android SMS composer.",
            createdAt = now,
            expiresAt = now.plusSeconds(60)
        )
        var approvedWithTwoStep = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ApprovalCard(
                proposal = high,
                parameterDigest = ParameterHasher.digest(high),
                isBusy = false,
                error = null,
                onApprove = { _, twoStep -> approvedWithTwoStep = twoStep },
                onCancel = {},
                nowProvider = { now }
            )
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("approval_approve_button").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("high_risk_checkbox").performScrollTo().performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("approval_approve_button").performScrollTo().assertIsEnabled().performClick()
        assertTrue(approvedWithTwoStep)
    }

    @Test
    fun clearHistoryDeletesAllStoredConversationRecords() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, BotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LocalHistoryRepository(db.botDao())
            repo.addMessage(ChatMessage("m1", MessageSender.USER, "hello", now))
            repo.addMessage(ChatMessage("m2", MessageSender.ASSISTANT, "namaste", now.plusSeconds(1)))
            assertEquals(2, repo.observeMessages().first().size)

            repo.clearAllMessages()
            assertTrue(repo.observeMessages().first().isEmpty())
        } finally {
            db.close()
        }
    }
}

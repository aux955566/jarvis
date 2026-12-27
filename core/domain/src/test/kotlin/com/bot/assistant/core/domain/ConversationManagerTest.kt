package com.bot.assistant.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class ConversationManagerTest {
    private val t0 = Instant.parse("2026-12-26T12:00:00Z")

    @Test
    fun wakeWordOnlyTriggersWhenEnabledAndRepliesJiBoliye() {
        val cm = ConversationManager()
        assertEquals(ConversationEvent.StopListening, cm.onWakeWordDetected(t0))

        cm.setWakeWordEnabled(true, t0)
        assertEquals(ConversationEvent.WakeWordResponse, cm.onWakeWordDetected(t0.plusSeconds(1)))
        assertEquals("Ji, boliye.", cm.snapshot.lastResponse)
        assertEquals(ConversationPhase.LISTENING, cm.snapshot.phase)
    }

    @Test
    fun manualButtonStartsListeningAndInterruptsSpeaking() {
        val cm = ConversationManager()
        assertEquals(ConversationEvent.StartListening, cm.onManualMicButtonPressed(t0))
        assertEquals(ConversationPhase.LISTENING, cm.snapshot.phase)

        cm.onSpeechOutputStarted("Battery 68 percent hai.", t0.plusSeconds(1))
        assertEquals(ConversationPhase.SPEAKING, cm.snapshot.phase)

        assertEquals(ConversationEvent.InterruptSpeech, cm.onManualMicButtonPressed(t0.plusSeconds(2)))
        assertEquals(ConversationPhase.LISTENING, cm.snapshot.phase)
    }

    @Test
    fun cancelStopRehneDoCancelPendingActionOrStopListening() {
        val cm = ConversationManager()
        cm.setPendingProposal("prop-1", t0)
        assertEquals(
            ConversationEvent.CancelActiveAction,
            cm.onUserUtterance("rehne do", confidence = 0.9f, isFromSpeech = true, now = t0.plusSeconds(1))
        )
        assertEquals(null, cm.snapshot.pendingProposalId)

        cm.onManualMicButtonPressed(t0.plusSeconds(2))
        assertEquals(
            ConversationEvent.StopListening,
            cm.onUserUtterance("stop", confidence = 0.95f, isFromSpeech = true, now = t0.plusSeconds(3))
        )
        assertEquals("Listening band kar di hai.", cm.snapshot.lastResponse)
    }

    @Test
    fun uncertainSpeechAndSilenceNeverConfirmAction() {
        val cm = ConversationManager(minConfirmationConfidence = 0.80f)
        cm.setPendingProposal("prop-2", t0)

        val silence = cm.onUserUtterance("", confidence = 1.0f, isFromSpeech = true, now = t0.plusSeconds(1))
        assertTrue(silence is ConversationEvent.RejectUncertainConfirmation)

        val lowConf = cm.onUserUtterance("haan confirm", confidence = 0.55f, isFromSpeech = true, now = t0.plusSeconds(2))
        assertTrue(lowConf is ConversationEvent.RejectUncertainConfirmation)

        val vague = cm.onUserUtterance("maybe okay", confidence = 0.95f, isFromSpeech = true, now = t0.plusSeconds(3))
        assertTrue(vague is ConversationEvent.RejectUncertainConfirmation)

        val clear = cm.onUserUtterance("haan confirm", confidence = 0.92f, isFromSpeech = true, now = t0.plusSeconds(4))
        assertEquals(ConversationEvent.ConfirmedPendingAction, clear)
    }

    @Test
    fun inactivityTimeoutReturnsToIdleOrStandby() {
        val cm = ConversationManager(inactivityTimeout = Duration.ofSeconds(10))
        cm.onManualMicButtonPressed(t0)
        assertEquals(null, cm.checkInactivityTimeout(t0.plusSeconds(5)))
        assertEquals(ConversationEvent.ReturnedToIdleByTimeout, cm.checkInactivityTimeout(t0.plusSeconds(10)))
        assertEquals(ConversationPhase.IDLE, cm.snapshot.phase)

        cm.setWakeWordEnabled(true, t0.plusSeconds(11))
        cm.onManualMicButtonPressed(t0.plusSeconds(12))
        assertEquals(ConversationEvent.ReturnedToIdleByTimeout, cm.checkInactivityTimeout(t0.plusSeconds(25)))
        assertEquals(ConversationPhase.WAKE_WORD_STANDBY, cm.snapshot.phase)
    }

    @Test
    fun lockScreenRedactsPrivateRepliesOnlyWhenLocked() {
        val cm = ConversationManager()
        val privateText = "Rahul ka message: meeting at 5"
        assertEquals(privateText, cm.filterSpeechForLockScreen(privateText, containsPrivateData = true))

        cm.setDeviceLocked(true)
        assertTrue(cm.filterSpeechForLockScreen(privateText, containsPrivateData = true).contains("locked", ignoreCase = true))
        assertEquals("Battery 68 percent hai.", cm.filterSpeechForLockScreen("Battery 68 percent hai.", containsPrivateData = false))
    }

    @Test
    fun commandRouterValidatesAllowlist() {
        assertTrue(CommandRouter.isAllowlisted(ActionType.SHOW_BATTERY.wireName))
        assertFalse(CommandRouter.isAllowlisted("shell_exec"))
    }
}

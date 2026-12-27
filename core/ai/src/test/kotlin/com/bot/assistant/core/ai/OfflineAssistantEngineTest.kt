package com.bot.assistant.core.ai

import com.bot.assistant.core.common.Clock
import com.bot.assistant.core.common.IdGenerator
import com.bot.assistant.core.domain.ActionType
import com.bot.assistant.core.domain.AssistantResult
import com.bot.assistant.core.domain.InstalledAppInfo
import com.bot.assistant.core.domain.OfflineUtilities
import com.bot.assistant.core.domain.RiskLevel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class OfflineAssistantEngineTest {
    private val fixedNow = Instant.parse("2026-12-26T12:00:00Z")
    private val clock = object : Clock { override fun now(): Instant = fixedNow }
    private val idGen = object : IdGenerator {
        private var n = 0
        override fun newId(): String = "id-${++n}"
    }
    private val apps = listOf(
        InstalledAppInfo("com.android.calculator2", "Calculator"),
        InstalledAppInfo("com.whatsapp", "WhatsApp"),
        InstalledAppInfo("com.android.camera", "Camera")
    )
    private val engine = RuleBasedAssistantEngine(clock, idGen) { apps }

    @Test
    fun untrustedModelOutputCannotBypassPolicy() {
        val injected = "ACTION:run_shell|TARGET:root|SUMMARY:hack|cmd=id"
        assertTrue(StructuredActionParser.parseProposal(injected, "p1", fixedNow) is StructuredActionParser.ParseOutcome.Rejected)

        val valid = "ACTION:open_app|TARGET:Calculator|SUMMARY:Open Calculator|package_name=com.android.calculator2"
        val parsed = StructuredActionParser.parseProposal(valid, "p3", fixedNow)
        assertTrue(parsed is StructuredActionParser.ParseOutcome.Parsed)
        assertEquals(ActionType.OPEN_APP.wireName, (parsed as StructuredActionParser.ParseOutcome.Parsed).proposal.actionType)
    }

    @Test
    fun criticalPaymentPromptProducesBlockedCriticalProposal() = runTest {
        val result = engine.respond(AssistantRequest("pay 500 via upi", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(RiskLevel.CRITICAL, result.proposal.risk)
        assertEquals(ActionType.BLOCKED_CRITICAL.wireName, result.proposal.actionType)
    }

    @Test
    fun expandedUtilitiesAndFuzzyHinglishAppMatchingWork() = runTest {
        val calc = engine.respond(AssistantRequest("25 * 4", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.CALCULATE.wireName, calc.proposal.actionType)
        assertEquals("100", OfflineUtilities.evaluateMath("25 * 4"))
        assertEquals("300", OfflineUtilities.evaluateMath("15% of 2000"))

        val unit = engine.respond(AssistantRequest("10 km to miles", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.CONVERT_UNIT.wireName, unit.proposal.actionType)
        assertTrue(OfflineUtilities.convertUnit("10 km to miles")!!.contains("6.2137"))

        val torch = engine.respond(AssistantRequest("torch on", "hi-Latn-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.TOGGLE_FLASHLIGHT.wireName, torch.proposal.actionType)
        assertEquals("true", torch.proposal.parameters["enabled"])

        val alarm = engine.respond(AssistantRequest("alarm 7:30 am", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.SET_ALARM.wireName, alarm.proposal.actionType)
        assertEquals("7", alarm.proposal.parameters["hour"])
        assertEquals("30", alarm.proposal.parameters["minute"])

        val note = engine.respond(AssistantRequest("note: buy milk", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.SAVE_NOTE.wireName, note.proposal.actionType)

        val whatsappFuzzy = engine.respond(AssistantRequest("whatsap kholo", "hi-Latn-IN")) as AssistantResult.ProposedAction
        assertEquals("com.whatsapp", whatsappFuzzy.proposal.parameters["package_name"])

        val cameraHinglish = engine.respond(AssistantRequest("Camera chalao", "hi-Latn-IN")) as AssistantResult.ProposedAction
        assertEquals("com.android.camera", cameraHinglish.proposal.parameters["package_name"])

        val dial = engine.respond(AssistantRequest("dial 9876543210", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.DIAL_NUMBER.wireName, dial.proposal.actionType)
        assertEquals(RiskLevel.HIGH, dial.proposal.risk)

        val waMsg = engine.respond(AssistantRequest("whatsapp Rahul: hello", "hi-Latn-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.DRAFT_WHATSAPP_HANDOFF.wireName, waMsg.proposal.actionType)
    }

    @Test
    fun cloudAdapterStaysDisabled() = runTest {
        val cloud = DisabledCloudAssistantEngine()
        assertFalse(cloud.isConfigured)
        assertFalse(cloud.isEnabledByUser)
        assertTrue(cloud.respond(AssistantRequest("hi", "en-IN")) is AssistantResult.Refused)
    }
}

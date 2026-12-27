package com.bot.assistant.core.domain.agent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeDevice(
    var screen: ScreenSnapshot,
    var allow: Boolean = false,
    var locked: Boolean = false
) : DeviceController {
    val taps = mutableListOf<Int>()
    val typed = mutableListOf<String>()
    var confirms = 0
    override fun isLocked() = locked
    override suspend fun snapshot() = screen
    override suspend fun tap(element: ScreenElement) = true.also { taps += element.id }
    override suspend fun type(element: ScreenElement, text: String) = true.also { typed += text }
    override suspend fun scroll(down: Boolean) = true
    var enters = 0
    override suspend fun enter(element: ScreenElement) = true.also { enters++ }
    override suspend fun press(key: GlobalKey) = true
    override suspend fun openApp(name: String) = true
    override fun resolvePackage(name: String) = if (name == "GPay") "com.google.android.apps.nbu.paisa.user" else "com.x.$name"
    override suspend fun confirm(message: String) = allow.also { confirms++ }
}

private fun scripted(vararg replies: String): LlmCompleter {
    val queue = ArrayDeque(replies.toList())
    return LlmCompleter { _, _, _ -> queue.removeFirstOrNull() }
}

private val chat = ScreenSnapshot(
    "com.whatsapp",
    listOf(
        ScreenElement(1, "Message", editable = true, clickable = true),
        ScreenElement(2, "Send", clickable = true),
        ScreenElement(3, "Password", editable = true, password = true),
        ScreenElement(4, "Pay now", clickable = true)
    )
)

class AgentTest {
    private fun run(device: FakeDevice, vararg replies: String) = runBlocking {
        ScreenAgent(scripted(*replies), device, "com.bot.assistant", settleMs = 0).run("g", "r")
    }

    @Test fun sendNeedsConfirmationAndDenyStops() {
        val d = FakeDevice(chat)
        val r = run(d, "TYPE 1 hello", "TAP 2")
        assertEquals(StepStatus.STOPPED, r.status)
        assertEquals(listOf("hello"), d.typed)
        assertTrue(d.taps.isEmpty())
        assertEquals(1, d.confirms)
    }

    @Test fun allowedSendCompletes() {
        val d = FakeDevice(chat, allow = true)
        assertEquals(StepStatus.DONE, run(d, "TYPE 1 hello", "TAP 2", "DONE bhej diya").status)
        assertEquals(listOf(2), d.taps)
    }

    @Test fun paymentAndPasswordAreBlockedEvenIfAllowed() {
        val d = FakeDevice(chat, allow = true)
        assertEquals(StepStatus.STOPPED, run(d, "TAP 4").status)
        assertEquals(StepStatus.STOPPED, run(d, "TYPE 3 secret").status)
        assertTrue(d.taps.isEmpty() && d.typed.isEmpty())
    }

    @Test fun bankingAppsAndLockScreenStop() {
        assertEquals(StepStatus.STOPPED, run(FakeDevice(chat.copy(packageName = "com.sbi.lotusintouch")), "TAP 1").status)
        assertEquals(StepStatus.STOPPED, run(FakeDevice(chat), "OPEN GPay").status)
        assertEquals(StepStatus.STOPPED, run(FakeDevice(chat, locked = true), "TAP 1").status)
    }

    @Test fun loopsAndGarbageEnd() {
        assertEquals(StepStatus.FAILED, run(FakeDevice(chat), "TAP 1", "TAP 1", "TAP 1", "TAP 1").status)
        assertEquals(StepStatus.FAILED, run(FakeDevice(chat), "hmm", "sure!", "okay").status)
    }

    @Test fun enterInChatNeedsConfirmation() {
        val d = FakeDevice(chat)
        assertEquals(StepStatus.STOPPED, run(d, "ENTER 1").status)
        assertEquals(0, d.enters)
    }

    @Test fun parsesMessyReplies() {
        assertEquals(ScreenCommand.Tap(3), ScreenCommand.parse("Sure!\n- TAP [3]"))
        assertEquals(ScreenCommand.Type(1, "hi there"), ScreenCommand.parse("TYPE 1 \"hi there\""))
        assertEquals(
            listOf(SubTask(AgentKind.PHONE, "torch on"), SubTask(AgentKind.SCREEN, "x")),
            MainAgent.parsePlan("1. PHONE: torch on\nnoise\nSCREEN - x")
        )
    }

    @Test fun mainAgentDelegatesAndRetriesOnce() = runBlocking {
        var screenCalls = 0
        val main = MainAgent(
            scripted("PHONE: a\nSCREEN: b", "use the menu"),
            mapOf(
                AgentKind.PHONE to SubAgent { _, _ -> StepResult(StepStatus.DONE, "ok") },
                AgentKind.SCREEN to SubAgent { _, _ ->
                    if (screenCalls++ == 0) StepResult(StepStatus.FAILED, "nope") else StepResult(StepStatus.DONE, "done")
                }
            )
        )
        val report = main.handle("do a and b")
        assertEquals(2, screenCalls)
        assertEquals(2, report.results.size)
        assertTrue(report.summary.startsWith("Saare 2"))
    }

    @Test fun trigger() {
        assertTrue(AgentTrigger.shouldDelegate("YouTube kholo aur lofi search karo", true))
        assertTrue(AgentTrigger.shouldDelegate("whatsapp pe Rahul ko hi bhejo", false))
        assertFalse(AgentTrigger.shouldDelegate("torch on karo", true))
        assertFalse(AgentTrigger.shouldDelegate("remind me to call mom and dad", true))
        assertFalse(AgentTrigger.shouldDelegate("whatsapp pe message kaise bheje", false))
        assertFalse(AgentTrigger.shouldDelegate("salt and pepper ke baare mein batao", false))
    }

    @Test fun stopCommandHandlesPunctuation() {
        assertTrue(AgentTrigger.isStopCommand("ruk jao"))
        assertTrue(AgentTrigger.isStopCommand("Ruk jao."))
        assertTrue(AgentTrigger.isStopCommand("stop!"))
        assertTrue(AgentTrigger.isStopCommand("रुको।"))
        assertTrue(AgentTrigger.isStopCommand("  ruk   jao,  "))
        assertFalse(AgentTrigger.isStopCommand("ruk jao mat"))
        assertFalse(AgentTrigger.isStopCommand("YouTube kholo"))
    }
}

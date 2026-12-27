package com.bot.assistant.core.ai

import com.bot.assistant.core.domain.ActionType
import com.bot.assistant.core.domain.AppLanguage
import com.bot.assistant.core.domain.AssistantResult
import com.bot.assistant.core.domain.RiskLevel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HybridAndExpandedCommandsTest {

    private val engine = RuleBasedAssistantEngine()

    @Test
    fun huggingFaceNormalizeUrlConvertsBlobToResolve() {
        val blob = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/blob/main/qwen2.5-0.5b-instruct-q4_k_m.gguf"
        val expected = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf"
        assertEquals(expected, HuggingFaceModelManager.normalizeDownloadUrl(blob))
        assertEquals(expected, HuggingFaceModelManager.normalizeDownloadUrl(expected))
        assertTrue(HuggingFaceModelManager.PRESETS.isNotEmpty())
        assertTrue(HuggingFaceModelManager.PRESETS.all { it.downloadUrl.startsWith("https://") && it.fileName.endsWith(".gguf") })
    }

    @Test
    fun offlineChatFallbackReturnsConversationalReplyNotAllowlistError() {
        val joke = OfflineChatFallback.reply("tell me a joke", AppLanguage.HINGLISH)
        assertTrue(joke.isNotBlank())
        assertFalse(joke.contains("allowlist", ignoreCase = true))

        val enGreeting = OfflineChatFallback.reply("how are you", AppLanguage.ENGLISH)
        assertTrue(enGreeting.isNotBlank())
        assertFalse(enGreeting.contains("allowlist", ignoreCase = true))
    }

    @Test
    fun expandedCommandsRouteToExpectedActionTypes() = runTest {
        val copy = engine.respond(AssistantRequest("type: Hello JARVIS", "hi-Latn-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.COPY_OR_TYPE_TEXT.wireName, copy.proposal.actionType)
        assertEquals("Hello JARVIS", copy.proposal.parameters["text"])

        val likho = engine.respond(AssistantRequest("likho: Namaste duniya", "hi-Latn-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.COPY_OR_TYPE_TEXT.wireName, likho.proposal.actionType)
        assertEquals("Namaste duniya", likho.proposal.parameters["text"])

        val clip = engine.respond(AssistantRequest("read clipboard", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.READ_CLIPBOARD.wireName, clip.proposal.actionType)

        val cam = engine.respond(AssistantRequest("open camera", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.OPEN_CAMERA.wireName, cam.proposal.actionType)

        val cal = engine.respond(AssistantRequest("calendar event Team Standup", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.CREATE_CALENDAR_EVENT.wireName, cal.proposal.actionType)
        assertEquals("Team Standup", cal.proposal.parameters["title"])

        val email = engine.respond(AssistantRequest("email rahul@example.com: See you at 5", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.DRAFT_EMAIL_HANDOFF.wireName, email.proposal.actionType)
        assertEquals(RiskLevel.HIGH, email.proposal.risk)
        assertEquals("rahul@example.com", email.proposal.parameters["recipient"])

        val yt = engine.respond(AssistantRequest("youtube lofi music", "hi-Latn-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.YOUTUBE_SEARCH.wireName, yt.proposal.actionType)
        assertEquals("lofi music", yt.proposal.parameters["query"])

        val search = engine.respond(AssistantRequest("google search kotlin coroutines", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.WEB_SEARCH.wireName, search.proposal.actionType)
        assertEquals("kotlin coroutines", search.proposal.parameters["query"])

        val maps = engine.respond(AssistantRequest("navigate to India Gate", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.OPEN_MAPS_SEARCH.wireName, maps.proposal.actionType)
        assertEquals("India Gate", maps.proposal.parameters["query"])

        val url = engine.respond(AssistantRequest("open url example.com", "en-IN")) as AssistantResult.ProposedAction
        assertEquals(ActionType.OPEN_URL.wireName, url.proposal.actionType)
        assertEquals("https://example.com", url.proposal.parameters["url"])
    }
}

package com.bot.assistant.core.ai

import com.bot.assistant.core.domain.AppLanguage
import com.bot.assistant.core.domain.AssistantResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisPersonalityAndLlmTest {
    @Test
    fun liveNewsRefusesTruthfullyInOfflineMode() = runTest {
        val engine = RuleBasedAssistantEngine()
        val result = engine.respond(AssistantRequest("Internet se latest news batao", AppLanguage.HINGLISH.tag))
        assertTrue(result is AssistantResult.Refused)
        val reason = (result as AssistantResult.Refused).reason
        assertTrue(reason.contains("offline mode", ignoreCase = true))
        assertTrue(reason.contains("news", ignoreCase = true))
    }

    @Test
    fun localLlmManagerReportsRamGuidanceAndHandlesMissingModelCleanly() = runTest {
        val llm = LocalLLMManager()
        assertFalse(llm.isReady())
        val status = llm.initialize(null)
        assertTrue(status is EngineStatus.ModelMissing || status is EngineStatus.Unavailable)
        assertTrue(llm.inspectRamAdequacy(3_072L).contains("Low RAM"))
        assertTrue(llm.inspectRamAdequacy(8_192L).contains("2048"))
    }

    @Test
    fun validGgufHeaderCheckAndMetadataPreservedOnLoadFailure() = runTest {
        val goodFile = java.io.File.createTempFile("qwen_test", ".gguf")
        val badFile = java.io.File.createTempFile("bad_test", ".gguf")
        try {
            goodFile.writeBytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(), 3, 0, 0, 0))
            badFile.writeBytes("HTML".toByteArray())
            assertTrue(LocalLLMManager.hasValidGgufMagic(goodFile))
            assertFalse(LocalLLMManager.hasValidGgufMagic(badFile))

            val fakeBridge = object : LlamaCppRuntimeBridge {
                override val isNativeLibraryAvailable: Boolean = true
                override val lastErrorMessage: String = "Simulated load failure"
                override suspend fun loadModel(filePath: String, contextTokens: Int, threads: Int): Boolean = false
                override fun generateStream(systemPrompt: String, userPrompt: String, maxTokens: Int) = kotlinx.coroutines.flow.emptyFlow<String>()
                override suspend fun generate(systemPrompt: String, userPrompt: String, maxTokens: Int): String? = null
                override fun stopGeneration() = Unit
                override suspend fun unload() = Unit
            }
            val llm = LocalLLMManager(runtimeBridge = fakeBridge)
            val status = llm.initialize(LocalModelConfig(modelPath = goodFile.absolutePath, maxContextTokens = 2048))
            assertTrue(status is EngineStatus.Unavailable)
            assertFalse(llm.isReady())
            // Filename & file size remain preserved so UI always knows a model is uploaded.
            org.junit.Assert.assertEquals(goodFile.name, llm.state.modelName)
            assertTrue(llm.state.modelFileSizeBytes > 0L)
            assertTrue(llm.state.statusDetail.contains("Simulated load failure"))
        } finally {
            goodFile.delete()
            badFile.delete()
        }
    }
}

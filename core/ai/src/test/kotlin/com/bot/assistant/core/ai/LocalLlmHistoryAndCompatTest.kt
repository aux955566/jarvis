package com.bot.assistant.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LocalLlmHistoryAndCompatTest {

    @Test
    fun trimHistoryBoundsConversationPairsAndDropsOldest() {
        val turns = (1..10).flatMap { i ->
            listOf(LlmTurn("user", "u$i"), LlmTurn("assistant", "a$i"))
        }
        val trimmed3 = LocalLLMManager.trimHistory(turns, maxTurns = 3)
        assertEquals(6, trimmed3.size)
        assertEquals("u8", trimmed3.first().content)
        assertEquals("a10", trimmed3.last().content)

        assertTrue(LocalLLMManager.trimHistory(turns, maxTurns = 0).isEmpty())
    }

    @Test
    fun compatibilityReportRejectsUnsupportedFormatsAndCorruptHeaders() {
        val manager = LocalLLMManager()
        val safetensors = File.createTempFile("model", ".safetensors")
        val corrupt = File.createTempFile("model", ".gguf")
        val valid = File.createTempFile("qwen", ".gguf")
        try {
            safetensors.writeBytes(ByteArray(32))
            corrupt.writeBytes("not gguf".toByteArray())
            valid.writeBytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(), 3, 0, 0, 0))

            val r1 = manager.inspectCompatibility(safetensors, totalRamMb = 8192, availableRamMb = 4096)
            assertFalse(r1.isCompatible)
            assertTrue(r1.summary.contains("Unsupported format"))

            val r2 = manager.inspectCompatibility(corrupt, totalRamMb = 8192, availableRamMb = 4096)
            assertFalse(r2.isCompatible)
            assertTrue(r2.summary.contains("Corrupt"))

            val r3 = manager.inspectCompatibility(valid, totalRamMb = 8192, availableRamMb = 4096)
            assertTrue(r3.isCompatible)
        } finally {
            safetensors.delete()
            corrupt.delete()
            valid.delete()
        }
    }
}

package com.bot.assistant.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LocalTtsValidationAndChunkingTest {

    @Test
    fun validatePiperModelDirDetectsMissingFilesAndValidFolder() {
        val dir = File(System.getProperty("java.io.tmpdir"), "jarvis_tts_test_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val emptyCheck = TextToSpeechManager.validatePiperModelDir(dir)
            assertFalse(emptyCheck.isValid)
            assertTrue(emptyCheck.missingFiles.any { it.contains("onnx") })
            assertTrue(emptyCheck.missingFiles.any { it.contains("tokens.txt") })

            File(dir, "voice.onnx").writeBytes(byteArrayOf(1, 2, 3, 4))
            val missingTokens = TextToSpeechManager.validatePiperModelDir(dir)
            assertFalse(missingTokens.isValid)
            assertEquals(listOf("tokens.txt"), missingTokens.missingFiles)

            File(dir, "tokens.txt").writeText("a 0\nb 1\n")
            val validCheck = TextToSpeechManager.validatePiperModelDir(dir)
            assertTrue(validCheck.isValid)
            assertEquals("voice.onnx", validCheck.onnxFileName)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun splitIntoChunksHandlesLongHindiAndEnglishTextSafely() {
        val shortText = "Namaste! Main JARVIS hoon."
        assertEquals(listOf(shortText), TextToSpeechManager.splitIntoChunks(shortText, maxChars = 220))

        val longText = buildString {
            repeat(6) { i ->
                append("यह वाक्य संख्या ${i + 1} है और यह लोकल टीटीएस चंकिंग का परीक्षण कर रहा है। ")
            }
        }
        val chunks = TextToSpeechManager.splitIntoChunks(longText, maxChars = 120)
        assertTrue(chunks.size >= 2)
        assertTrue(chunks.all { it.length <= 120 && it.isNotBlank() })
    }
}

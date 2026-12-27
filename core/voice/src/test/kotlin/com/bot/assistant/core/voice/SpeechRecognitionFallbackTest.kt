package com.bot.assistant.core.voice

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SpeechRecognitionFallbackTest {

    @Test
    fun candidateLocalesNeverPassUnsupportedHinglishTagAndProvideEnglishFallback() {
        val hinglish = SpeechRecognitionManager.candidateLocales("hi-Latn-IN")
        assertFalse(hinglish.contains("hi-Latn-IN"))
        assertEquals(listOf("hi-IN", "en-IN", "en-US"), hinglish)

        val hindi = SpeechRecognitionManager.candidateLocales("hi-IN")
        assertEquals(listOf("hi-IN", "en-IN", "en-US"), hindi)

        val english = SpeechRecognitionManager.candidateLocales("en-IN")
        assertEquals(listOf("en-IN", "en-US", "hi-IN"), english)
    }

    @Test
    fun ggmlMagicHeaderValidatorAcceptsValidAndRejectsBadFiles() {
        val good = File.createTempFile("whisper_ok", ".bin")
        val bad = File.createTempFile("whisper_bad", ".bin")
        try {
            // GGML_FILE_MAGIC = 0x67676d6c (little-endian: 6c 6d 67 67)
            good.writeBytes(byteArrayOf(0x6c, 0x6d, 0x67, 0x67, 0x00, 0x00))
            bad.writeBytes("HTML".toByteArray())
            assertTrue(SpeechRecognitionManager.hasValidGgmlMagic(good))
            assertFalse(SpeechRecognitionManager.hasValidGgmlMagic(bad))
        } finally {
            good.delete()
            bad.delete()
        }
    }

    @Test
    fun whisperPresetsPointToValidHttpsGgmlBinaries() {
        assertTrue(WhisperModelDownloader.PRESETS.size >= 2)
        assertTrue(WhisperModelDownloader.PRESETS.all {
            it.downloadUrl.startsWith("https://") && it.fileName.endsWith(".bin")
        })
    }

    @Test
    fun describeSpeechErrorReturnsReadableMessageForLanguageUnavailable() {
        val msg = SpeechRecognitionManager.describeSpeechError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        assertTrue(msg.contains("Offline language pack", ignoreCase = true))
    }
}

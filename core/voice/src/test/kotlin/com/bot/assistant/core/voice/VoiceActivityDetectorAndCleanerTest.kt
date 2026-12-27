package com.bot.assistant.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class VoiceActivityDetectorAndCleanerTest {

    private fun makeToneChunk(count: Int, amplitude: Double, freqHz: Double = 440.0, sampleRate: Int = 16_000): ShortArray =
        ShortArray(count) { i ->
            (amplitude * 32767.0 * sin(2.0 * Math.PI * freqHz * i / sampleRate)).toInt().toShort()
        }

    private fun makeSilenceChunk(count: Int, noise: Double = 0.002): ShortArray =
        ShortArray(count) { i -> (if (i % 2 == 0) noise else -noise).times(32767.0).toInt().toShort() }

    @Test
    fun vadRejectsPureSilenceAndAdaptsToNoise() {
        val vad = VoiceActivityDetector(sampleRateHz = 16_000, calibrationMs = 300, endpointSilenceMs = 600)
        repeat(20) {
            vad.processChunk(makeSilenceChunk(1600, noise = 0.003), 1600)
        }
        assertFalse(vad.isSpeechDetected())
        assertEquals(0, vad.drainRecordedPcm().size)
    }

    @Test
    fun vadPreservesPreSpeechRingBufferAndDetectsEndpoint() {
        val vad = VoiceActivityDetector(
            sampleRateHz = 16_000,
            calibrationMs = 300,
            preSpeechBufferMs = 400,
            minSpeechMs = 200,
            endpointSilenceMs = 500
        )
        // Calibrate quiet background
        repeat(5) { vad.processChunk(makeSilenceChunk(1600, 0.002), 1600) }

        // Speak for 400ms (4 chunks of 100ms)
        var started = false
        repeat(4) {
            val ev = vad.processChunk(makeToneChunk(1600, 0.35), 1600)
            if (ev == VadEvent.SPEECH_STARTED) started = true
        }
        assertTrue(started)
        assertTrue(vad.isSpeechDetected())

        // Trailing silence triggers ENDPOINT_DETECTED after 500ms
        var endpoint = false
        repeat(7) {
            val ev = vad.processChunk(makeSilenceChunk(1600, 0.002), 1600)
            if (ev == VadEvent.ENDPOINT_DETECTED) endpoint = true
        }
        assertTrue(endpoint)

        val pcm = vad.drainRecordedPcm()
        // Should include pre-speech buffer + speech + trailing silence (> 400ms = 6400 samples)
        assertTrue(pcm.size > 6400)
    }

    @Test
    fun voiceTextCleanerRemovesWhisperArtifactsAndCollapsesLoops() {
        assertEquals("", VoiceTextCleaner.clean("[BLANK_AUDIO]"))
        assertEquals("", VoiceTextCleaner.clean("(upbeat music) ♪"))
        assertEquals("", VoiceTextCleaner.clean("Thank you."))
        assertEquals("open chrome", VoiceTextCleaner.clean("[MUSIC] open open open chrome ..."))
        assertEquals("battery kitni hai", VoiceTextCleaner.clean("  battery kitni hai?!  "))
    }

    @Test
    fun duplicateCommandGuardBlocksRepeatsInsideWindow() {
        val guard = DuplicateCommandGuard(windowMs = 2_500L)
        assertFalse(guard.isDuplicate("Open YouTube", nowMs = 1_000L))
        assertTrue(guard.isDuplicate("open youtube", nowMs = 2_200L))
        assertFalse(guard.isDuplicate("Open Chrome", nowMs = 2_500L))
        assertFalse(guard.isDuplicate("Open YouTube", nowMs = 6_000L))
    }
}

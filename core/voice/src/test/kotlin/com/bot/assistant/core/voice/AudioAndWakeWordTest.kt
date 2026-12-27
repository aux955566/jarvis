package com.bot.assistant.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioAndWakeWordTest {
    @Test
    fun rmsAmplitudeComputesZeroForSilenceAndPositiveForSignal() {
        val silence = ShortArray(160) { 0 }
        assertEquals(0f, AudioCaptureManager.computeNormalizedRms(silence, silence.size), 0.0001f)

        val tone = ShortArray(160) { if (it % 2 == 0) 8000 else -8000 }
        assertTrue(AudioCaptureManager.computeNormalizedRms(tone, tone.size) > 0.5f)
    }
}

package com.bot.assistant.core.voice

import kotlin.math.sqrt

enum class VadEvent {
    CALIBRATING,
    SILENCE,
    SPEECH_STARTED,
    SPEECH_CONTINUING,
    ENDPOINT_DETECTED
}

/**
 * Adaptive Voice Activity Detector (VAD) with noise-floor calibration and pre-speech ring buffer.
 * - Calibrates background noise floor over the first `calibrationMs` (~300ms).
 * - Preserves `preSpeechBufferMs` (~400ms) so the first syllable ("Hey", "Open") is never clipped.
 * - Tuned for Android VOICE_RECOGNITION / MIC gain levels (`minSpeechRms = 0.008f`).
 * - Rejects brief clicks/pops shorter than `minSpeechMs` (~180ms).
 * - Triggers ENDPOINT_DETECTED after `endpointSilenceMs` (~950ms) of post-speech silence.
 */
class VoiceActivityDetector(
    private val sampleRateHz: Int = AudioCaptureManager.DEFAULT_SAMPLE_RATE_HZ,
    private val minSpeechRms: Float = 0.008f,
    private val noiseMultiplier: Float = 2.0f,
    private val calibrationMs: Long = 300L,
    private val preSpeechBufferMs: Long = 400L,
    private val minSpeechMs: Long = 180L,
    private val endpointSilenceMs: Long = 950L
) {
    private val preSpeechMaxSamples = ((sampleRateHz * preSpeechBufferMs) / 1000L).toInt().coerceAtLeast(1)
    private val preSpeechRing = ArrayDeque<Short>()
    private val recorded = mutableListOf<Short>()

    private var elapsedMs = 0L
    private var calibrationSum = 0.0
    private var calibrationFrames = 0
    private var noiseFloorRms = 0.003f
    private var speechActive = false
    private var speechDurationMs = 0L
    private var trailingSilenceMs = 0L
    private var hasCompletedValidSpeech = false

    @Synchronized fun currentNoiseFloor(): Float = noiseFloorRms
    @Synchronized fun currentThreshold(): Float = maxOf(minSpeechRms, noiseFloorRms * noiseMultiplier)
    @Synchronized fun isSpeechDetected(): Boolean = hasCompletedValidSpeech || (speechActive && speechDurationMs >= minSpeechMs)

    @Synchronized fun reset() {
        preSpeechRing.clear()
        recorded.clear()
        elapsedMs = 0L
        calibrationSum = 0.0
        calibrationFrames = 0
        noiseFloorRms = 0.003f
        speechActive = false
        speechDurationMs = 0L
        trailingSilenceMs = 0L
        hasCompletedValidSpeech = false
    }

    @Synchronized fun processChunk(samples: ShortArray, count: Int): VadEvent {
        if (count <= 0) return VadEvent.SILENCE
        val frameMs = ((count * 1000L) / sampleRateHz).coerceAtLeast(1L)
        elapsedMs += frameMs
        val rms = computeRms(samples, count)

        // Phase 1: Ambient noise-floor calibration while buffering pre-speech ring
        if (!speechActive && elapsedMs <= calibrationMs) {
            calibrationSum += rms
            calibrationFrames++
            noiseFloorRms = (calibrationSum / calibrationFrames).toFloat().coerceIn(0.0015f, 0.06f)
            appendPreSpeech(samples, count)
            // If user starts speaking right away during calibration, start immediately.
            if (rms >= maxOf(minSpeechRms * 2.5f, 0.03f)) {
                return beginSpeech(samples, count, frameMs)
            }
            return VadEvent.CALIBRATING
        }

        val threshold = currentThreshold()
        val isVoiceFrame = rms >= threshold

        return if (!speechActive) {
            if (isVoiceFrame) {
                beginSpeech(samples, count, frameMs)
            } else {
                // Slowly track ambient noise floor drift during silence
                noiseFloorRms = (noiseFloorRms * 0.92f + rms * 0.08f).coerceIn(0.0015f, 0.06f)
                appendPreSpeech(samples, count)
                VadEvent.SILENCE
            }
        } else {
            for (i in 0 until count) recorded.add(samples[i])
            if (isVoiceFrame) {
                speechDurationMs += frameMs
                trailingSilenceMs = 0L
                if (speechDurationMs >= minSpeechMs) hasCompletedValidSpeech = true
                VadEvent.SPEECH_CONTINUING
            } else {
                trailingSilenceMs += frameMs
                if (trailingSilenceMs >= endpointSilenceMs) {
                    if (hasCompletedValidSpeech) {
                        VadEvent.ENDPOINT_DETECTED
                    } else {
                        // Brief click/pop below minSpeechMs — discard and keep listening
                        speechActive = false
                        speechDurationMs = 0L
                        trailingSilenceMs = 0L
                        recorded.clear()
                        VadEvent.SILENCE
                    }
                } else {
                    VadEvent.SPEECH_CONTINUING
                }
            }
        }
    }

    private fun beginSpeech(samples: ShortArray, count: Int, frameMs: Long): VadEvent {
        speechActive = true
        speechDurationMs = frameMs
        trailingSilenceMs = 0L
        recorded.clear()
        while (preSpeechRing.isNotEmpty()) {
            recorded.add(preSpeechRing.removeFirst())
        }
        for (i in 0 until count) recorded.add(samples[i])
        return VadEvent.SPEECH_STARTED
    }

    private fun appendPreSpeech(samples: ShortArray, count: Int) {
        for (i in 0 until count) {
            if (preSpeechRing.size >= preSpeechMaxSamples) {
                preSpeechRing.removeFirst()
            }
            preSpeechRing.addLast(samples[i])
        }
    }

    @Synchronized fun drainRecordedPcm(): ShortArray {
        val arr = if (hasCompletedValidSpeech) recorded.toShortArray() else ShortArray(0)
        recorded.clear()
        return arr
    }

    companion object {
        fun computeRms(samples: ShortArray, count: Int): Float {
            if (count <= 0) return 0f
            var sumSq = 0.0
            for (i in 0 until count) {
                val norm = samples[i] / 32768.0
                sumSq += norm * norm
            }
            return sqrt(sumSq / count).toFloat()
        }
    }
}

package com.bot.assistant.core.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

sealed interface AudioCaptureState {
    data object Stopped : AudioCaptureState
    data object Capturing : AudioCaptureState
    data class Error(val reason: String) : AudioCaptureState
}

/**
 * AudioInputService managing exclusive 16kHz mono PCM capture via Android [AudioRecord].
 * - Fixes the WakeWord-vs-Whisper conflict: starting a new capture with a different owner
 *   cleanly replaces the prior listener (never silently drops PCM chunks!).
 * - Never writes raw audio to disk or keeps ambient recordings.
 * - Immediately releases hardware microphone on stop.
 */
class AudioCaptureManager(
    private val context: Context,
    private val sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<AudioCaptureState>(AudioCaptureState.Stopped)
    val state: StateFlow<AudioCaptureState> = _state.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    @Volatile
    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null

    @Volatile
    private var currentOwner: String? = null

    @Volatile
    private var pcmListener: ((ShortArray, Int) -> Unit)? = null

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    fun activeOwner(): String? = if (captureJob?.isActive == true) currentOwner else null

    /**
     * Starts or cleanly hands over 16kHz mono PCM capture to `owner`.
     * Crucially replaces `pcmListener` immediately even if the hardware stream stays alive,
     * fixing the silent starvation bug when switching from Wake Word KWS to Whisper STT.
     */
    @SuppressLint("MissingPermission")
    fun start(owner: String = "default", onPcmChunk: (ShortArray, Int) -> Unit): Boolean {
        if (!hasRecordAudioPermission()) {
            _state.value = AudioCaptureState.Error("RECORD_AUDIO permission not granted.")
            return false
        }
        currentOwner = owner
        pcmListener = onPcmChunk

        if (captureJob?.isActive == true) {
            _state.value = AudioCaptureState.Capturing
            return true
        }

        val minBuf = AudioRecord.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            _state.value = AudioCaptureState.Error("AudioRecord buffer unavailable on this device.")
            pcmListener = null
            currentOwner = null
            return false
        }

        val bufferSize = maxOf(minBuf * 2, sampleRateHz / 2 * 2)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (e: Exception) {
            _state.value = AudioCaptureState.Error(e.message ?: "Unable to initialize AudioRecord.")
            pcmListener = null
            currentOwner = null
            return false
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            _state.value = AudioCaptureState.Error("Microphone failed to initialize.")
            pcmListener = null
            currentOwner = null
            return false
        }

        audioRecord = recorder
        val startedOk = runCatching { recorder.startRecording() }.isSuccess
        if (!startedOk) {
            recorder.release()
            audioRecord = null
            pcmListener = null
            currentOwner = null
            _state.value = AudioCaptureState.Error("Microphone is busy or unavailable.")
            return false
        }
        _state.value = AudioCaptureState.Capturing

        captureJob = scope.launch {
            val chunk = ShortArray(CHUNK_SAMPLES)
            try {
                while (isActive && recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read > 0) {
                        _amplitude.value = computeNormalizedRms(chunk, read)
                        pcmListener?.invoke(chunk, read)
                    } else if (read < 0) {
                        _state.value = AudioCaptureState.Error("AudioRecord read error: $read")
                        break
                    }
                }
            } finally {
                // Zero out transient buffer before exiting.
                chunk.fill(0)
                _amplitude.value = 0f
                releaseRecorder(recorder)
                if (_state.value is AudioCaptureState.Capturing) {
                    _state.value = AudioCaptureState.Stopped
                }
            }
        }
        return true
    }

    suspend fun stop() {
        pcmListener = null
        currentOwner = null
        val job = captureJob
        captureJob = null
        val recorder = audioRecord
        audioRecord = null
        if (recorder != null) {
            runCatching { recorder.stop() }
        }
        job?.cancelAndJoin()
        if (recorder != null) {
            releaseRecorder(recorder)
        }
        _amplitude.value = 0f
        _state.value = AudioCaptureState.Stopped
    }

    private fun releaseRecorder(recorder: AudioRecord) {
        runCatching {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        }
        runCatching { recorder.release() }
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE_HZ = 16_000
        private const val CHUNK_SAMPLES = 1_600 // 100 ms at 16 kHz

        internal fun computeNormalizedRms(samples: ShortArray, count: Int): Float {
            if (count <= 0) return 0f
            var sumSq = 0.0
            for (i in 0 until count) {
                val s = samples[i] / 32768.0
                sumSq += s * s
            }
            val rms = sqrt(sumSq / count).toFloat()
            return (rms * 4.5f).coerceIn(0f, 1f)
        }
    }
}

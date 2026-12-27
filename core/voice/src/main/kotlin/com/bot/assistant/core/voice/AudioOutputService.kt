package com.bot.assistant.core.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import kotlinx.coroutines.delay

/**
 * Dedicated AudioOutputService for streaming PCM playback from Local TTS.
 * - Uses AudioTrack.MODE_STREAM to prevent memory spikes/truncation on long answers.
 * - Tracks written PCM frames and waits for `playbackHeadPosition` to drain cleanly before releasing
 *   so the end of Piper/VITS sentences is never clipped.
 * - Manages AudioFocus safely so overlapping media ducks cleanly.
 */
class AudioOutputService(private val context: Context) {

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var paused = false

    @Volatile
    private var stopRequested = false

    @Volatile
    private var volume: Float = 1.0f

    @Volatile
    private var totalFramesWritten: Long = 0L

    @Volatile
    private var currentSampleRate: Int = 22050

    private var focusRequest: AudioFocusRequest? = null

    fun isPaused(): Boolean = paused

    fun setVolume(newVolume: Float) {
        volume = newVolume.coerceIn(0f, 1f)
        runCatching { activeTrack?.setVolume(volume) }
    }

    fun prepareStream(sampleRate: Int): AudioTrack {
        stop()
        stopRequested = false
        paused = false
        totalFramesWritten = 0L
        currentSampleRate = sampleRate.coerceAtLeast(8000)
        requestAudioFocus()

        val minBuf = AudioTrack.getMinBufferSize(
            currentSampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(currentSampleRate / 2)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(currentSampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        track.setVolume(volume)
        activeTrack = track
        track.play()
        return track
    }

    suspend fun writeChunk(track: AudioTrack, pcm16: ShortArray): Boolean {
        if (stopRequested || activeTrack !== track) return false
        var offset = 0
        while (offset < pcm16.size && !stopRequested && activeTrack === track) {
            if (paused) {
                delay(60L)
                continue
            }
            val written = track.write(pcm16, offset, minOf(4096, pcm16.size - offset))
            if (written < 0) return false
            offset += written
            totalFramesWritten += written
        }
        return !stopRequested && activeTrack === track
    }

    suspend fun finishAndRelease(track: AudioTrack, waitMs: Long = 250L) {
        if (!stopRequested && activeTrack === track) {
            val targetFrames = totalFramesWritten
            val maxDrainWaitMs = if (targetFrames > 0L) {
                val headNow = runCatching { track.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(0L)
                val remainingFrames = (targetFrames - headNow).coerceAtLeast(0L)
                val remainingMs = (remainingFrames * 1000L) / currentSampleRate.coerceAtLeast(8000)
                (remainingMs + 400L).coerceIn(waitMs, 10_000L)
            } else {
                waitMs
            }

            var waited = 0L
            while (waited < maxDrainWaitMs && !stopRequested && activeTrack === track) {
                if (!paused) {
                    val head = runCatching { track.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(targetFrames)
                    if (targetFrames > 0L && head >= targetFrames) {
                        delay(80L) // small DAC tail pad
                        break
                    }
                    waited += 50L
                }
                delay(50L)
            }
        }
        releaseTrack(track)
    }

    fun pause() {
        paused = true
        runCatching { activeTrack?.pause() }
    }

    fun resume() {
        paused = false
        runCatching { activeTrack?.play() }
    }

    fun stop() {
        stopRequested = true
        paused = false
        val t = activeTrack
        activeTrack = null
        if (t != null) {
            releaseTrack(t)
        }
        abandonAudioFocus()
    }

    fun isStopped(): Boolean = stopRequested

    private fun releaseTrack(track: AudioTrack) {
        runCatching { track.pause() }
        runCatching { track.flush() }
        runCatching { track.stop() }
        runCatching { track.release() }
        if (activeTrack === track) {
            activeTrack = null
            abandonAudioFocus()
        }
    }

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT || change == AudioManager.AUDIOFOCUS_LOSS) {
                        pause()
                    }
                }
                .build()
            focusRequest = req
            runCatching { am.requestAudioFocus(req) }
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
            focusRequest = null
        }
    }
}

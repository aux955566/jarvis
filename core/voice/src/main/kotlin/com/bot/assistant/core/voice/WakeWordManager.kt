package com.bot.assistant.core.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.io.FileOutputStream

sealed interface WakeWordStatus {
    data object Disabled : WakeWordStatus
    data object Ready : WakeWordStatus
    data object Listening : WakeWordStatus
    data class Unavailable(val reason: String) : WakeWordStatus
}

/**
 * Real offline "Hey JARVIS" wake-word engine powered by k2-fsa/sherpa-onnx KeywordSpotter.
 * - Uses bundled int8 Zipformer KWS model in assets/kws/ (copied to filesDir on first start).
 * - Strictly disabled by default; toggled in Settings and hosted by VoiceForegroundService.
 * - Zero audio saved to disk.
 */
class SherpaOnnxWakeWordEngine(
    private val context: Context,
    private val audioCaptureManager: AudioCaptureManager
) : WakeWordEngine {

    @Volatile
    private var spotter: KeywordSpotter? = null

    @Volatile
    private var stream: OnlineStream? = null

    @Volatile
    private var running: Boolean = false

    override val isRunning: Boolean
        get() = running

    var status: WakeWordStatus = WakeWordStatus.Disabled
        private set

    fun availabilityDetail(): String = when (val s = status) {
        is WakeWordStatus.Listening -> "Listening locally for 'Hey JARVIS' (sherpa-onnx KWS)"
        is WakeWordStatus.Ready -> "sherpa-onnx KWS ready (Hey JARVIS model bundled)"
        is WakeWordStatus.Disabled -> "OFF by default • sherpa-onnx KWS ('Hey JARVIS') bundled & ready"
        is WakeWordStatus.Unavailable -> s.reason
    }

    private fun ensureKwsAssetsExtracted(): File? {
        val outDir = File(context.filesDir, "models/kws")
        val required = listOf("encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx", "tokens.txt", "keywords.txt")
        if (required.all { File(outDir, it).let { f -> f.exists() && f.length() > 0L } }) {
            return outDir
        }
        return runCatching {
            outDir.mkdirs()
            val assets = context.assets
            for (name in required) {
                val target = File(outDir, name)
                assets.open("kws/$name").use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
            }
            outDir
        }.getOrNull()
    }

    private fun initializeSpotterIfNeeded(): Boolean {
        if (spotter != null && stream != null) return true
        val modelDir = ensureKwsAssetsExtracted() ?: run {
            status = WakeWordStatus.Unavailable("Bundled KWS assets missing in assets/kws/.")
            return false
        }
        return runCatching {
            val cfg = KeywordSpotterConfig(
                featConfig = FeatureConfig(
                    sampleRate = AudioCaptureManager.DEFAULT_SAMPLE_RATE_HZ,
                    featureDim = 80
                ),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(modelDir, "encoder.int8.onnx").absolutePath,
                        decoder = File(modelDir, "decoder.onnx").absolutePath,
                        joiner = File(modelDir, "joiner.int8.onnx").absolutePath
                    ),
                    tokens = File(modelDir, "tokens.txt").absolutePath,
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                ),
                keywordsFile = File(modelDir, "keywords.txt").absolutePath,
                maxActivePaths = 4,
                keywordsScore = 1.5f,
                keywordsThreshold = 0.25f,
                numTrailingBlanks = 1
            )
            val kws = KeywordSpotter(assetManager = null, config = cfg)
            spotter = kws
            stream = kws.createStream()
            status = WakeWordStatus.Ready
            true
        }.getOrElse { err ->
            status = WakeWordStatus.Unavailable("sherpa-onnx KWS init failed: ${err.message}")
            false
        }
    }

    override suspend fun start(onWakeWord: () -> Unit): Boolean {
        if (!audioCaptureManager.hasRecordAudioPermission()) {
            running = false
            status = WakeWordStatus.Unavailable("RECORD_AUDIO permission required for wake-word detection.")
            return false
        }
        if (!initializeSpotterIfNeeded()) {
            running = false
            return false
        }

        val kws = spotter ?: return false
        val activeStream = stream ?: return false

        var lastHitMs = 0L
        val started = audioCaptureManager.start(owner = "wake_word") { chunk, count ->
            val floats = FloatArray(count) { i -> chunk[i] / 32768.0f }
            synchronized(this) {
                activeStream.acceptWaveform(floats, AudioCaptureManager.DEFAULT_SAMPLE_RATE_HZ)
                while (kws.isReady(activeStream)) {
                    kws.decode(activeStream)
                    val keyword = kws.getResult(activeStream).keyword
                    if (keyword.isNotBlank()) {
                        kws.reset(activeStream)
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastHitMs > 1800L) {
                            lastHitMs = nowMs
                            onWakeWord()
                        }
                    }
                }
            }
        }
        running = started
        status = if (started) WakeWordStatus.Listening else WakeWordStatus.Unavailable("AudioRecord failed to start.")
        return started
    }

    override suspend fun stop() {
        running = false
        audioCaptureManager.stop()
        synchronized(this) {
            runCatching { stream?.release() }
            runCatching { spotter?.release() }
            stream = null
            spotter = null
        }
        status = WakeWordStatus.Disabled
    }
}

package com.bot.assistant.core.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.Collections
import kotlin.coroutines.resume

data class WhisperModelState(
    val isNativeReady: Boolean = false,
    val isModelLoaded: Boolean = false,
    val isMultilingual: Boolean = false,
    val modelPath: String? = null,
    val modelName: String? = null,
    val modelSizeBytes: Long = 0L,
    val lastDetectedLanguage: String = "—",
    val lastInferenceMs: Long = 0L,
    val lastRawTranscript: String = "",
    val lastCleanedTranscript: String = "",
    val statusDetail: String = "No Whisper GGML model imported yet."
)

/**
 * Speech recognition manager with mode-aware fallback chain:
 *  1. Local whisper.cpp GGML model (ggml-tiny.bin / ggml-base.bin multilingual for HI/Hinglish)
 *  2. Android API 31+ strictly on-device SpeechRecognizer with locale fallback chain
 *  3. Optional standard Android SpeechRecognizer ONLY when `allowOnlineFallback = true`
 *  4. Typed text input always available
 */
class SpeechRecognitionManager(
    private val context: Context,
    private val audioCaptureManager: AudioCaptureManager
) : SpeechInput {

    private var activeRecognizer: SpeechRecognizer? = null

    @Volatile
    private var captureStopSignal = false

    var whisperState: WhisperModelState = WhisperModelState(
        isNativeReady = WhisperCppNative.isLibraryLoaded
    )
        private set

    suspend fun loadWhisperModel(path: String): Boolean = withContext(Dispatchers.IO) {
        if (!WhisperCppNative.isLibraryLoaded) {
            whisperState = whisperState.copy(
                isNativeReady = false,
                isModelLoaded = false,
                statusDetail = "whisper.cpp native runtime unavailable on this ABI (arm64-v8a required)."
            )
            return@withContext false
        }
        val f = File(path)
        if (!f.exists() || !f.canRead() || f.length() == 0L) {
            whisperState = whisperState.copy(
                isModelLoaded = false,
                statusDetail = "Whisper GGML file not found: ${f.name}"
            )
            return@withContext false
        }
        if (!hasValidGgmlMagic(f)) {
            whisperState = whisperState.copy(
                isModelLoaded = false,
                statusDetail = "'${f.name}' is not a valid Whisper GGML binary (bad header)."
            )
            return@withContext false
        }
        val ok = WhisperCppNative.nativeLoadModel(f.absolutePath)
        val nativeErr = if (ok) "" else runCatching { WhisperCppNative.nativeGetLastError() }.getOrDefault("")
        val multi = if (ok) runCatching { WhisperCppNative.nativeIsMultilingual() }.getOrDefault(false) else false
        val langTag = if (multi) "Multilingual (HI/EN/Auto)" else "English-only"
        whisperState = WhisperModelState(
            isNativeReady = true,
            isModelLoaded = ok,
            isMultilingual = multi,
            modelPath = f.absolutePath.takeIf { ok },
            modelName = f.name.takeIf { ok },
            modelSizeBytes = if (ok) f.length() else 0L,
            statusDetail = if (ok) {
                "whisper.cpp loaded: ${f.name} (${f.length() / (1024 * 1024)} MB • $langTag)"
            } else {
                nativeErr.ifBlank { "Failed to load Whisper model '${f.name}'. Ensure valid GGML binary." }
            }
        )
        ok
    }

    suspend fun unloadWhisperModel() = withContext(Dispatchers.IO) {
        if (WhisperCppNative.isLibraryLoaded) {
            WhisperCppNative.nativeFreeModel()
        }
        whisperState = WhisperModelState(
            isNativeReady = WhisperCppNative.isLibraryLoaded,
            statusDetail = "Whisper GGML model unloaded."
        )
    }

    private val manualCollectedPcm = Collections.synchronizedList(mutableListOf<Short>())

    @Volatile
    private var manualRecordingActive = false

    fun isManualWhisperRecording(): Boolean = manualRecordingActive

    fun isWhisperReady(): Boolean = whisperState.isModelLoaded && WhisperCppNative.isLibraryLoaded

    /**
     * Manual Voice Mode: start capturing 16kHz PCM until user taps Stop.
     * Sets `manualRecordingActive = true` BEFORE starting audio capture so initial chunks are never dropped.
     */
    fun startManualWhisperRecording(): Boolean {
        if (!audioCaptureManager.hasRecordAudioPermission() || !isWhisperReady()) return false
        manualCollectedPcm.clear()
        captureStopSignal = false
        manualRecordingActive = true
        val started = audioCaptureManager.start(owner = "whisper_manual") { chunk, count ->
            if (manualRecordingActive && manualCollectedPcm.size < AudioCaptureManager.DEFAULT_SAMPLE_RATE_HZ * 60) {
                synchronized(manualCollectedPcm) {
                    for (i in 0 until count) manualCollectedPcm.add(chunk[i])
                }
            }
        }
        if (!started) {
            manualRecordingActive = false
        }
        return started
    }

    /**
     * Manual Voice Mode: stop recording and transcribe captured buffer via local whisper.cpp.
     */
    suspend fun stopManualWhisperAndTranscribe(languageTag: String): SpeechResult =
        withContext(Dispatchers.IO) {
            manualRecordingActive = false
            captureStopSignal = true
            audioCaptureManager.stop()
            val snapshot = synchronized(manualCollectedPcm) {
                val arr = manualCollectedPcm.toShortArray()
                manualCollectedPcm.clear()
                arr
            }
            if (snapshot.size < AudioCaptureManager.DEFAULT_SAMPLE_RATE_HZ / 5) {
                snapshot.fill(0)
                return@withContext SpeechResult.NoMatch
            }
            transcribePcmSnapshot(snapshot, languageTag)
        }

    fun isAndroidOnDeviceAvailable(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        } else {
            false
        }

    fun isAndroidStandardAvailable(): Boolean =
        runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    fun statusSummary(): String = when {
        whisperState.isModelLoaded ->
            "1) whisper.cpp offline active (${whisperState.modelName})"
        isAndroidOnDeviceAvailable() ->
            "2) Android on-device recognizer ready (download ggml-tiny.bin ~75 MB for guaranteed offline HI/Hinglish)"
        isAndroidStandardAvailable() ->
            "3) Online Android STT available only in Hybrid/Online mode. Download ggml-tiny.bin for offline STT."
        else ->
            "Download ggml-tiny.bin (~75 MB) or ggml-base.bin in Settings for offline Hindi/Hinglish STT. Text input active."
    }

    override suspend fun isOfflineAvailable(languageTag: String): Boolean =
        whisperState.isModelLoaded || isAndroidOnDeviceAvailable()

    override suspend fun listenOnce(languageTag: String): SpeechResult =
        listenOnce(languageTag = languageTag, allowOnlineFallback = false, preferOnlineFirst = false)

    suspend fun listenOnce(
        languageTag: String,
        allowOnlineFallback: Boolean,
        preferOnlineFirst: Boolean = false
    ): SpeechResult {
        if (!audioCaptureManager.hasRecordAudioPermission()) {
            return SpeechResult.Unavailable("RECORD_AUDIO permission required for voice input.")
        }

        val locales = candidateLocales(languageTag)

        // Priority 1: Local whisper.cpp GGML model
        if (whisperState.isModelLoaded && WhisperCppNative.isLibraryLoaded && !preferOnlineFirst) {
            return listenWithWhisperCpp(languageTag)
        }

        // Priority 1B (ONLINE mode only when user opted into ONLINE & internet exists)
        if (preferOnlineFirst && allowOnlineFallback && isAndroidStandardAvailable()) {
            val onlineResult = listenWithFallbackChain(locales = locales, onDevice = false)
            if (onlineResult !is SpeechResult.Unavailable) return onlineResult
            if (whisperState.isModelLoaded && WhisperCppNative.isLibraryLoaded) {
                return listenWithWhisperCpp(languageTag)
            }
            return onlineResult
        }

        // Priority 2: Android API 31+ strictly ON-DEVICE SpeechRecognizer with locale fallback chain
        var lastError: SpeechResult.Unavailable? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isAndroidOnDeviceAvailable()) {
            val onDeviceResult = listenWithFallbackChain(locales = locales, onDevice = true)
            if (onDeviceResult !is SpeechResult.Unavailable) return onDeviceResult
            lastError = onDeviceResult
        }

        // Priority 3: Standard Android SpeechRecognizer ONLY in HYBRID/ONLINE modes with internet
        if (allowOnlineFallback && isAndroidStandardAvailable()) {
            return listenWithFallbackChain(locales = locales, onDevice = false)
        }

        if (lastError != null) {
            return SpeechResult.Unavailable(
                "${lastError.reason}\n\nFix: Models & Hybrid AI → Offline STT mein 'Download Whisper Tiny (~75 MB)' dabayein, ya Google Speech offline pack install karein, ya Hybrid/Online mode ON karein."
            )
        }
        return SpeechResult.Unavailable(
            "Offline STT unavailable. Models & Hybrid AI → Offline STT mein 'Download Whisper Tiny (~75 MB)' dabayein, ya text type karein."
        )
    }

    private suspend fun listenWithFallbackChain(
        locales: List<String>,
        onDevice: Boolean
    ): SpeechResult {
        var lastCode = -1
        var lastMsg = ""
        for (locale in locales) {
            val attempt = listenOnceWithAndroid(locale = locale, onDevice = onDevice)
            when (attempt) {
                is AndroidSttAttempt.Success -> return attempt.result
                is AndroidSttAttempt.Error -> {
                    lastCode = attempt.code
                    lastMsg = attempt.message
                    if (attempt.code != SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED &&
                        attempt.code != SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                    ) {
                        return SpeechResult.Unavailable(lastMsg)
                    }
                }
            }
        }
        return SpeechResult.Unavailable(
            if (lastMsg.isNotBlank()) lastMsg
            else "${if (onDevice) "On-device" else "Android"} recognition failed (code=$lastCode: ${describeSpeechError(lastCode)})."
        )
    }

    private suspend fun listenWithWhisperCpp(languageTag: String): SpeechResult =
        withContext(Dispatchers.IO) {
            captureStopSignal = false
            val vad = VoiceActivityDetector(
                sampleRateHz = AudioCaptureManager.DEFAULT_SAMPLE_RATE_HZ,
                minSpeechRms = 0.008f,
                noiseMultiplier = 2.0f,
                calibrationMs = 300L,
                preSpeechBufferMs = 400L,
                minSpeechMs = 180L,
                endpointSilenceMs = 950L
            )
            val endpointHit = java.util.concurrent.atomic.AtomicBoolean(false)

            var started = audioCaptureManager.start(owner = "whisper_auto") { chunk, count ->
                if (!captureStopSignal && !endpointHit.get()) {
                    val ev = vad.processChunk(chunk, count)
                    if (ev == VadEvent.ENDPOINT_DETECTED) {
                        endpointHit.set(true)
                    }
                }
            }
            if (!started) {
                delay(220L)
                started = audioCaptureManager.start(owner = "whisper_auto") { chunk, count ->
                    if (!captureStopSignal && !endpointHit.get()) {
                        val ev = vad.processChunk(chunk, count)
                        if (ev == VadEvent.ENDPOINT_DETECTED) {
                            endpointHit.set(true)
                        }
                    }
                }
            }
            if (!started) {
                return@withContext SpeechResult.Unavailable("Microphone capture failed after retry. Check permission or close other mic apps.")
            }

            val maxWaitMs = 12_000L
            val stepMs = 80L
            var elapsed = 0L
            while (elapsed < maxWaitMs && !captureStopSignal && !endpointHit.get()) {
                delay(stepMs)
                elapsed += stepMs
                if (elapsed >= 6_000L && !vad.isSpeechDetected()) {
                    break
                }
            }

            audioCaptureManager.stop()
            val snapshot = vad.drainRecordedPcm()
            if (snapshot.size < AudioCaptureManager.DEFAULT_SAMPLE_RATE_HZ / 5) {
                snapshot.fill(0)
                return@withContext SpeechResult.NoMatch
            }
            transcribePcmSnapshot(snapshot, languageTag)
        }

    private fun transcribePcmSnapshot(snapshot: ShortArray, languageTag: String): SpeechResult {
        val floats = FloatArray(snapshot.size) { i -> snapshot[i] / 32768.0f }
        snapshot.fill(0)

        val lang = when {
            !whisperState.isMultilingual -> "en"
            languageTag.startsWith("hi-Latn", ignoreCase = true) -> "auto"
            languageTag.startsWith("hi", ignoreCase = true) -> "hi"
            languageTag.startsWith("en", ignoreCase = true) -> "en"
            else -> "auto"
        }
        val startMs = System.currentTimeMillis()
        val rawText = WhisperCppNative.nativeTranscribe(floats, lang, threads = 4).trim()
        val latencyMs = System.currentTimeMillis() - startMs
        val nativeErr = runCatching { WhisperCppNative.nativeGetLastError() }.getOrDefault("")
        val detected = runCatching { WhisperCppNative.nativeGetLastDetectedLanguage() }.getOrDefault(lang)
        val cleaned = VoiceTextCleaner.clean(rawText)

        whisperState = whisperState.copy(
            lastDetectedLanguage = detected,
            lastInferenceMs = latencyMs,
            lastRawTranscript = rawText,
            lastCleanedTranscript = cleaned
        )

        return when {
            nativeErr.isNotBlank() -> SpeechResult.Unavailable("Whisper transcription error: $nativeErr")
            cleaned.isEmpty() -> SpeechResult.NoMatch
            else -> SpeechResult.TextWithConfidence(cleaned, 0.85f)
        }
    }

    private sealed interface AndroidSttAttempt {
        data class Success(val result: SpeechResult) : AndroidSttAttempt
        data class Error(val code: Int, val message: String) : AndroidSttAttempt
    }

    private suspend fun listenOnceWithAndroid(locale: String, onDevice: Boolean): AndroidSttAttempt =
        withContext(Dispatchers.Main) {
            if (onDevice && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                return@withContext AndroidSttAttempt.Error(
                    code = -1,
                    message = "On-device recognizer requires Android 12+."
                )
            }
            suspendCancellableCoroutine<AndroidSttAttempt> { cont ->
                val recognizer = runCatching {
                    if (onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                    } else {
                        SpeechRecognizer.createSpeechRecognizer(context)
                    }
                }.getOrNull()

                if (recognizer == null) {
                    cont.resume(
                        AndroidSttAttempt.Error(
                            code = -2,
                            message = "${if (onDevice) "On-device" else "Android"} SpeechRecognizer could not be created."
                        )
                    )
                    return@suspendCancellableCoroutine
                }

                activeRecognizer = recognizer
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit

                    override fun onError(error: Int) {
                        cleanupRecognizer(recognizer)
                        if (cont.isActive) {
                            when (error) {
                                SpeechRecognizer.ERROR_NO_MATCH,
                                SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                                    cont.resume(AndroidSttAttempt.Success(SpeechResult.NoMatch))
                                else -> {
                                    val label = describeSpeechError(error)
                                    val prefix = if (onDevice) "On-device" else "Android"
                                    cont.resume(
                                        AndroidSttAttempt.Error(
                                            code = error,
                                            message = "$prefix recognition failed ($locale, code=$error: $label)."
                                        )
                                    )
                                }
                            }
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        cleanupRecognizer(recognizer)
                        if (!cont.isActive) return
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val scores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                        val rawText = matches?.firstOrNull()?.trim().orEmpty()
                        val text = VoiceTextCleaner.clean(rawText)
                        whisperState = whisperState.copy(
                            lastRawTranscript = rawText,
                            lastCleanedTranscript = text,
                            lastDetectedLanguage = locale
                        )
                        if (text.isEmpty()) {
                            cont.resume(AndroidSttAttempt.Success(SpeechResult.NoMatch))
                        } else {
                            cont.resume(
                                AndroidSttAttempt.Success(
                                    SpeechResult.TextWithConfidence(text, scores?.firstOrNull() ?: 0.0f)
                                )
                            )
                        }
                    }
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, onDevice)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }

                cont.invokeOnCancellation { cleanupRecognizer(recognizer) }
                runCatching { recognizer.startListening(intent) }.onFailure { err ->
                    cleanupRecognizer(recognizer)
                    if (cont.isActive) {
                        cont.resume(
                            AndroidSttAttempt.Error(
                                code = -3,
                                message = err.message ?: "Unable to start ${if (onDevice) "offline" else "speech"} recognition."
                            )
                        )
                    }
                }
            }
        }

    fun cancelActiveRecognition() {
        captureStopSignal = true
        val r = activeRecognizer
        activeRecognizer = null
        if (r != null) {
            runCatching { r.cancel() }
            runCatching { r.destroy() }
        }
    }

    private fun cleanupRecognizer(recognizer: SpeechRecognizer) {
        if (activeRecognizer === recognizer) activeRecognizer = null
        runCatching { recognizer.destroy() }
    }

    companion object {
        fun candidateLocales(languageTag: String): List<String> = when {
            languageTag.startsWith("hi-Latn", ignoreCase = true) -> listOf("hi-IN", "en-IN", "en-US")
            languageTag.startsWith("hi", ignoreCase = true) -> listOf("hi-IN", "en-IN", "en-US")
            languageTag.startsWith("en-IN", ignoreCase = true) -> listOf("en-IN", "en-US", "hi-IN")
            languageTag.isBlank() -> listOf("en-IN", "en-US", "hi-IN")
            else -> listOf(languageTag, "en-IN", "en-US").distinct()
        }

        /**
         * Checks Whisper GGML binary magic (`lmgg`, `ggml`, `fjgg`, `ggjt`).
         */
        fun hasValidGgmlMagic(file: File): Boolean = runCatching {
            if (file.length() < 4L) return@runCatching false
            FileInputStream(file).use { input ->
                val magic = ByteArray(4)
                val read = input.read(magic)
                if (read != 4) return@runCatching false
                val tag = String(magic, Charsets.US_ASCII)
                tag == "lmgg" || tag == "ggml" || tag == "fjgg" || tag == "ggjt"
            }
        }.getOrDefault(false)

        fun describeSpeechError(code: Int): String = when (code) {
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
            SpeechRecognizer.ERROR_NETWORK -> "Network error"
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
            SpeechRecognizer.ERROR_SERVER -> "Server error"
            SpeechRecognizer.ERROR_CLIENT -> "Client error"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mic permission missing"
            SpeechRecognizer.ERROR_NO_MATCH -> "No speech matched"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech input"
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Language not supported"
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Offline language pack not downloaded"
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "Too many requests"
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "Speech service disconnected"
            else -> "Error $code"
        }
    }
}

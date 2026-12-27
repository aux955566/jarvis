package com.bot.assistant.core.voice

import android.content.Context
import android.content.Intent
import android.content.res.AssetManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

data class VerifiedOfflineVoice(
    val name: String,
    val localeTag: String,
    val isNetworkConnectionRequired: Boolean
)

data class TtsModelValidation(
    val isValid: Boolean,
    val modelDirPath: String,
    val onnxFileName: String? = null,
    val missingFiles: List<String> = emptyList(),
    val summary: String
)

/**
 * Dual-engine strictly offline LocalTTSService:
 *  (a) Primary: k2-fsa/sherpa-onnx OfflineTts (user-imported Hugging Face Piper/VITS ONNX dir
 *      OR bundled Piper Hindi hi_IN-rohan-medium-int8).
 *      Automatically unwraps nested subfolders, generates `tokens.txt` from Piper `*.onnx.json`
 *      (`phoneme_id_map`) when missing, and falls back to bundled `espeak-ng-data/` if absent.
 *  (b) Secondary: Android TextToSpeech strictly verified with `voice.isNetworkConnectionRequired == false`
 */
class TextToSpeechManager(private val context: Context) : SpeechOutput {
    private val audioOutput = AudioOutputService(context)

    @Volatile
    private var androidTts: TextToSpeech? = null

    @Volatile
    private var androidInitDeferred = CompletableDeferred<Boolean>()

    @Volatile
    private var sherpaTts: OfflineTts? = null

    @Volatile
    private var loadedSherpaDir: String? = null

    @Volatile
    private var customPiperDirPath: String? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    var preferSherpaTts: Boolean = true

    @Volatile
    var selectedAndroidVoiceName: String? = null

    @Volatile
    var speechRate: Float = 1.0f

    @Volatile
    var volume: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            audioOutput.setVolume(field)
        }

    @Volatile
    var lastSpokenText: String = ""
        private set

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    var loadedSherpaVoiceLabel: String = "Bundled Piper hi_IN-rohan (not initialized yet)"
        private set

    @Volatile
    var onSpeechFinished: (() -> Unit)? = null

    fun isPaused(): Boolean = audioOutput.isPaused()

    fun setCustomPiperDir(path: String?) {
        val clean = path?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != customPiperDirPath) {
            customPiperDirPath = clean
            if (clean != loadedSherpaDir) {
                runCatching { sherpaTts?.release() }
                sherpaTts = null
                loadedSherpaDir = null
            }
        }
    }

    fun getCustomPiperDir(): String? = customPiperDirPath

    private fun extractAssetDir(assets: AssetManager, assetPath: String, outDir: File) {
        val children = assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            outDir.parentFile?.mkdirs()
            assets.open(assetPath).use { input ->
                FileOutputStream(outDir).use { output -> input.copyTo(output) }
            }
        } else {
            outDir.mkdirs()
            for (child in children) {
                extractAssetDir(assets, "$assetPath/$child", File(outDir, child))
            }
        }
    }

    private fun ensureBundledPiperExtracted(): File {
        val bundledDir = File(context.filesDir, "models/tts/hi_IN-rohan")
        val modelFile = File(bundledDir, "model.onnx")
        val tokensFile = File(bundledDir, "tokens.txt")
        val espeakDir = File(bundledDir, "espeak-ng-data")
        if (!modelFile.exists() || modelFile.length() == 0L || !tokensFile.exists() || !espeakDir.exists()) {
            runCatching {
                extractAssetDir(context.assets, "tts/hi_IN-rohan", bundledDir)
            }.onFailure { err ->
                lastError = "Bundled Piper TTS extract failed: ${err.message}"
            }
        }
        return bundledDir
    }

    suspend fun ensureSherpaTtsInitialized(overrideDirPath: String? = null): Boolean =
        withContext(Dispatchers.IO) {
            val targetPath = overrideDirPath?.takeIf { it.isNotBlank() } ?: customPiperDirPath
            val rawDir = if (!targetPath.isNullOrBlank()) {
                File(targetPath)
            } else {
                ensureBundledPiperExtracted()
            }

            // Auto-unwrap nested subfolder if user imported a zip root folder containing the actual model folder.
            val modelDir = resolveEffectiveModelDir(rawDir)

            if (sherpaTts != null && loadedSherpaDir == modelDir.absolutePath && overrideDirPath == null) {
                return@withContext true
            }

            // Auto-generate tokens.txt from Piper *.onnx.json if missing!
            ensureTokensTxtFromPiperJson(modelDir)

            val validation = validatePiperModelDir(modelDir)
            if (!validation.isValid) {
                lastError = validation.summary
                loadedSherpaVoiceLabel = "TTS invalid: ${validation.missingFiles.joinToString(", ")}"
                return@withContext false
            }

            val onnxFile = File(modelDir, validation.onnxFileName!!)
            val tokensFile = File(modelDir, "tokens.txt")
            val localEspeakDir = File(modelDir, "espeak-ng-data")
            val effectiveEspeakDir = when {
                localEspeakDir.exists() && localEspeakDir.isDirectory -> localEspeakDir
                else -> {
                    // Standard Hugging Face Piper models don't bundle espeak-ng-data; reuse bundled copy!
                    val bundledEspeak = File(ensureBundledPiperExtracted(), "espeak-ng-data")
                    if (bundledEspeak.exists() && bundledEspeak.isDirectory) bundledEspeak else null
                }
            }
            val lexiconFile = File(modelDir, "lexicon.txt")

            runCatching {
                sherpaTts?.release()
                val cfg = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = onnxFile.absolutePath,
                            tokens = tokensFile.absolutePath,
                            dataDir = effectiveEspeakDir?.absolutePath.orEmpty(),
                            lexicon = if (lexiconFile.exists()) lexiconFile.absolutePath else ""
                        ),
                        numThreads = 2,
                        debug = false,
                        provider = "cpu"
                    )
                )
                sherpaTts = OfflineTts(assetManager = null, config = cfg)
                loadedSherpaDir = modelDir.absolutePath
                lastError = ""
                val tag = if (targetPath != null) "Custom Piper" else "Bundled Piper"
                loadedSherpaVoiceLabel = "$tag (${modelDir.name} • ${onnxFile.name})"
                true
            }.getOrElse { err ->
                loadedSherpaDir = null
                lastError = "sherpa-onnx OfflineTts load failed: ${err.message ?: err.javaClass.simpleName}"
                loadedSherpaVoiceLabel = "Sherpa TTS error: ${err.message}"
                false
            }
        }

    suspend fun loadCustomPiperDirectory(dirPath: String): TtsModelValidation = withContext(Dispatchers.IO) {
        val effectiveDir = resolveEffectiveModelDir(File(dirPath))
        ensureTokensTxtFromPiperJson(effectiveDir)
        val validation = validatePiperModelDir(effectiveDir)
        if (!validation.isValid) {
            lastError = validation.summary
            return@withContext validation
        }
        customPiperDirPath = effectiveDir.absolutePath
        val loaded = ensureSherpaTtsInitialized(effectiveDir.absolutePath)
        if (loaded) validation
        else validation.copy(isValid = false, summary = lastError.ifBlank { "Failed to load TTS model." })
    }

    fun unloadSherpaTts() {
        stop()
        runCatching { sherpaTts?.release() }
        sherpaTts = null
        loadedSherpaDir = null
        loadedSherpaVoiceLabel = "TTS unloaded"
    }

    private suspend fun ensureAndroidTtsInitialized(): Boolean {
        val currentDeferred = androidInitDeferred
        if (androidTts != null && currentDeferred.isCompleted) {
            return currentDeferred.await()
        }
        synchronized(this) {
            if (androidTts == null) {
                if (androidInitDeferred.isCompleted) {
                    androidInitDeferred = CompletableDeferred()
                }
                val deferred = androidInitDeferred
                androidTts = TextToSpeech(context.applicationContext) { status ->
                    if (!deferred.isCompleted) {
                        deferred.complete(status == TextToSpeech.SUCCESS)
                    }
                }.also { engine ->
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) { onSpeechFinished?.invoke() }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) { onSpeechFinished?.invoke() }
                    })
                }
            }
        }
        return withTimeoutOrNull(3_000L) { androidInitDeferred.await() } ?: false
    }

    suspend fun listVerifiedOfflineVoices(): List<VerifiedOfflineVoice> {
        if (!ensureAndroidTtsInitialized()) return emptyList()
        val engine = androidTts ?: return emptyList()
        return runCatching {
            engine.voices.orEmpty()
                .filter { !it.isNetworkConnectionRequired }
                .map { v ->
                    VerifiedOfflineVoice(
                        name = v.name,
                        localeTag = v.locale.toLanguageTag(),
                        isNetworkConnectionRequired = false
                    )
                }
                .sortedWith(compareBy({ it.localeTag }, { it.name }))
        }.getOrDefault(emptyList())
    }

    override suspend fun isLanguageAvailable(languageTag: String): Boolean {
        if (preferSherpaTts && ensureSherpaTtsInitialized()) return true
        return findAndroidOfflineVoice(languageTag) != null
    }

    private suspend fun findAndroidOfflineVoice(languageTag: String): Voice? {
        if (!ensureAndroidTtsInitialized()) return null
        val engine = androidTts ?: return null
        val voices = engine.voices.orEmpty().filter { !it.isNetworkConnectionRequired }
        selectedAndroidVoiceName?.let { chosen ->
            voices.firstOrNull { it.name == chosen }?.let { return it }
        }
        val targetLocale = resolveLocale(languageTag)
        val availability = engine.isLanguageAvailable(targetLocale)
        if (availability == TextToSpeech.LANG_MISSING_DATA ||
            availability == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            return voices.firstOrNull { it.locale.language.equals("en", ignoreCase = true) }
        }
        return findBestOfflineVoice(voices.toSet(), targetLocale)
    }

    override suspend fun speak(text: String, languageTag: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        stop()
        stopRequested = false
        lastError = ""
        lastSpokenText = clean

        if (preferSherpaTts && ensureSherpaTtsInitialized()) {
            val result = speakWithSherpaOnnxChunked(clean)
            if (stopRequested) {
                return true
            }
            if (result) {
                onSpeechFinished?.invoke()
                return true
            }
        }

        if (stopRequested) return true

        val voice = findAndroidOfflineVoice(languageTag) ?: run {
            if (lastError.isBlank()) {
                lastError = "No offline TTS voice available. Import a Piper/VITS folder or install an offline Android TTS pack."
            }
            return false
        }
        val engine = androidTts ?: return false
        engine.voice = voice
        engine.setSpeechRate(speechRate.coerceIn(0.6f, 1.5f))
        val params = Bundle().apply {
            @Suppress("DEPRECATION")
            putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS, "false")
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1f))
        }
        val status = engine.speak(clean, TextToSpeech.QUEUE_FLUSH, params, "jarvis_${System.currentTimeMillis()}")
        return status == TextToSpeech.SUCCESS
    }

    suspend fun replayLast(languageTag: String): Boolean {
        val text = lastSpokenText
        if (text.isBlank()) return false
        return speak(text, languageTag)
    }

    fun pause() {
        audioOutput.pause()
        if (audioOutput.isStopped()) {
            androidTts?.stop()
        }
    }

    fun resume() {
        audioOutput.resume()
    }

    private suspend fun speakWithSherpaOnnxChunked(text: String): Boolean = withContext(Dispatchers.IO) {
        val tts = sherpaTts ?: return@withContext false
        val speed = speechRate.coerceIn(0.6f, 1.5f)
        val chunks = splitIntoChunks(text, maxChars = 220)
        if (chunks.isEmpty()) return@withContext false

        var track: android.media.AudioTrack? = null
        var producedAny = false
        try {
            for (chunk in chunks) {
                if (stopRequested) break
                val audio = runCatching { tts.generate(text = chunk, sid = 0, speed = speed) }
                    .onFailure { err -> lastError = "TTS synth failed: ${err.message}" }
                    .getOrNull() ?: continue
                val samples = audio.samples
                if (samples.isEmpty() || stopRequested) continue

                val sampleRate = audio.sampleRate.takeIf { it > 0 } ?: 22050
                if (track == null) {
                    audioOutput.setVolume(volume)
                    track = audioOutput.prepareStream(sampleRate)
                }
                val pcm16 = ShortArray(samples.size) { i ->
                    (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
                producedAny = true
                val ok = audioOutput.writeChunk(track, pcm16)
                if (!ok) break
            }
            if (track != null) {
                audioOutput.finishAndRelease(track, waitMs = 250L)
            }
            producedAny
        } catch (e: Exception) {
            lastError = "AudioTrack playback error: ${e.message ?: e.javaClass.simpleName}"
            if (track != null) audioOutput.stop()
            false
        }
    }

    override fun stop() {
        stopRequested = true
        audioOutput.stop()
        androidTts?.stop()
    }

    override fun shutdown() {
        stop()
        runCatching { sherpaTts?.release() }
        sherpaTts = null
        loadedSherpaDir = null
        androidTts?.stop()
        androidTts?.shutdown()
        androidTts = null
        androidInitDeferred = CompletableDeferred()
    }

    fun openInstallTtsDataIntent(): Intent =
        Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun resolveLocale(languageTag: String): Locale = when {
        languageTag.startsWith("hi-Latn", ignoreCase = true) -> Locale("en", "IN")
        languageTag.startsWith("hi", ignoreCase = true) -> Locale("hi", "IN")
        else -> Locale.forLanguageTag(languageTag).takeIf { it.language.isNotBlank() } ?: Locale("en", "IN")
    }

    companion object {
        /**
         * Recursively locates the folder containing `*.onnx` (up to depth 2) so importing
         * an extracted zip folder with a nested subdirectory works automatically.
         */
        fun resolveEffectiveModelDir(dir: File, maxDepth: Int = 2): File {
            if (!dir.exists() || !dir.isDirectory) return dir
            val directOnnx = dir.listFiles().orEmpty()
                .firstOrNull { it.isFile && it.extension.equals("onnx", true) && it.length() > 0L }
            if (directOnnx != null || maxDepth <= 0) return dir
            val subdirs = dir.listFiles().orEmpty().filter { it.isDirectory && it.name != "espeak-ng-data" }
            for (sub in subdirs) {
                val resolved = resolveEffectiveModelDir(sub, maxDepth - 1)
                if (resolved.listFiles().orEmpty().any { it.isFile && it.extension.equals("onnx", true) && it.length() > 0L }) {
                    return resolved
                }
            }
            return dir
        }

        /**
         * Generates sherpa-onnx compatible `tokens.txt` from a standard Hugging Face Piper
         * `*.onnx.json` config file's `phoneme_id_map` when `tokens.txt` is not already present.
         */
        fun ensureTokensTxtFromPiperJson(dir: File): Boolean {
            val tokensFile = File(dir, "tokens.txt")
            if (tokensFile.exists() && tokensFile.length() > 0L) return true
            val jsonFile = dir.listFiles().orEmpty()
                .firstOrNull { it.isFile && it.name.endsWith(".onnx.json", ignoreCase = true) && it.length() > 0L }
                ?: dir.listFiles().orEmpty()
                    .firstOrNull { it.isFile && it.extension.equals("json", ignoreCase = true) && it.length() > 0L }
                ?: return false

            return runCatching {
                val root = JSONObject(jsonFile.readText(Charsets.UTF_8))
                val mapObj = root.optJSONObject("phoneme_id_map") ?: return@runCatching false
                val pairs = mutableListOf<Pair<String, Int>>()
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val sym = keys.next()
                    val arr = mapObj.optJSONArray(sym) ?: continue
                    if (arr.length() > 0) {
                        val id = arr.optInt(0, -1)
                        if (id >= 0) {
                            pairs.add(sym to id)
                        }
                    }
                }
                if (pairs.isEmpty()) return@runCatching false
                pairs.sortBy { it.second }
                val sb = StringBuilder()
                for ((sym, id) in pairs) {
                    // Skip newline characters that would break line-oriented tokens.txt format
                    if (sym.contains('\n') || sym.contains('\r')) continue
                    sb.append(sym).append(' ').append(id).append('\n')
                }
                if (sb.isEmpty()) return@runCatching false
                tokensFile.writeText(sb.toString(), Charsets.UTF_8)
                true
            }.getOrDefault(false)
        }

        /**
         * Verifies a local/Hugging-Face Piper or VITS TTS folder contains the exact files required
         * by sherpa-onnx `OfflineTts` (`*.onnx`, `tokens.txt`), reporting missing files clearly.
         */
        fun validatePiperModelDir(dir: File): TtsModelValidation {
            if (!dir.exists() || !dir.isDirectory) {
                return TtsModelValidation(
                    isValid = false,
                    modelDirPath = dir.absolutePath,
                    missingFiles = listOf("directory missing"),
                    summary = "TTS directory does not exist: ${dir.absolutePath}"
                )
            }
            val effectiveDir = resolveEffectiveModelDir(dir)
            val files = effectiveDir.listFiles().orEmpty()
            val onnx = files.firstOrNull { it.isFile && it.extension.equals("onnx", true) && it.length() > 0L }
            val hasTokens = File(effectiveDir, "tokens.txt").let { it.exists() && it.length() > 0L }
            val missing = buildList {
                if (onnx == null) add("*.onnx model file")
                if (!hasTokens) add("tokens.txt")
            }
            if (missing.isNotEmpty()) {
                return TtsModelValidation(
                    isValid = false,
                    modelDirPath = effectiveDir.absolutePath,
                    onnxFileName = onnx?.name,
                    missingFiles = missing,
                    summary = "Incomplete TTS model in '${effectiveDir.name}'. Missing: ${missing.joinToString(", ")}. (Tip: Piper models need *.onnx + tokens.txt OR *.onnx.json)"
                )
            }
            return TtsModelValidation(
                isValid = true,
                modelDirPath = effectiveDir.absolutePath,
                onnxFileName = onnx!!.name,
                summary = "Valid Piper/VITS TTS model: ${onnx.name} (${onnx.length() / (1024 * 1024)} MB)"
            )
        }

        /**
         * Splits long LLM responses into sentence-sized chunks for streaming synthesis
         * so playback starts immediately and avoids static buffer memory spikes.
         */
        fun splitIntoChunks(text: String, maxChars: Int = 220): List<String> {
            val normalizedNewlines = text.replace("\r\n", "\n").replace('\r', '\n')
            val cleaned = normalizedNewlines.replace(Regex("[ \\t]+"), " ").trim()
            if (cleaned.isEmpty()) return emptyList()
            if (cleaned.length <= maxChars && !cleaned.contains('\n')) return listOf(cleaned)

            val parts = cleaned.split(Regex("(?<=[.!?।])\\s+|\\n+"))
            val result = mutableListOf<String>()
            val current = StringBuilder()
            for (part in parts) {
                val p = part.trim()
                if (p.isEmpty()) continue
                if (current.isNotEmpty() && current.length + p.length + 1 > maxChars) {
                    result.add(current.toString().trim())
                    current.clear()
                }
                if (p.length <= maxChars) {
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(p)
                } else {
                    var start = 0
                    while (start < p.length) {
                        var end = minOf(start + maxChars, p.length)
                        if (end < p.length) {
                            val space = p.lastIndexOf(' ', end)
                            if (space > start) end = space
                        }
                        val piece = p.substring(start, end).trim()
                        if (piece.isNotEmpty()) result.add(piece)
                        start = if (end < p.length && p[end] == ' ') end + 1 else end
                    }
                }
            }
            if (current.isNotEmpty()) result.add(current.toString().trim())
            return result
        }

        internal fun findBestOfflineVoice(voices: Set<Voice>, target: Locale): Voice? {
            val offlineOnly = voices.filter { !it.isNetworkConnectionRequired }
            return offlineOnly.firstOrNull {
                it.locale.language.equals(target.language, ignoreCase = true) &&
                    it.locale.country.equals(target.country, ignoreCase = true)
            } ?: offlineOnly.firstOrNull {
                it.locale.language.equals(target.language, ignoreCase = true)
            }
        }
    }
}

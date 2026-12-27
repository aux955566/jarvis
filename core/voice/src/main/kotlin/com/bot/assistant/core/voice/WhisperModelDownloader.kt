package com.bot.assistant.core.voice

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

data class WhisperModelPreset(
    val id: String,
    val title: String,
    val fileName: String,
    val approxSizeLabel: String,
    val downloadUrl: String,
    val description: String
)

/**
 * Direct HTTPS downloader for official multilingual Whisper GGML models (`ggerganov/whisper.cpp`).
 * Streams into app-private `filesDir/models/whisper/` with progress, cancel, free-space check,
 * `.part` atomic rename, relative redirect resolution, and GGML magic header verification.
 */
object WhisperModelDownloader {

    val PRESETS: List<WhisperModelPreset> = listOf(
        WhisperModelPreset(
            id = "whisper-tiny",
            title = "Whisper Tiny (Multilingual)",
            fileName = "ggml-tiny.bin",
            approxSizeLabel = "~75 MB",
            downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin",
            description = "Fastest offline Hindi / Hinglish / English speech recognition."
        ),
        WhisperModelPreset(
            id = "whisper-base",
            title = "Whisper Base (Multilingual)",
            fileName = "ggml-base.bin",
            approxSizeLabel = "~142 MB",
            downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin",
            description = "Higher accuracy offline Hindi / Hinglish / English STT."
        )
    )

    private val cancelFlag = AtomicBoolean(false)

    fun cancelDownload() {
        cancelFlag.set(true)
    }

    suspend fun downloadWhisperModel(
        preset: WhisperModelPreset,
        targetDir: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        cancelFlag.set(false)
        runCatching {
            targetDir.mkdirs()
            val dest = File(targetDir, preset.fileName)
            val tmp = File(targetDir, "${preset.fileName}.part")
            if (tmp.exists()) tmp.delete()

            var currentUrl = preset.downloadUrl
            var conn: HttpURLConnection? = null
            var redirects = 0
            while (redirects < 6) {
                val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "JARVIS-Android/0.3.2")
                }
                val code = c.responseCode
                if (code in 301..308) {
                    val loc = c.getHeaderField("Location")
                        ?: error("Redirect without Location header (HTTP $code).")
                    c.disconnect()
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                    continue
                }
                conn = c
                break
            }

            val active = conn ?: error("Too many redirects while contacting Hugging Face.")
            try {
                val code = active.responseCode
                if (code !in 200..299) {
                    error("Download failed (HTTP $code). Check internet and retry.")
                }
                val totalBytes = active.contentLengthLong
                if (totalBytes > 0L && targetDir.usableSpace < totalBytes + 32L * 1024L * 1024L) {
                    error("Insufficient storage for ${preset.title}.")
                }

                active.inputStream.use { input ->
                    FileOutputStream(tmp).use { output ->
                        val buf = ByteArray(128 * 1024)
                        var downloaded = 0L
                        var lastReport = 0L
                        while (true) {
                            if (cancelFlag.get()) error("Whisper download cancelled.")
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            if (downloaded - lastReport >= 1024L * 1024L) {
                                lastReport = downloaded
                                onProgress(downloaded, totalBytes)
                            }
                        }
                        onProgress(downloaded, totalBytes)
                    }
                }
            } finally {
                active.disconnect()
            }

            if (!SpeechRecognitionManager.hasValidGgmlMagic(tmp)) {
                tmp.delete()
                error("Downloaded file is not a valid Whisper GGML binary (bad header).")
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            dest
        }
    }
}

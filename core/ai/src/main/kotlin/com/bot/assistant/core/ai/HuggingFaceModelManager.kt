package com.bot.assistant.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

data class HuggingFaceModelPreset(
    val id: String,
    val title: String,
    val fileName: String,
    val approxSizeLabel: String,
    val approxSizeBytes: Long,
    val minRamLabel: String,
    val downloadUrl: String,
    val description: String
)

/**
 * Curated mobile-friendly GGUF models hosted publicly on Hugging Face +
 * direct streaming HTTPS downloader into app-private `filesDir/models/llm/`.
 */
object HuggingFaceModelManager {

    val PRESETS: List<HuggingFaceModelPreset> = listOf(
        HuggingFaceModelPreset(
            id = "qwen2.5-0.5b-q4",
            title = "Qwen2.5 0.5B Instruct (Q4_K_M)",
            fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            approxSizeLabel = "~398 MB",
            approxSizeBytes = 417_000_000L,
            minRamLabel = "4 GB+ RAM",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            description = "Fastest lightweight Hindi/Hinglish/English model for phones."
        ),
        HuggingFaceModelPreset(
            id = "qwen2.5-1.5b-q4",
            title = "Qwen2.5 1.5B Instruct (Q4_K_M)",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            approxSizeLabel = "~1.12 GB",
            approxSizeBytes = 1_120_000_000L,
            minRamLabel = "6 GB+ RAM",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            description = "Best quality balance for Hinglish & tool proposals."
        ),
        HuggingFaceModelPreset(
            id = "llama-3.2-1b-q4",
            title = "Llama 3.2 1B Instruct (Q4_K_M)",
            fileName = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            approxSizeLabel = "~808 MB",
            approxSizeBytes = 847_000_000L,
            minRamLabel = "4–6 GB RAM",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            description = "Strong English & fast conversational responses."
        )
    )

    private val cancelFlag = AtomicBoolean(false)

    fun cancelDownload() {
        cancelFlag.set(true)
    }

    /**
     * Normalizes either a full Hugging Face `.gguf` URL or `blob/main` URL into a direct `resolve/main` URL.
     */
    fun normalizeDownloadUrl(input: String): String {
        val trimmed = input.trim()
        return trimmed.replace("/blob/", "/resolve/")
    }

    suspend fun downloadGguf(
        rawUrl: String,
        targetDir: File,
        preferredFileName: String?,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        cancelFlag.set(false)
        runCatching {
            val normalized = normalizeDownloadUrl(rawUrl)
            if (!normalized.startsWith("https://")) {
                error("Only HTTPS Hugging Face URLs are supported.")
            }
            targetDir.mkdirs()

            val fileName = preferredFileName?.takeIf { it.endsWith(".gguf", true) }
                ?: normalized.substringAfterLast("/").substringBefore("?")
                    .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    .let { if (it.endsWith(".gguf", true)) it else "hf_model.gguf" }

            val dest = File(targetDir, fileName)
            val tmp = File(targetDir, "$fileName.part")
            if (tmp.exists()) tmp.delete()

            var currentUrl = normalized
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
                    error("Hugging Face returned HTTP $code. Check URL or repository access.")
                }
                val totalBytes = active.contentLengthLong
                if (totalBytes > 0L && targetDir.usableSpace < totalBytes + 64L * 1024L * 1024L) {
                    error("Insufficient storage: ${LocalLLMManager.formatBytes(targetDir.usableSpace)} free, need ${LocalLLMManager.formatBytes(totalBytes)}.")
                }

                active.inputStream.use { input ->
                    FileOutputStream(tmp).use { output ->
                        val buf = ByteArray(128 * 1024)
                        var downloaded = 0L
                        var lastReport = 0L
                        while (true) {
                            if (cancelFlag.get()) {
                                error("Download cancelled by user.")
                            }
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            if (downloaded - lastReport >= 2L * 1024L * 1024L) {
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

            if (!LocalLLMManager.hasValidGgufMagic(tmp)) {
                tmp.delete()
                error("Downloaded file is not a valid GGUF binary (bad header).")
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

package com.bot.assistant.core.security

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

data class ModelVerificationResult(
    val isValid: Boolean,
    val message: String,
    val sha256: String? = null
)

/**
 * Verifies integrity (magic header, minimum size, and optional SHA-256 digest)
 * of locally imported or downloaded GGUF LLM and Whisper GGML .bin model files.
 */
object ModelIntegrityVerifier {

    private const val MIN_MODEL_BYTES = 1L * 1024L * 1024L // 1 MB

    fun verifyGgufFile(
        file: File,
        expectedSha256: String = "",
        minBytes: Long = MIN_MODEL_BYTES
    ): ModelVerificationResult {
        if (!file.exists() || !file.isFile) {
            return ModelVerificationResult(false, "GGUF model file does not exist.")
        }
        if (!file.canRead()) {
            return ModelVerificationResult(false, "GGUF model file is not readable.")
        }
        if (file.length() < minBytes) {
            return ModelVerificationResult(
                false,
                "GGUF model file is too small (${file.length()} bytes). Download or import may be incomplete."
            )
        }
        val header = ByteArray(4)
        FileInputStream(file).use { input ->
            if (input.read(header) != 4) {
                return ModelVerificationResult(false, "Unable to read GGUF header.")
            }
        }
        val magic = String(header, Charsets.US_ASCII)
        if (magic != "GGUF") {
            return ModelVerificationResult(
                false,
                "Invalid GGUF header (found '$magic'). Only valid GGUF v2/v3 models are supported."
            )
        }
        return verifyOptionalSha256(file, expectedSha256, "GGUF model verified.")
    }

    fun verifyWhisperBinFile(
        file: File,
        expectedSha256: String = "",
        minBytes: Long = MIN_MODEL_BYTES
    ): ModelVerificationResult {
        if (!file.exists() || !file.isFile) {
            return ModelVerificationResult(false, "Whisper .bin file does not exist.")
        }
        if (!file.canRead()) {
            return ModelVerificationResult(false, "Whisper .bin file is not readable.")
        }
        if (file.length() < minBytes) {
            return ModelVerificationResult(
                false,
                "Whisper .bin file is too small (${file.length()} bytes). Download or import may be incomplete."
            )
        }
        val header = ByteArray(4)
        FileInputStream(file).use { input ->
            if (input.read(header) != 4) {
                return ModelVerificationResult(false, "Unable to read Whisper .bin header.")
            }
        }
        // whisper.cpp GGML magic is "lmgg" (0x67676d6c in little-endian) or "ggml"
        val magic = String(header, Charsets.US_ASCII)
        val validMagic = magic == "lmgg" || magic == "ggml" || magic == "fjgg" || magic == "ggjt"
        if (!validMagic) {
            return ModelVerificationResult(
                false,
                "Invalid Whisper GGML header. Please use a genuine whisper.cpp ggml-*.bin model file."
            )
        }
        return verifyOptionalSha256(file, expectedSha256, "Whisper model verified.")
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verifyOptionalSha256(
        file: File,
        expectedSha256: String,
        okMessage: String
    ): ModelVerificationResult {
        val expected = expectedSha256.trim().lowercase()
        if (expected.isBlank()) {
            return ModelVerificationResult(true, okMessage)
        }
        val actual = sha256Hex(file)
        return if (MessageDigest.isEqual(actual.toByteArray(Charsets.US_ASCII), expected.toByteArray(Charsets.US_ASCII))) {
            ModelVerificationResult(true, okMessage, actual)
        } else {
            ModelVerificationResult(
                false,
                "SHA-256 checksum mismatch! Expected ${expected.take(12)}..., got ${actual.take(12)}...",
                actual
            )
        }
    }
}

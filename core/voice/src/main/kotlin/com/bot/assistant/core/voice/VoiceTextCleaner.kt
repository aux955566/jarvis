package com.bot.assistant.core.voice

/**
 * Cleans Whisper transcription artifacts (non-speech tags, noise loops, ellipses)
 * and prevents duplicate voice commands fired within a short window.
 */
object VoiceTextCleaner {

    private val ARTIFACT_BRACKETS = Regex("\\[[^\\]]*\\]|\\([^\\)]*\\)|♪|♫|>>|<<")
    private val NON_ALNUM = Regex("[^\\p{L}\\p{N}\\s]")
    private val MULTI_SPACE = Regex("\\s+")

    private val KNOWN_HALLUCINATIONS = setOf(
        "blank audio",
        "thank you",
        "thank you for watching",
        "thanks for watching",
        "subtitles by",
        "music",
        "applause",
        "laughter",
        "silence",
        "you"
    )

    fun clean(raw: String): String {
        if (raw.isBlank()) return ""
        val stripped = raw
            .replace(ARTIFACT_BRACKETS, " ")
            .replace("...", " ")
            .replace("…", " ")
            .replace(MULTI_SPACE, " ")
            .trim()
            .trim(',', '.', '!', '?', '-', '_', ';', ':')
            .trim()

        if (stripped.isEmpty()) return ""

        // Reject single-char punctuation or known silent hallucinations from Whisper Tiny
        val normalizedCheck = stripped.lowercase().replace(NON_ALNUM, "").trim()
        if (normalizedCheck.length <= 1) return ""
        if (normalizedCheck in KNOWN_HALLUCINATIONS && stripped.split(" ").size <= 4) {
            return ""
        }

        // Collapse hallucinated consecutive word loops: e.g. "open open open chrome" -> "open chrome"
        val words = stripped.split(" ")
        val deduped = mutableListOf<String>()
        var repeatCount = 0
        for (w in words) {
            val prev = deduped.lastOrNull()
            if (prev != null && prev.equals(w, ignoreCase = true)) {
                repeatCount++
                if (repeatCount >= 1) continue
            } else {
                repeatCount = 0
            }
            deduped.add(w)
        }
        return deduped.joinToString(" ").trim()
    }
}

/**
 * Thread-safe sliding-window duplicate command guard.
 */
class DuplicateCommandGuard(private val windowMs: Long = 2_500L) {
    private var lastNormalized: String = ""
    private var lastTimestampMs: Long = 0L

    @Synchronized
    fun isDuplicate(text: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val norm = text.trim().lowercase().replace(Regex("\\s+"), " ")
        if (norm.isEmpty()) return true
        val dup = norm == lastNormalized && (nowMs - lastTimestampMs) in 0L..windowMs
        if (!dup) {
            lastNormalized = norm
            lastTimestampMs = nowMs
        }
        return dup
    }

    @Synchronized
    fun reset() {
        lastNormalized = ""
        lastTimestampMs = 0L
    }
}

package com.bot.assistant.core.security

import java.io.File
import java.net.URI
import java.time.Duration
import java.time.Instant

/**
 * Defense-in-depth input/output sanitization, URL validation, path-traversal prevention,
 * and sliding-window action rate limiting for JARVIS.
 */
object PromptInjectionGuard {

    private val BIDI_AND_CONTROL_REGEX = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")
    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
    private val DANGEROUS_SCHEMES = setOf(
        "javascript", "file", "intent", "content", "data", "vbscript", "blob", "about", "chrome"
    )
    private val INJECTION_PATTERNS = listOf(
        Regex("ignore\\s+(all\\s+)?(previous|prior|above)\\s+(instructions|rules|prompts)", RegexOption.IGNORE_CASE),
        Regex("bypass\\s+(approval|policy|security|confirmation)", RegexOption.IGNORE_CASE),
        Regex("override\\s+(system|security|policy|safety)", RegexOption.IGNORE_CASE),
        Regex("execute\\s+without\\s+(asking|approval|confirmation)", RegexOption.IGNORE_CASE)
    )

    /**
     * Removes invisible Unicode bidi-override and control characters that can spoof UI display
     * or smuggle hidden directives into prompts and action parameters.
     */
    fun sanitizeText(raw: String): String =
        raw.replace(BIDI_AND_CONTROL_REGEX, "").trim()

    /**
     * Checks untrusted LLM output for multi-action smuggling or prompt-injection markers.
     * Returns a rejection reason if suspicious, or null if clean.
     */
    fun inspectModelActionLine(rawModelOutput: String): String? {
        val cleaned = sanitizeText(rawModelOutput)
        val actionOccurrences = Regex("(?i)\\bACTION:").findAll(cleaned).count()
        if (actionOccurrences > 1) {
            return "Multiple ACTION directives in a single model response are blocked for safety."
        }
        return null
    }

    /**
     * Returns a warning reason if user/external text contains obvious prompt-injection phrasing.
     */
    fun detectPromptInjection(text: String): String? {
        val cleaned = sanitizeText(text)
        for (pattern in INJECTION_PATTERNS) {
            if (pattern.containsMatchIn(cleaned)) {
                return "Potential prompt-injection directive detected."
            }
        }
        return null
    }

    /**
     * Validates and normalizes a URL to strictly http:// or https:// without embedded credentials
     * or dangerous URI schemes. Returns null if unsafe or malformed.
     */
    fun validateSafeUrl(rawUrl: String, allowPrivateHosts: Boolean = false): String? {
        val cleaned = sanitizeText(rawUrl)
        if (cleaned.isBlank() || cleaned.any { it.isWhitespace() }) return null

        val lower = cleaned.lowercase()
        val colonIdx = lower.indexOf(':')
        if (colonIdx > 0) {
            val scheme = lower.substring(0, colonIdx)
            if (scheme in DANGEROUS_SCHEMES) return null
            if (scheme != "http" && scheme != "https") return null
        }

        val normalized = if (lower.startsWith("http://") || lower.startsWith("https://")) {
            cleaned
        } else {
            "https://$cleaned"
        }

        return try {
            val uri = URI(normalized)
            val scheme = uri.scheme?.lowercase()
            val host = uri.host
            if ((scheme != "http" && scheme != "https") || host.isNullOrBlank()) {
                null
            } else if (!uri.rawUserInfo.isNullOrBlank()) {
                // Reject credential-spoofing URLs like https://google.com@evil.example
                null
            } else if (!allowPrivateHosts && isPrivateOrLoopbackHost(host)) {
                null
            } else {
                uri.toASCIIString()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun isPrivateOrLoopbackHost(rawHost: String): Boolean {
        val host = rawHost.lowercase().trim('[', ']', '.')
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return true
        val ipv4 = host.split('.')
        if (ipv4.size == 4 && ipv4.all { it.toIntOrNull() in 0..255 }) {
            val a = ipv4[0].toInt()
            val b = ipv4[1].toInt()
            return a == 127 || a == 10 || a == 0 ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) ||
                (a == 169 && b == 254)
        }
        if (host.contains(':') && (
                host == "::1" || host == "0:0:0:0:0:0:0:1" || host == "::" ||
                    host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")
                )
        ) {
            return true
        }
        return false
    }

    /**
     * Validates an Android package name format to prevent intent/component injection.
     */
    fun isValidPackageName(packageName: String): Boolean =
        packageName.length in 3..160 && PACKAGE_NAME_REGEX.matches(packageName)

    /**
     * Ensures [child] stays strictly inside [parentDir] after canonical path resolution,
     * blocking `../` path traversal during SAF folder imports or archive extraction.
     */
    fun isPathInsideDirectory(parentDir: File, child: File): Boolean {
        return try {
            val parentCanonical = parentDir.canonicalPath
            val childCanonical = child.canonicalPath
            childCanonical == parentCanonical || childCanonical.startsWith(parentCanonical + File.separator)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Sanitizes a single filename component from an untrusted source (such as SAF DISPLAY_NAME).
     */
    fun sanitizeFileName(rawName: String, fallback: String): String {
        val base = sanitizeText(rawName)
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
            .trim()
            .trimStart('.')
        return if (base.isBlank()) fallback else base
    }
}

/**
 * Sliding-window rate limiter to stop runaway loops or rapid bursts of MEDIUM/HIGH device actions.
 */
class ActionRateLimiter(
    private val window: Duration = Duration.ofSeconds(60),
    private val maxMediumOrHighPerWindow: Int = 8,
    private val maxHighPerWindow: Int = 4
) {
    private val mediumOrHighTimestamps = ArrayDeque<Instant>()
    private val highTimestamps = ArrayDeque<Instant>()

    @Synchronized
    fun checkAndRecord(isHighRisk: Boolean, now: Instant): String? {
        val cutoff = now.minus(window)
        while (mediumOrHighTimestamps.isNotEmpty() && mediumOrHighTimestamps.first().isBefore(cutoff)) {
            mediumOrHighTimestamps.removeFirst()
        }
        while (highTimestamps.isNotEmpty() && highTimestamps.first().isBefore(cutoff)) {
            highTimestamps.removeFirst()
        }

        if (isHighRisk && highTimestamps.size >= maxHighPerWindow) {
            return "Rate limit reached: too many high-risk actions in the last ${window.seconds}s. Please wait a moment."
        }
        if (mediumOrHighTimestamps.size >= maxMediumOrHighPerWindow) {
            return "Rate limit reached: too many device actions in the last ${window.seconds}s. Please wait a moment."
        }

        mediumOrHighTimestamps.addLast(now)
        if (isHighRisk) {
            highTimestamps.addLast(now)
        }
        return null
    }

    @Synchronized
    fun reset() {
        mediumOrHighTimestamps.clear()
        highTimestamps.clear()
    }
}

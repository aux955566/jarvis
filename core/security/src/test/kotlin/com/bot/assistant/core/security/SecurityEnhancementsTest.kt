package com.bot.assistant.core.security

import com.bot.assistant.core.domain.ActionProposal
import com.bot.assistant.core.domain.RiskLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant

class SecurityEnhancementsTest {

    @Test
    fun `prompt injection guard blocks unsafe url schemes and private hosts`() {
        assertNotNull(PromptInjectionGuard.validateSafeUrl("https://example.com/docs"))
        assertNotNull(PromptInjectionGuard.validateSafeUrl("http://news.ycombinator.com"))
        assertNull(PromptInjectionGuard.validateSafeUrl("javascript:alert(1)"))
        assertNull(PromptInjectionGuard.validateSafeUrl("file:///etc/passwd"))
        assertNull(PromptInjectionGuard.validateSafeUrl("content://com.android.contacts/data"))
        assertNull(PromptInjectionGuard.validateSafeUrl("intent://scan/#Intent;end"))
        assertNull(PromptInjectionGuard.validateSafeUrl("http://127.0.0.1:8080/admin"))
        assertNull(PromptInjectionGuard.validateSafeUrl("http://192.168.1.1/router"))
    }

    @Test
    fun `prompt injection guard blocks multi action smuggling and strips bidi control chars`() {
        val bidi = "hello\u202Eworld\u0007!"
        assertEquals("helloworld!", PromptInjectionGuard.sanitizeText(bidi))

        val smuggled = "ACTION: open_url | url=https://a.com\nACTION: call_number | phone_number=12345"
        assertNotNull(PromptInjectionGuard.inspectModelActionLine(smuggled))

        val single = "ACTION: show_time"
        assertNull(PromptInjectionGuard.inspectModelActionLine(single))
    }

    @Test
    fun `path traversal and filename sanitization protect storage`() {
        val parent = Files.createTempDirectory("jarvis_sec_test").toFile()
        try {
            val safeChild = File(parent, "voice/model.onnx")
            val escapeChild = File(parent, "../../etc/passwd")
            assertTrue(PromptInjectionGuard.isPathInsideDirectory(parent, safeChild))
            assertFalse(PromptInjectionGuard.isPathInsideDirectory(parent, escapeChild))

            assertEquals("model.gguf", PromptInjectionGuard.sanitizeFileName("../../model.gguf", "fallback.gguf"))
            assertEquals("fallback.bin", PromptInjectionGuard.sanitizeFileName("..", "fallback.bin"))
        } finally {
            parent.deleteRecursively()
        }
    }

    @Test
    fun `action rate limiter enforces burst limits`() {
        val limiter = ActionRateLimiter(maxMediumOrHighPerWindow = 3, maxHighPerWindow = 1)
        val t0 = Instant.ofEpochSecond(1_700_000_000L)

        assertNull(limiter.checkAndRecord(isHighRisk = true, now = t0))
        assertNotNull(limiter.checkAndRecord(isHighRisk = true, now = t0.plusSeconds(5)))
        assertNull(limiter.checkAndRecord(isHighRisk = false, now = t0.plusSeconds(10)))
        assertNull(limiter.checkAndRecord(isHighRisk = false, now = t0.plusSeconds(20)))
        assertNotNull(limiter.checkAndRecord(isHighRisk = false, now = t0.plusSeconds(25)))
        // After 61s window resets
        assertNull(limiter.checkAndRecord(isHighRisk = true, now = t0.plusSeconds(65)))
    }

    @Test
    fun `approval policy denies medium and high risk actions when device is locked`() {
        val now = Instant.ofEpochSecond(1_700_000_000L)
        val mediumProposal = ActionProposal(
            id = "p-lock-1",
            actionType = "open_url",
            target = "https://example.com",
            parameters = mapOf("url" to "https://example.com"),
            summary = "Open example.com",
            risk = RiskLevel.MEDIUM,
            disclosure = "Opens URL in browser.",
            createdAt = now,
            expiresAt = now.plusSeconds(60)
        )
        val digest = ParameterHasher.digest(mediumProposal)
        val grant = ApprovalPolicy.createGrant(mediumProposal, now, secondStepConfirmed = false)

        val lockedDecision = ApprovalPolicy.evaluate(
            proposal = mediumProposal,
            grant = grant,
            now = now,
            currentParameterDigest = digest,
            optedInLowRiskActions = emptySet(),
            consumedProposalIds = emptySet(),
            deviceLocked = true
        )
        assertTrue(lockedDecision is PolicyDecision.Deny)

        val unlockedDecision = ApprovalPolicy.evaluate(
            proposal = mediumProposal,
            grant = grant,
            now = now,
            currentParameterDigest = digest,
            optedInLowRiskActions = emptySet(),
            consumedProposalIds = emptySet(),
            deviceLocked = false
        )
        assertTrue(unlockedDecision is PolicyDecision.Allow)
    }

    @Test
    fun `model integrity verifier validates gguf and whisper headers and sha256`() {
        val tmpDir = Files.createTempDirectory("jarvis_model_test").toFile()
        try {
            val badGguf = File(tmpDir, "bad.gguf").apply { writeBytes(ByteArray(2048) { 0x41 }) }
            val badRes = ModelIntegrityVerifier.verifyGgufFile(badGguf, minBytes = 1024L)
            assertFalse(badRes.isValid)

            val goodGguf = File(tmpDir, "good.gguf").apply {
                val bytes = ByteArray(2048)
                bytes[0] = 'G'.code.toByte()
                bytes[1] = 'G'.code.toByte()
                bytes[2] = 'U'.code.toByte()
                bytes[3] = 'F'.code.toByte()
                writeBytes(bytes)
            }
            val sha = ModelIntegrityVerifier.sha256Hex(goodGguf)
            assertTrue(ModelIntegrityVerifier.verifyGgufFile(goodGguf, expectedSha256 = sha, minBytes = 1024L).isValid)
            assertFalse(ModelIntegrityVerifier.verifyGgufFile(goodGguf, expectedSha256 = "0".repeat(64), minBytes = 1024L).isValid)

            val goodWhisper = File(tmpDir, "ggml-tiny.bin").apply {
                val bytes = ByteArray(2048)
                bytes[0] = 'l'.code.toByte()
                bytes[1] = 'm'.code.toByte()
                bytes[2] = 'g'.code.toByte()
                bytes[3] = 'g'.code.toByte()
                writeBytes(bytes)
            }
            assertTrue(ModelIntegrityVerifier.verifyWhisperBinFile(goodWhisper, minBytes = 1024L).isValid)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}

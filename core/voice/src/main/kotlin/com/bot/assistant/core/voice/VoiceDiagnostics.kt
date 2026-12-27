package com.bot.assistant.core.voice

/**
 * Live telemetry snapshot for the Voice Diagnostics module.
 */
data class VoiceDiagnosticsSnapshot(
    val micStatus: String = "Checking…",
    val micPermission: String = "Unknown",
    val whisperStatus: String = "Not loaded",
    val whisperInferenceStatus: String = "Idle",
    val whisperLatencyMs: Long = 0L,
    val detectedLanguage: String = "—",
    val lastRawTranscript: String = "",
    val lastCleanedTranscript: String = "",
    val qwenStatus: String = "Not loaded",
    val qwenLatencyMs: Long = 0L,
    val ttsStatus: String = "Checking…",
    val ttsLatencyMs: Long = 0L,
    val inputDevice: String = "Default Mic",
    val outputDevice: String = "Default Speaker",
    val lastErrorOrRecovery: String = "OK",
    val pipelineLog: List<String> = emptyList()
)

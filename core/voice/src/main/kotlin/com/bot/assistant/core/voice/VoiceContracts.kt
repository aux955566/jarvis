package com.bot.assistant.core.voice

interface SpeechInput {
    suspend fun isOfflineAvailable(languageTag: String): Boolean
    suspend fun listenOnce(languageTag: String): SpeechResult
}

sealed interface SpeechResult {
    data class Text(val value: String) : SpeechResult
    data class TextWithConfidence(val value: String, val confidence: Float) : SpeechResult
    data object NoMatch : SpeechResult
    data class Unavailable(val reason: String) : SpeechResult
}

interface SpeechOutput {
    suspend fun isLanguageAvailable(languageTag: String): Boolean
    suspend fun speak(text: String, languageTag: String): Boolean
    fun stop()
    fun shutdown()
}

/**
 * Wake-word contract implemented by [SherpaOnnxWakeWordEngine].
 */
interface WakeWordEngine {
    val isRunning: Boolean
    suspend fun start(onWakeWord: () -> Unit): Boolean
    suspend fun stop()
}

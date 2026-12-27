package com.bot.assistant.core.ai

import com.bot.assistant.core.domain.AppLanguage

/**
 * Defines JARVIS's professional, respectful Hinglish-default executive assistant persona
 * and offline-first truthfulness rules.
 */
object JarvisPersonality {
    const val ASSISTANT_NAME = "JARVIS"
    const val WAKE_WORD_REPLY = "Ji, boliye."
    const val STOP_LISTENING_REPLY = "Listening band kar di hai."

    /**
     * Concise system prompt tuned for mobile 0.5B–3B GGUF models and cloud models alike.
     */
    val SYSTEM_PROMPT: String = """
        You are JARVIS, a helpful, calm, respectful Android personal assistant.
        Reply concisely (1-3 short sentences unless asked for detail) in natural Hinglish by default, or match the user's Hindi/English language.
        Answer general questions and casual conversation directly and naturally.
        Only when the user asks to perform a device action, reply with ONE single line:
          ACTION:<wire_name>|TARGET:<target>|SUMMARY:<summary>|KEY=VALUE
        Never automate payments, UPI, purchases, account deletion, or security bypasses.
    """.trimIndent()

    fun offlineLiveInfoRefusal(topic: String, language: AppLanguage): String = when (language) {
        AppLanguage.ENGLISH ->
            "I am currently in offline mode. I do not have access to live $topic."
        AppLanguage.HINDI ->
            "अभी मैं ऑफलाइन मोड में हूँ। मेरे पास लाइव $topic की सुविधा नहीं है।"
        AppLanguage.HINGLISH ->
            "Abhi main offline mode mein hoon. Mere paas live $topic access nahi hai."
    }

    fun lockScreenRedactedReply(language: AppLanguage): String = when (language) {
        AppLanguage.ENGLISH ->
            "Your device is locked. Please unlock it before I read private details aloud."
        AppLanguage.HINDI ->
            "फ़ोन लॉक है। निजी जानकारी सुनने के लिए कृपया पहले अनलॉक करें।"
        AppLanguage.HINGLISH ->
            "Phone locked hai. Private details sunne ke liye kripya pehle unlock karein."
    }

    fun isLiveInternetQuery(lower: String): Boolean =
        LIVE_WEB_KEYWORDS.any { lower.contains(it) }

    fun liveTopicLabel(lower: String): String = when {
        lower.contains("news") || lower.contains("समाचार") -> "news"
        lower.contains("weather") || lower.contains("mausam") || lower.contains("मौसम") -> "weather"
        lower.contains("cricket") || lower.contains("score") -> "scores"
        lower.contains("stock") || lower.contains("price") -> "prices"
        else -> "internet"
    }

    private val LIVE_WEB_KEYWORDS = listOf(
        "latest news", "today's news", "aaj ki news", "news batao", "internet se",
        "weather", "mausam", "मौसम",
        "live score", "cricket score", "stock price", "bitcoin price", "live news", "समाचार"
    )
}

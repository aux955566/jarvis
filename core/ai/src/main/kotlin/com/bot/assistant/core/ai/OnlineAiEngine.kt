package com.bot.assistant.core.ai

import com.bot.assistant.core.domain.OnlineAiProvider
import com.bot.assistant.core.security.PromptInjectionGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class OnlineAiConfig(
    val provider: OnlineAiProvider,
    val apiKey: String,
    val baseUrl: String,
    val modelName: String
)

data class OnlineAiResponse(
    val ok: Boolean,
    val text: String,
    val latencyMs: Long,
    val errorDetail: String = ""
)

/**
 * Pure Android HttpURLConnection + org.json client for Online/Hybrid AI.
 * Supports:
 *  - Google Gemini REST API (generativelanguage.googleapis.com)
 *  - Any OpenAI-compatible endpoint (OpenAI, Groq, OpenRouter, Ollama/LM Studio on LAN)
 * Validates endpoint URLs, supports multi-turn history, and honors user temperature/maxTokens.
 */
class OnlineAiEngine {

    suspend fun chat(
        config: OnlineAiConfig,
        systemPrompt: String,
        userMessage: String,
        timeoutMs: Int = 20_000,
        history: List<LlmTurn> = emptyList(),
        temperature: Float = 0.7f,
        maxTokens: Int = 320
    ): OnlineAiResponse = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val isLocalOllama = config.baseUrl.contains("127.0.0.1") ||
            config.baseUrl.contains("localhost") ||
            config.baseUrl.contains("192.168.") ||
            config.baseUrl.contains("10.")

        if (config.apiKey.isBlank() && !isLocalOllama) {
            return@withContext OnlineAiResponse(
                ok = false,
                text = "",
                latencyMs = System.currentTimeMillis() - startMs,
                errorDetail = "API key missing. Add your ${config.provider.displayLabel} key in Models & TTS settings."
            )
        }

        val effectiveBase = config.baseUrl.trimEnd('/').ifBlank { config.provider.defaultBaseUrl }
        if (PromptInjectionGuard.validateSafeUrl(effectiveBase, allowPrivateHosts = isLocalOllama) == null) {
            return@withContext OnlineAiResponse(
                ok = false,
                text = "",
                latencyMs = System.currentTimeMillis() - startMs,
                errorDetail = "Invalid or unsafe API Base URL. Use a valid http:// or https:// endpoint."
            )
        }

        val clampedTemp = temperature.coerceIn(0.0f, 1.5f).toDouble()
        val clampedMaxTokens = maxTokens.coerceIn(64, 1024)

        return@withContext try {
            when (config.provider) {
                OnlineAiProvider.GEMINI -> callGemini(
                    config.copy(baseUrl = effectiveBase),
                    systemPrompt,
                    userMessage,
                    history,
                    clampedTemp,
                    clampedMaxTokens,
                    timeoutMs,
                    startMs
                )
                OnlineAiProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(
                    config.copy(baseUrl = effectiveBase),
                    systemPrompt,
                    userMessage,
                    history,
                    clampedTemp,
                    clampedMaxTokens,
                    timeoutMs,
                    startMs
                )
            }
        } catch (e: Exception) {
            OnlineAiResponse(
                ok = false,
                text = "",
                latencyMs = System.currentTimeMillis() - startMs,
                errorDetail = e.message ?: e.javaClass.simpleName
            )
        }
    }

    private fun callGemini(
        config: OnlineAiConfig,
        systemPrompt: String,
        userMessage: String,
        history: List<LlmTurn>,
        temperature: Double,
        maxTokens: Int,
        timeoutMs: Int,
        startMs: Long
    ): OnlineAiResponse {
        val model = config.modelName.ifBlank { OnlineAiProvider.GEMINI.defaultModel }
        val url = URL("${config.baseUrl}/v1beta/models/$model:generateContent")

        val contents = JSONArray()
        for (turn in history) {
            val geminiRole = if (turn.role == "assistant") "model" else "user"
            contents.put(
                JSONObject()
                    .put("role", geminiRole)
                    .put("parts", JSONArray().put(JSONObject().put("text", turn.content)))
            )
        }
        if (history.lastOrNull()?.let { it.role == "user" && it.content == userMessage } != true) {
            contents.put(
                JSONObject()
                    .put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", userMessage)))
            )
        }

        val payload = JSONObject().apply {
            put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
            )
            put("contents", contents)
            put(
                "generationConfig",
                JSONObject().put("temperature", temperature).put("maxOutputTokens", maxTokens)
            )
        }

        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            // Pass Gemini API key via header instead of URL query parameter so it never leaks in logs/proxies.
            setRequestProperty("x-goog-api-key", config.apiKey)
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            val latency = System.currentTimeMillis() - startMs
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
                return OnlineAiResponse(false, "", latency, "HTTP $code: ${msg ?: body.take(180)}")
            }
            val text = JSONObject(body)
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?.trim()
                .orEmpty()
            return if (text.isNotEmpty()) {
                OnlineAiResponse(true, text, latency)
            } else {
                OnlineAiResponse(false, "", latency, "Empty response from Gemini.")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun callOpenAiCompatible(
        config: OnlineAiConfig,
        systemPrompt: String,
        userMessage: String,
        history: List<LlmTurn>,
        temperature: Double,
        maxTokens: Int,
        timeoutMs: Int,
        startMs: Long
    ): OnlineAiResponse {
        val endpoint = if (config.baseUrl.endsWith("/chat/completions")) config.baseUrl else "${config.baseUrl}/chat/completions"
        val model = config.modelName.ifBlank { OnlineAiProvider.OPENAI_COMPATIBLE.defaultModel }

        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
        for (turn in history) {
            messages.put(JSONObject().put("role", turn.role).put("content", turn.content))
        }
        if (history.lastOrNull()?.let { it.role == "user" && it.content == userMessage } != true) {
            messages.put(JSONObject().put("role", "user").put("content", userMessage))
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("temperature", temperature)
            put("max_tokens", maxTokens)
            put("messages", messages)
        }

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            if (config.apiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${config.apiKey}")
            }
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            val latency = System.currentTimeMillis() - startMs
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
                return OnlineAiResponse(false, "", latency, "HTTP $code: ${msg ?: body.take(180)}")
            }
            val text = JSONObject(body)
                .optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?.trim()
                .orEmpty()
            return if (text.isNotEmpty()) {
                OnlineAiResponse(true, text, latency)
            } else {
                OnlineAiResponse(false, "", latency, "Empty response from API.")
            }
        } finally {
            conn.disconnect()
        }
    }
}

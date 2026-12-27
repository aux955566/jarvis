package com.bot.assistant.core.ai

/**
 * Callback interface invoked by native llama.cpp for each complete UTF-8 decoded token piece.
 * Returning false cancels generation immediately.
 */
fun interface LlamaTokenCallback {
    fun onToken(piece: String): Boolean
}

/**
 * Real JNI gateway into libjarvis_llama_jni.so (compiled from official ggml-org/llama.cpp).
 */
object LlamaCppNative {
    val isLibraryLoaded: Boolean by lazy {
        runCatching {
            System.loadLibrary("jarvis_llama_jni")
            true
        }.getOrDefault(false)
    }

    external fun nativeLoadModel(path: String, contextSize: Int, threads: Int): Boolean
    external fun nativeGetLastError(): String
    external fun nativeUnloadModel()
    external fun nativeRequestStop()
    external fun nativeIsLoaded(): Boolean
    external fun nativeGenerateStream(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        callback: LlamaTokenCallback
    ): String

    external fun nativeGenerateWithHistory(
        systemPrompt: String,
        roles: Array<String>,
        contents: Array<String>,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        callback: LlamaTokenCallback
    ): String
}

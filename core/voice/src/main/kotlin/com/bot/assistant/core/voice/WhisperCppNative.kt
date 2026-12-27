package com.bot.assistant.core.voice

/**
 * Real JNI gateway into libjarvis_whisper_jni.so (compiled from official ggml-org/whisper.cpp).
 */
object WhisperCppNative {
    val isLibraryLoaded: Boolean by lazy {
        runCatching {
            System.loadLibrary("jarvis_whisper_jni")
            true
        }.getOrDefault(false)
    }

    external fun nativeLoadModel(path: String): Boolean
    external fun nativeGetLastError(): String
    external fun nativeIsMultilingual(): Boolean
    external fun nativeGetLastDetectedLanguage(): String
    external fun nativeFreeModel()
    external fun nativeIsLoaded(): Boolean
    external fun nativeTranscribe(samples: FloatArray, language: String, threads: Int): String
}

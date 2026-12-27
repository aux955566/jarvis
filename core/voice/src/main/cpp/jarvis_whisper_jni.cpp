#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <cmath>
#include <mutex>
#include <string>
#include <vector>

#include "whisper.h"

#define LOG_TAG "JarvisWhisperJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_whisper_mutex;
whisper_context* g_wctx = nullptr;
std::string g_whisper_last_error;
std::string g_last_detected_lang = "unknown";
bool g_is_multilingual = false;

jstring new_java_utf8_string(JNIEnv* env, const std::string& utf8) {
    if (utf8.empty()) return env->NewStringUTF("");
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(utf8.size()));
    if (!bytes) return env->NewStringUTF("");
    env->SetByteArrayRegion(
        bytes, 0, static_cast<jsize>(utf8.size()),
        reinterpret_cast<const jbyte*>(utf8.data())
    );
    jclass str_cls = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(str_cls, "<init>", "([BLjava/lang/String;)V");
    jstring charset = env->NewStringUTF("UTF-8");
    jstring result = static_cast<jstring>(env->NewObject(str_cls, ctor, bytes, charset));
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(str_cls);
    return result ? result : env->NewStringUTF("");
}

void free_locked() {
    if (g_wctx != nullptr) {
        whisper_free(g_wctx);
        g_wctx = nullptr;
    }
    g_is_multilingual = false;
    g_last_detected_lang = "unknown";
}
} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_bot_assistant_core_voice_WhisperCppNative_nativeGetLastError(
    JNIEnv* env,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    return new_java_utf8_string(env, g_whisper_last_error);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_bot_assistant_core_voice_WhisperCppNative_nativeIsMultilingual(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    return g_is_multilingual ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_bot_assistant_core_voice_WhisperCppNative_nativeGetLastDetectedLanguage(
    JNIEnv* env,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    return new_java_utf8_string(env, g_last_detected_lang);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_bot_assistant_core_voice_WhisperCppNative_nativeLoadModel(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring jpath
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    g_whisper_last_error.clear();
    free_locked();

    const char* path = env->GetStringUTFChars(jpath, nullptr);
    if (!path) {
        g_whisper_last_error = "Invalid Whisper model path (null).";
        return JNI_FALSE;
    }
    std::string path_str(path);
    env->ReleaseStringUTFChars(jpath, path);

    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false; // CPU arm64-v8a baseline
    g_wctx = whisper_init_from_file_with_params(path_str.c_str(), cparams);
    if (!g_wctx) {
        g_whisper_last_error = "whisper_init_from_file_with_params failed for " + path_str +
                               ". Verify valid GGML binary and available RAM.";
        LOGE("%s", g_whisper_last_error.c_str());
        return JNI_FALSE;
    }
    g_is_multilingual = (whisper_is_multilingual(g_wctx) != 0);
    LOGI("Loaded whisper GGML model: %s (multilingual=%d)", path_str.c_str(), g_is_multilingual ? 1 : 0);
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_bot_assistant_core_voice_WhisperCppNative_nativeFreeModel(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    free_locked();
    LOGI("Freed whisper model");
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_bot_assistant_core_voice_WhisperCppNative_nativeIsLoaded(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    return g_wctx != nullptr ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_bot_assistant_core_voice_WhisperCppNative_nativeTranscribe(
    JNIEnv* env,
    jobject /*thiz*/,
    jfloatArray jsamples,
    jstring jlang,
    jint threads
) {
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    g_whisper_last_error.clear();
    if (!g_wctx) {
        g_whisper_last_error = "Whisper model is not loaded.";
        return new_java_utf8_string(env, "");
    }
    if (!jsamples) {
        g_whisper_last_error = "Audio buffer is null.";
        return new_java_utf8_string(env, "");
    }

    jsize n_samples = env->GetArrayLength(jsamples);
    if (n_samples <= 0) {
        g_whisper_last_error = "Audio buffer is empty.";
        return new_java_utf8_string(env, "");
    }

    std::vector<float> pcm(static_cast<size_t>(n_samples));
    env->GetFloatArrayRegion(jsamples, 0, n_samples, pcm.data());

    // Gentle automatic gain normalization for quiet Android VOICE_RECOGNITION mics.
    float peak = 0.0f;
    for (float s : pcm) {
        float a = std::fabs(s);
        if (a > peak) peak = a;
    }
    if (peak > 0.004f && peak < 0.25f) {
        float gain = std::min(12.0f, 0.75f / peak);
        for (float& s : pcm) {
            s = std::max(-1.0f, std::min(1.0f, s * gain));
        }
    }

    // Pad very short clips (< 1.2s at 16 kHz) with 250ms trailing silence so whisper.cpp
    // does not truncate final syllables.
    if (pcm.size() < 19200u) {
        pcm.resize(pcm.size() + 4000u, 0.0f);
    }

    const char* lang_c = jlang ? env->GetStringUTFChars(jlang, nullptr) : nullptr;
    std::string requested_lang = (lang_c && lang_c[0] != '\0') ? lang_c : "auto";
    if (lang_c) env->ReleaseStringUTFChars(jlang, lang_c);

    // If model is English-only (e.g. tiny.en.bin), force "en" instead of failing on "hi" or "auto".
    std::string effective_lang = g_is_multilingual ? requested_lang : "en";

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_progress = false;
    params.print_special = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.translate = false;
    params.no_context = true;
    params.single_segment = false;
    params.suppress_blank = true;
    params.suppress_nst = true;       // Suppress [MUSIC], [BLANK_AUDIO], (laughter) hallucinations
    params.no_speech_thold = 0.78f;   // Tolerant enough for short Hindi/Hinglish voice commands
    params.max_tokens = 128;          // Allow full commands while stopping looping hallucinations
    params.temperature = 0.0f;
    params.n_threads = std::max(1, threads > 0 ? threads : 4);
    params.language = effective_lang.c_str();
    // CRITICAL: whisper.cpp returns EARLY without transcribing if params.detect_language == true!
    params.detect_language = false;

    int rc = whisper_full(g_wctx, params, pcm.data(), static_cast<int>(pcm.size()));
    if (rc != 0) {
        g_whisper_last_error = "whisper_full failed with error code " + std::to_string(rc);
        LOGE("%s", g_whisper_last_error.c_str());
        return new_java_utf8_string(env, "");
    }

    int lang_id = whisper_full_lang_id(g_wctx);
    const char* det = (lang_id >= 0) ? whisper_lang_str(lang_id) : nullptr;
    g_last_detected_lang = det ? det : effective_lang;

    int n_seg = whisper_full_n_segments(g_wctx);
    std::string out;
    for (int i = 0; i < n_seg; ++i) {
        const char* txt = whisper_full_get_segment_text(g_wctx, i);
        if (txt) {
            if (!out.empty()) out.push_back(' ');
            out.append(txt);
        }
    }
    LOGI("Whisper transcribed %d segments (lang=%s, requested=%s, samples=%zu, peak=%.3f)",
         n_seg, g_last_detected_lang.c_str(), requested_lang.c_str(), pcm.size(), peak);
    return new_java_utf8_string(env, out);
}

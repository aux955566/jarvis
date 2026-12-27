#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <type_traits>
#include <vector>

#include "llama.h"

#define LOG_TAG "JarvisLlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_mutex;
std::mutex g_log_mutex;
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
uint32_t g_n_ctx = 0;
std::string g_last_error;
std::string g_recent_log_error;
std::atomic<bool> g_stop_requested{false};
std::atomic<bool> g_backend_initialized{false};

std::string get_recent_log_error() {
    std::lock_guard<std::mutex> lk(g_log_mutex);
    return g_recent_log_error;
}

void clear_recent_log_error() {
    std::lock_guard<std::mutex> lk(g_log_mutex);
    g_recent_log_error.clear();
}

void llama_log_callback(enum ggml_log_level level, const char* text, void* /*user_data*/) {
    if (!text) return;
    if (level == GGML_LOG_LEVEL_ERROR) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "%s", text);
        std::string msg(text);
        while (!msg.empty() && (msg.back() == '\n' || msg.back() == '\r')) msg.pop_back();
        if (!msg.empty()) {
            std::lock_guard<std::mutex> lk(g_log_mutex);
            g_recent_log_error = msg.substr(0, std::min<size_t>(msg.size(), 240));
        }
    }
}

void ensure_backend() {
    bool expected = false;
    if (g_backend_initialized.compare_exchange_strong(expected, true)) {
        llama_log_set(llama_log_callback, nullptr);
        llama_backend_init();
    }
}

// Compatibility bridge for llama_sampler_init_penalties:
// Newer llama.cpp takes 4 args (penalty_last_n, penalty_repeat, penalty_freq, penalty_present);
// Older llama.cpp took 5 args (n_vocab, penalty_last_n, penalty_repeat, penalty_freq, penalty_present).
template <typename Fn>
auto create_penalties_sampler_impl(Fn fn, const llama_vocab* /*vocab*/, int)
    -> decltype(fn(int32_t{}, float{}, float{}, float{})) {
    return fn(64, 1.08f, 0.0f, 0.0f);
}

template <typename Fn>
auto create_penalties_sampler_impl(Fn fn, const llama_vocab* vocab, long)
    -> decltype(fn(int32_t{}, int32_t{}, float{}, float{}, float{})) {
    return fn(llama_vocab_n_tokens(vocab), 64, 1.08f, 0.0f, 0.0f);
}

llama_sampler* create_penalties_sampler(const llama_vocab* vocab) {
    return create_penalties_sampler_impl(&llama_sampler_init_penalties, vocab, 0);
}

/**
 * Safely creates a Java String from arbitrary standard UTF-8 bytes
 * (avoids CheckJNI SIGABRT caused by NewStringUTF on 4-byte emoji or Devanagari Modified UTF-8).
 */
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

/**
 * Splits off the largest complete valid UTF-8 prefix from `pending`,
 * leaving any trailing incomplete multibyte codepoint bytes for the next token.
 */
std::string pop_complete_utf8(std::string& pending) {
    if (pending.empty()) return "";
    size_t len = pending.size();
    size_t check = len;
    size_t limit = len > 3 ? len - 3 : 0;
    while (check > limit) {
        unsigned char c = static_cast<unsigned char>(pending[check - 1]);
        if ((c & 0x80) == 0x00) {
            break;
        } else if ((c & 0xC0) == 0xC0) {
            size_t expected_len = 0;
            if ((c & 0xE0) == 0xC0) expected_len = 2;
            else if ((c & 0xF0) == 0xE0) expected_len = 3;
            else if ((c & 0xF8) == 0xF0) expected_len = 4;
            size_t available = len - (check - 1);
            if (expected_len > 0 && available < expected_len) {
                std::string complete = pending.substr(0, check - 1);
                pending.erase(0, check - 1);
                return complete;
            }
            break;
        }
        --check;
    }
    std::string complete = pending;
    pending.clear();
    return complete;
}

std::string format_prompt_messages(
    const llama_model* model,
    const std::vector<std::pair<std::string, std::string>>& history
) {
    const char* tmpl = llama_model_chat_template(model, nullptr);
    if (tmpl != nullptr && std::strlen(tmpl) > 0) {
        std::vector<llama_chat_message> msgs;
        msgs.reserve(history.size());
        for (const auto& pair : history) {
            msgs.push_back({pair.first.c_str(), pair.second.c_str()});
        }
        int32_t needed = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, nullptr, 0);
        if (needed > 0 && needed < 65536) {
            std::string out(static_cast<size_t>(needed) + 1, '\0');
            int32_t written = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, out.data(), needed + 1);
            if (written > 0) {
                out.resize(static_cast<size_t>(written));
                return out;
            }
        }
    }
    // Safe ChatML fallback (matches Qwen2.5 Instruct GGUF models & many chat GGUFs).
    std::string out;
    for (const auto& pair : history) {
        out += "<|im_start|>" + pair.first + "\n" + pair.second + "<|im_end|>\n";
    }
    out += "<|im_start|>assistant\n";
    return out;
}

std::string jstring_to_std(JNIEnv* env, jstring js) {
    if (!js) return "";
    const char* chars = env->GetStringUTFChars(js, nullptr);
    if (!chars) return "";
    std::string s(chars);
    env->ReleaseStringUTFChars(js, chars);
    return s;
}

void unload_locked() {
    if (g_ctx != nullptr) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_n_ctx = 0;
}

jstring run_generation_locked(
    JNIEnv* env,
    const std::vector<std::pair<std::string, std::string>>& history,
    jint max_tokens,
    jfloat temperature,
    jfloat top_p,
    jobject callback
) {
    g_last_error.clear();
    clear_recent_log_error();
    if (!g_model || !g_ctx) {
        g_last_error = "Local LLM model is not loaded.";
        return new_java_utf8_string(env, "");
    }
    g_stop_requested.store(false);

    std::string prompt = format_prompt_messages(g_model, history);
    const llama_vocab* vocab = llama_model_get_vocab(g_model);

    // Clear KV cache cleanly before evaluating the bounded prompt+history buffer.
    llama_memory_clear(llama_get_memory(g_ctx), true);

    int32_t n_prompt = -llama_tokenize(
        vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, true, true
    );
    if (n_prompt <= 0) {
        g_last_error = "Prompt tokenization failed (size=" + std::to_string(n_prompt) + ").";
        LOGE("%s", g_last_error.c_str());
        return new_java_utf8_string(env, "");
    }
    if (g_n_ctx > 64 && static_cast<uint32_t>(n_prompt) >= g_n_ctx - 32u) {
        g_last_error = "Conversation context overflow (" + std::to_string(n_prompt) +
                       " tokens >= ctx " + std::to_string(g_n_ctx) + "). Start a new chat or reduce history turns.";
        LOGE("%s", g_last_error.c_str());
        return new_java_utf8_string(env, "");
    }

    std::vector<llama_token> tokens(static_cast<size_t>(n_prompt));
    if (llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), tokens.data(), n_prompt, true, true) < 0) {
        g_last_error = "Prompt tokenization second pass failed.";
        LOGE("%s", g_last_error.c_str());
        return new_java_utf8_string(env, "");
    }

    jclass cb_class = callback ? env->GetObjectClass(callback) : nullptr;
    jmethodID on_token = cb_class ? env->GetMethodID(cb_class, "onToken", "(Ljava/lang/String;)Z") : nullptr;

    const int32_t batch_cap = 256;
    for (int32_t i = 0; i < n_prompt; i += batch_cap) {
        if (g_stop_requested.load()) break;
        int32_t chunk = std::min(batch_cap, n_prompt - i);
        llama_batch batch = llama_batch_get_one(tokens.data() + i, chunk);
        if (llama_decode(g_ctx, batch) != 0) {
            std::string log_err = get_recent_log_error();
            g_last_error = "llama_decode failed during prompt eval at offset " + std::to_string(i) +
                           (log_err.empty() ? "" : ": " + log_err);
            LOGE("%s", g_last_error.c_str());
            if (cb_class) env->DeleteLocalRef(cb_class);
            return new_java_utf8_string(env, "");
        }
    }

    float clamped_temp = std::max(0.0f, std::min(1.5f, static_cast<float>(temperature)));
    float clamped_top_p = std::max(0.1f, std::min(1.0f, static_cast<float>(top_p)));

    llama_sampler* smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, create_penalties_sampler(vocab));
    if (clamped_temp <= 0.01f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(clamped_top_p, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(clamped_temp));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    std::string full_output;
    std::string pending_utf8;
    int32_t max_room = g_n_ctx > static_cast<uint32_t>(n_prompt + 4)
        ? static_cast<int32_t>(g_n_ctx - static_cast<uint32_t>(n_prompt) - 4u)
        : 64;
    int32_t limit = std::min(max_tokens > 0 ? max_tokens : 256, max_room);
    char piece_buf[256];

    for (int32_t step = 0; step < limit; ++step) {
        if (g_stop_requested.load()) break;

        llama_token next_tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, next_tok)) break;

        int32_t n_piece = llama_token_to_piece(vocab, next_tok, piece_buf, sizeof(piece_buf) - 1, 0, false);
        if (n_piece > 0) {
            pending_utf8.append(piece_buf, static_cast<size_t>(n_piece));
            std::string emit = pop_complete_utf8(pending_utf8);
            if (!emit.empty()) {
                full_output.append(emit);
                if (callback && on_token) {
                    jstring jtok = new_java_utf8_string(env, emit);
                    if (jtok) {
                        jboolean keep_going = env->CallBooleanMethod(callback, on_token, jtok);
                        env->DeleteLocalRef(jtok);
                        if (env->ExceptionCheck()) {
                            env->ExceptionClear();
                            break;
                        }
                        if (keep_going == JNI_FALSE) break;
                    }
                }
            }
        }

        llama_batch step_batch = llama_batch_get_one(&next_tok, 1);
        if (llama_decode(g_ctx, step_batch) != 0) {
            std::string log_err = get_recent_log_error();
            g_last_error = "llama_decode stopped at step " + std::to_string(step) +
                           (log_err.empty() ? "" : ": " + log_err);
            LOGE("%s", g_last_error.c_str());
            break;
        }
    }

    if (!pending_utf8.empty()) {
        full_output.append(pending_utf8);
        if (callback && on_token && !g_stop_requested.load()) {
            jstring jtok = new_java_utf8_string(env, pending_utf8);
            if (jtok) {
                env->CallBooleanMethod(callback, on_token, jtok);
                env->DeleteLocalRef(jtok);
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                }
            }
        }
    }

    llama_sampler_free(smpl);
    if (cb_class) env->DeleteLocalRef(cb_class);
    return new_java_utf8_string(env, full_output);
}
} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_bot_assistant_core_ai_LlamaCppNative_nativeGetLastError(
    JNIEnv* env,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return new_java_utf8_string(env, g_last_error);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_bot_assistant_core_ai_LlamaCppNative_nativeLoadModel(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring jpath,
    jint context_size,
    jint threads
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_stop_requested.store(false);
    g_last_error.clear();
    clear_recent_log_error();
    ensure_backend();
    unload_locked();

    std::string path_str = jstring_to_std(env, jpath);
    if (path_str.empty()) {
        g_last_error = "Invalid model path (empty or null).";
        return JNI_FALSE;
    }

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0; // CPU arm64-v8a baseline (no GPU backend claimed)
    // llama.cpp b13721 replaced use_mmap/use_mlock with load_mode: MMAP enables mmap without mlock.
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;
    g_model = llama_model_load_from_file(path_str.c_str(), mparams);
    if (!g_model) {
        std::string log_err = get_recent_log_error();
        g_last_error = "llama_model_load_from_file failed" +
                       (log_err.empty()
                            ? ". Check GGUF architecture, quantization, and free RAM."
                            : (": " + log_err));
        LOGE("Failed to load GGUF model: %s (%s)", path_str.c_str(), g_last_error.c_str());
        return JNI_FALSE;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = context_size >= 512 ? static_cast<uint32_t>(context_size) : 2048u;
    cparams.n_batch = 256u;
    // CRITICAL FIX: modern llama.cpp requires n_ubatch <= n_batch (default n_ubatch is 512).
    cparams.n_ubatch = 256u;
    cparams.n_threads = threads > 0 ? threads : 4;
    cparams.n_threads_batch = threads > 0 ? threads : 4;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        std::string log_err = get_recent_log_error();
        g_last_error = "Model opened, but llama_init_from_model failed for ctx=" +
                       std::to_string(cparams.n_ctx) +
                       (log_err.empty() ? ". Try lower context (1024)." : (": " + log_err));
        LOGE("%s", g_last_error.c_str());
        unload_locked();
        return JNI_FALSE;
    }

    g_n_ctx = cparams.n_ctx;
    LOGI("Loaded GGUF model successfully (ctx=%u, batch=%u, ubatch=%u, threads=%d)",
         g_n_ctx, cparams.n_batch, cparams.n_ubatch, cparams.n_threads);
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_bot_assistant_core_ai_LlamaCppNative_nativeUnloadModel(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    g_stop_requested.store(true);
    std::lock_guard<std::mutex> lock(g_mutex);
    unload_locked();
    LOGI("Unloaded GGUF model");
}

extern "C" JNIEXPORT void JNICALL
Java_com_bot_assistant_core_ai_LlamaCppNative_nativeRequestStop(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    g_stop_requested.store(true);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_bot_assistant_core_ai_LlamaCppNative_nativeIsLoaded(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return (g_model != nullptr && g_ctx != nullptr) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_bot_assistant_core_ai_LlamaCppNative_nativeGenerateStream(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring jsystem_prompt,
    jstring juser_prompt,
    jint max_tokens,
    jobject callback
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    std::vector<std::pair<std::string, std::string>> history = {
        {"system", jstring_to_std(env, jsystem_prompt)},
        {"user", jstring_to_std(env, juser_prompt)}
    };
    return run_generation_locked(env, history, max_tokens, 0.70f, 0.90f, callback);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_bot_assistant_core_ai_LlamaCppNative_nativeGenerateWithHistory(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring jsystem_prompt,
    jobjectArray jroles,
    jobjectArray jcontents,
    jint max_tokens,
    jfloat temperature,
    jfloat top_p,
    jobject callback
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    std::vector<std::pair<std::string, std::string>> history;
    std::string sys = jstring_to_std(env, jsystem_prompt);
    if (!sys.empty()) {
        history.emplace_back("system", sys);
    }
    if (jroles && jcontents) {
        jsize n_roles = env->GetArrayLength(jroles);
        jsize n_contents = env->GetArrayLength(jcontents);
        jsize count = std::min(n_roles, n_contents);
        for (jsize i = 0; i < count; ++i) {
            auto jr = static_cast<jstring>(env->GetObjectArrayElement(jroles, i));
            auto jc = static_cast<jstring>(env->GetObjectArrayElement(jcontents, i));
            std::string role = jstring_to_std(env, jr);
            std::string content = jstring_to_std(env, jc);
            if (jr) env->DeleteLocalRef(jr);
            if (jc) env->DeleteLocalRef(jc);
            if (!role.empty() && !content.empty()) {
                history.emplace_back(std::move(role), std::move(content));
            }
        }
    }
    return run_generation_locked(env, history, max_tokens, temperature, top_p, callback);
}

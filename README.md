# JARVIS — Local-First Hybrid Android AI Assistant (`0.4.1-voice-pipeline-pro`)

Native Android personal assistant built with **Kotlin**, **Jetpack Compose + Material 3**, and a **multi-module clean architecture**. Powered by real `arm64-v8a` native engines compiled from GitHub (`llama.cpp`, `whisper.cpp`, and `sherpa-onnx`), with zero silent cloud fallback in `OFFLINE` mode.

> New: main agent + sub-agents and Accessibility phone control. See `SETUP_HINGLISH.md` and `AGENTS.md`.

## Key Capabilities
- **Local LLM = Central Brain (`ggml-org/llama.cpp` `b13721`)**:
  - `libjarvis_llama_jni.so` loads any user-selected or Hugging Face-downloaded `.gguf` model (default ctx `2048`, options `1024`/`2048`/`4096`) with UTF-8 safe streaming Kotlin `Flow` output (byte-accumulator handles Devanagari/emoji safely), multi-turn `nativeGenerateWithHistory`, configurable `temperature` / `maxTokens` / `maxContextTurns`, GGUF magic header check, `llama_log_set` diagnostics, and auto-reload on startup.
- **Voice Pipeline (`0.4.1-voice-pipeline-pro`)**:
  - `MIC → AudioCapture (owner-based PCM handover) → Adaptive VAD (noise-floor calibration, 400ms pre-speech ring buffer, click filter, 1000ms endpointing) → Whisper.cpp (tiny/base GGML) → VoiceTextCleaner + DuplicateCommandGuard → CommandRouter / ApprovalEngine → Local Qwen LLM → Sentence-chunked Offline TTS → AudioTrack Output`.
  - **Critical upstream Whisper fix**: `params.detect_language = false` with `language = "auto"` (prevents `whisper_full()` from exiting early with 0 transcribed segments).
  - Queries `whisper_is_multilingual()` and `whisper_full_lang_id()` to verify model language capability and report detected language.
  - Wake Word anti-echo fix: awaits `isSpeaking == false` + settle pause before opening mic after `"Hey JARVIS"`.
  - Supports **Automatic** and **Manual** voice modes, `"switch to text mode"` voice command, and `"shutdown"` / `"power off"` critical safety blocking.
  - **Dedicated Voice Diagnostics Module** in **Models & TTS**: live mic connection, permission status, Whisper load/multilingual/inference latency, detected language, raw/cleaned transcript, Qwen status/latency, TTS status/latency, audio input/output devices, recovery/error status, and timestamped pipeline log.
- **Offline TTS & Audio Routing**:
  - Primary: Bundled Piper Hindi neural voice (`assets/tts/hi_IN-rohan/`) or imported custom Hugging Face Piper/VITS ONNX folder (`OpenDocumentTree` with file/config validation) via `k2-fsa/sherpa-onnx` `v2.0.4`.
  - Secondary: Verified offline Android TTS voices (`isNetworkConnectionRequired == false`).
  - `AudioOutputService` (`AudioTrack.MODE_STREAM`, `AudioFocus`, sentence chunking, pause/resume/stop/volume/replayLast).
- **Hugging Face Direct GGUF & Whisper Downloaders**:
  - Built-in mobile-friendly LLM presets + custom `.gguf` URL downloader and one-tap Whisper (`ggml-tiny.bin ~75 MB`, `ggml-base.bin ~142 MB`) downloader with progress, cancel, free-space check, and `.part` atomic rename.
- **Hybrid Mode (`OFFLINE` / `HYBRID` / `ONLINE`)**: Default `OFFLINE` (zero network calls). Optional user-configured Gemini / OpenAI-compatible / Groq / Ollama endpoints when explicitly switched.
- **Permissions Dashboard & Multi-Conversation Storage**:
  - Live `PermissionService` with `ON_RESUME` recheck.
  - Room `BotDatabase` v3 (`conversations` + `chat_messages` + `audit_events` + `reminders` + `timers` + `notes`).
- **Expanded Command Router (`50` allowlisted actions)** gated by `ApprovalEngine`.

## Safety & Approval Invariants
- `CRITICAL` actions (payments, UPI, purchases, account deletion, security changes, shutdown/power off) are **permanently blocked**.
- `HIGH` risk actions (calls, SMS, WhatsApp, email drafts) require **two-step explicit confirmation** showing exact recipient and content.
- `MEDIUM` risk actions require confirmation; `LOW` risk actions execute when opted in or in `AUTO` mode.
- Every LLM proposal (local or online) must pass `StructuredActionParser` → `AllowlistedCommandRouter` → `ApprovalEngine` (SHA-256 digest binding, 60s expiry, single-use grant).

## Architecture
- `:app` — Navigation, `AppContainer`, `BotViewModel`, `MainActivity`
- `:core:common` — `Clock`, `IdGenerator`, result helpers
- `:core:domain` — Models (`OutputMode`, `OperationMode`, `AssistantNetworkMode`), repositories, `AllowlistedCommandRouter`
- `:core:security` — `ParameterHasher` (SHA-256), `ApprovalPolicy`, `ApprovalEngine`
- `:core:ai` — `LocalLLMService`, `LocalLLMManager`, `LlamaCppNative` (`libjarvis_llama_jni.so`), `OnlineAiEngine`, `OfflineChatFallback`, `HuggingFaceModelManager`, `RuleBasedAssistantEngine`, `StructuredActionParser`, `JarvisPersonality`
- `:core:data` — Room `BotDatabase` v3, DataStore `DataStoreSettingsRepository`
- `:core:voice` — `AudioCaptureManager`, `AudioOutputService`, `VoiceActivityDetector`, `VoiceTextCleaner`, `DuplicateCommandGuard`, `VoiceDiagnostics`, `SherpaOnnxWakeWordEngine`, `SpeechRecognitionManager` (`libjarvis_whisper_jni.so`), `WhisperModelDownloader`, `TextToSpeechManager`, `VoiceForegroundService`
- `:platform:android` — `AndroidActionBoundary` / `AndroidPlatformExecutor`, `PermissionService`
- `:feature:hud`, `:feature:assistant` (incl. `VoiceConversationModal`), `:feature:approvals`, `:feature:settings` (incl. Voice Diagnostics & Permissions Dashboard), `:feature:history`

## Building From Source Archive (`JARVIS_Full_Source_Code.zip`)
To keep the source ZIP lightweight, large `thirdparty/` native checkouts and `.aar` binaries are omitted. Restore them at the repository root before building in Android Studio or via Gradle:

```bash
mkdir -p thirdparty/sherpa-onnx thirdparty/llama-android

# 1. ggml-org/llama.cpp (tag b13721)
git clone --depth 1 --branch b13721 https://github.com/ggml-org/llama.cpp.git thirdparty/llama.cpp

# 2. ggml-org/whisper.cpp (tag v1.9.6)
git clone --depth 1 --branch v1.9.6 https://github.com/ggml-org/whisper.cpp.git thirdparty/whisper.cpp

# 3. k2-fsa/sherpa-onnx Android AAR (v2.0.4) -> place as:
#    thirdparty/sherpa-onnx/sherpa-onnx-2.0.4.aar
#    (thirdparty/sherpa-onnx/build.gradle.kts is included in the ZIP)
```

Then build and run unit tests:
```bash
./gradlew --no-daemon :core:domain:test :core:security:test :core:ai:testDebugUnitTest :core:voice:testDebugUnitTest assembleDebug
unzip -l app/build/outputs/apk/debug/app-debug.apk | grep '\.so'
```

*(Note: Android NDK + CMake 3.22.1+ are required for compiling `libjarvis_llama_jni.so` and `libjarvis_whisper_jni.so` for `arm64-v8a`.)*

## Permissions
See [PERMISSIONS.md](PERMISSIONS.md).

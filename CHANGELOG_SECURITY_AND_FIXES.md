# JARVIS — Security Hardening & Bug Fixes Summary

## 1. Security Enhancements Integrated
- **Hardware-Backed API Key Vault (`SecureVault.kt` + `RepositoriesImpl.kt`)**: Online AI API keys are encrypted at rest with Android Keystore AES-256-GCM (`enc_v1:` prefix) with transparent migration from legacy plaintext keys.
- **Prompt-Injection & Action-Smuggling Guard (`PromptInjectionGuard.kt`, `StructuredActionParser.kt`)**: Strips Unicode bidi/control characters, blocks multi-`ACTION:` smuggling, validates safe `http://`/`https://` URLs (blocking `javascript:`, `file:`, `content:`, `intent:`, and private/loopback hosts), validates Android package names, and blocks path traversal during SAF folder/file imports.
- **Lock-Screen Enforcement (`ApprovalPolicy.kt`, `ApprovalEngine.kt`, `BotViewModel.kt`)**: Blocks `MEDIUM` and `HIGH` risk actions whenever the device is locked (configurable in **Settings → 12. Security & Privacy Shield**).
- **Action Rate Limiter (`ActionRateLimiter` in `PromptInjectionGuard.kt`, `BotViewModel.kt`)**: Throttles rapid/burst `MEDIUM` and `HIGH` risk executions and logs `RATE_LIMITED` audit events.
- **Screen Security (`FLAG_SECURE`) (`MainActivity.kt`, `SettingsScreen.kt`)**: Toggleable `FLAG_SECURE` window protection to block screenshots, screen recording, and recent-apps previews.
- **Model Integrity Verification (`ModelIntegrityVerifier.kt`, `LocalLLMManager.kt`)**: Validates GGUF/GGML magic headers, minimum file sizes, and streaming SHA-256 digests.
- **Safer Online API Transport (`OnlineAiEngine.kt`)**: Sends Gemini API keys via `x-goog-api-key` HTTP header instead of URL query strings.
- **Security Unit Tests (`SecurityEnhancementsTest.kt`)**: Unit tests covering URL/injection filtering, path-traversal protection, rate limiting, lock-screen denial, and GGUF/Whisper integrity checks.

## 2. Critical Bug Fixes
- **Local LLM (`.gguf`) Returning No Answer**:
  - Matched `n_ubatch = 256u` to `n_batch` in `jarvis_llama_jni.cpp` (prevents `llama_decode` failure on newer llama.cpp builds).
  - Added C++17 SFINAE compatibility for 4-arg and 5-arg `llama_sampler_init_penalties`, mutex-guarded error logging, and JNI exception checks.
  - Replaced `trySend` with `trySendBlocking` in `LocalLLMManager.kt` so streamed tokens are never dropped.
  - Streamlined `JarvisPersonality.SYSTEM_PROMPT` for 0.5B–3B quantized mobile models.
- **Whisper `.bin` Voice Input Not Working**:
  - Fixed manual recording race condition in `SpeechRecognitionManager.kt` (`manualRecordingActive = true` set before starting audio capture) and lowered minimum clip length to 0.2s.
  - Added gentle gain normalization, 250ms trailing silence padding for short clips, and tuned `no_speech_thold` in `jarvis_whisper_jni.cpp`.
  - Tuned `VoiceActivityDetector.kt` thresholds for quiet Android microphones and accepted `lmgg`/`ggml`/`fjgg`/`ggjt` headers.
- **Uploaded Piper / Hugging Face Voice (TTS) Models Not Working**:
  - Added `resolveEffectiveModelDir` to unwrap nested folders, `ensureTokensTxtFromPiperJson` to auto-generate `tokens.txt` from `*.onnx.json` (`phoneme_id_map`), and automatic fallback to bundled `espeak-ng-data/`.
  - Fixed `AudioOutputService.kt` playback drain (`playbackHeadPosition >= totalFramesWritten`) so sentence endings are never clipped.
  - Fixed `splitIntoChunks` newline handling and prevented `BotViewModel.onCleared()` from calling `shutdown()` on the app-level TTS singleton.
- **Only One Command Working / Subsequent Commands Failing**:
  - Fixed `ConversationManager.kt` `AWAITING_CONFIRMATION` trap so a new command supersedes a stale proposal, and tightened `isCancellationPhrase` so commands like `"torch band karo"` / `"cancel timers"` are never swallowed.
  - Resumed wake-word detection via `VoiceForegroundService.resumeWakeWordIfRunning()` after each voice command.
  - Cleared `pendingProposal` on inactivity timeout.
  - Reordered `RuleBasedAssistantEngine.kt` with word boundaries so settings/LLM queries aren't misrouted.
  - Removed Android 11+ `resolveActivity()` gate in `AndroidActionBoundary.kt` and added missing `<queries>` intents in `AndroidManifest.xml`.
  - Fixed `historyEnabled = false` in-memory chat display, implemented real countdown notifications for `START_TIMER`, preserved `isBusy`/`copyProgress` in `refreshModelSummaries`, and passed multi-turn history + parameters to `OnlineAiEngine`.

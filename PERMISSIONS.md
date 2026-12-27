# JARVIS — Permissions & Hybrid Voice Readiness

## Declared Android Permissions
| Permission | Why It Is Needed | When Used | If Denied / Off |
|---|---|---|---|
| `INTERNET` & `ACCESS_NETWORK_STATE` | Optional **Hybrid / Online AI** (user-configured Gemini / OpenAI / Groq / Ollama) and **Hugging Face direct `.gguf` model downloads** | Only when `HYBRID`/`ONLINE` mode is active or the user taps a Hugging Face download. **Zero calls in `OFFLINE` mode.** | App runs fully offline with local `llama.cpp`, `whisper.cpp`, Piper Hindi TTS, and rule engine |
| `RECORD_AUDIO` | Manual push-to-talk capture, Voice Conversation Modal, and optional on-device `"Hey JARVIS"` wake word (`SherpaOnnxWakeWordEngine`) | Just-in-time on first Mic tap or Wake-Word toggle | Typed input continues working |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_MICROPHONE` | Android 14+ (`targetSdk 35`) compliance for `VoiceForegroundService` when background wake-word standby or `AUTO` mode is enabled | Only when Wake-Word / `AUTO` mode is turned ON | Manual in-app mic button & Voice Modal still work without background service |
| `POST_NOTIFICATIONS` | Shows persistent ongoing notification with one-tap **Stop Listening** action (Android 13+) | Only when enabling `VoiceForegroundService` | Service still reports status in-app |
| `com.android.alarm.permission.SET_ALARM` | Opens Android Clock alarm intent (`AlarmClock.ACTION_SET_ALARM`) | Only on confirmed alarm command | Manual Clock app works |
| `CALL_PHONE` | Direct call only after explicit **HIGH-risk two-step confirmation** | Only on confirmed `call <number>` action; falls back to `ACTION_DIAL` if denied | Opens dialer with number prefilled |

## Narrow `<queries>` Intents (No `QUERY_ALL_PACKAGES`)
- `ACTION_MAIN` / `CATEGORY_LAUNCHER` (installed app launcher with fuzzy Hinglish matching)
- `ACTION_TTS_SERVICE` / `INSTALL_TTS_DATA` (Android offline TTS voice packs)
- `ACTION_SENDTO` `smsto:` and `mailto:` (SMS & Email composer handoffs)
- `ACTION_VIEW` `https:` and `geo:` (explicit browser, YouTube, and Maps intents)
- `ACTION_INSERT` calendar event (`vnd.android.cursor.dir/event`)
- `android.speech.RecognitionService` (on-device SpeechRecognizer fallback)
- Explicit package visibility: `com.whatsapp`, `com.google.android.youtube`

## Permissions Intentionally NOT Requested
- **`READ_SMS` / `SEND_SMS` / `READ_CONTACTS` / `ACCESS_FINE_LOCATION` / `CAMERA` preview / `AccessibilityService` / `QUERY_ALL_PACKAGES`** — Not requested. Message, email, call, and calendar actions use explicit Android handoff intents after `ApprovalEngine` confirmation.

## Privacy & Safety Controls
- Raw microphone PCM buffers live strictly in transient memory and are cleared on stop; no audio recordings are saved to disk.
- No hardcoded API keys, no analytics, no telemetry, and no silent cloud fallback.
- `TextToSpeechManager` uses bundled Piper Hindi neural TTS (`hi_IN-rohan`) and strictly offline Android voices (`isNetworkConnectionRequired == false`).
- `KeyguardManager.isKeyguardLocked` is checked before speaking private content aloud; sensitive text is redacted when locked.
- Every action proposal—whether from `RuleBasedAssistantEngine`, local `llama.cpp`, or Online AI—passes through deterministic `AllowlistedCommandRouter` + `ApprovalEngine` (`LOW` opt-in / `AUTO`, `MEDIUM`/`HIGH` confirmation with exact parameters, `CRITICAL` permanently blocked).


## Accessibility Service (opt-in)
Enabled manually by the user. Reads the visible screen and taps/types only during an agent run started by the user. Supersedes any earlier statement that the app has no Accessibility service.

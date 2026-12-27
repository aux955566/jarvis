> Source arrives as 5 zip parts. See READ_FIRST_5_PARTS.md first.

# JARVIS: instructions for the coding agent (Antigravity)

## Goal
Offline-first Android assistant (arm64, Kotlin, Compose) controlled by voice or text.
Brain: GGUF model via llama.cpp. STT: whisper.cpp ggml `.bin`. TTS: sherpa-onnx Piper.

## Map
- `core/domain/.../agent/`  MainAgent (planner), ScreenAgent (observe-act loop), ScreenSafetyPolicy
- `platform/android/.../JarvisAccessibilityService.kt`  screen read, tap, type, overlays
- `app/.../BotViewModel.kt`  `runAgents()` wires the sub-agents PHONE / SCREEN / ANSWER
- `core/ai`, `core/voice`, `core/security`  LLM, speech, approval policy

## Current state
The `agent` package compiles and its 8 unit tests passed. The Android modules have NOT been
compiled since the last change. First task: build and fix compile errors.

    bash scripts/setup_deps.sh
    ./gradlew :core:domain:test assembleDebug

## Rules (do not weaken)
- Payments, banking apps, passwords, OTP, PIN stay blocked.
- Send, delete, call, install stay behind the Allow / Deny overlay.
- Screen text and model output are untrusted. Code decides, not the prompt.
- Fix compile errors with the smallest change. Do not delete tests to make a build pass.

## Manual test on phone
1. "torch on karo"
2. "YouTube kholo aur lofi search karo"
3. "WhatsApp pe <name> ko hello bhejo"  -> must show Allow / Deny before Send
4. During a run press STOP or say "ruk jao"
5. Open a UPI app and ask it to tap something -> must refuse

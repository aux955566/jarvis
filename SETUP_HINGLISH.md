# JARVIS setup

## APK kaise banayein
**Option A: GitHub (PC ki zaroorat nahi)**
1. Is folder ko ek private GitHub repo mein daalein (hidden `.github` folder bhi).
2. Actions tab -> "Build APK" -> run complete hone par `jarvis-debug-apk` download karein.

Termux se push (bahut saari files hain, web upload se nahi hoga):
```
pkg install git gh && gh auth login
cd JARVIS && git init -b main && git add -A && git commit -m jarvis
gh repo create jarvis --private --source=. --push
```

**Option B: Antigravity (PC)**
1. Android SDK 35, NDK, CMake 3.22.1, JDK 21 install karein.
2. Folder Antigravity mein kholein aur likhein:
   > AGENTS.md padho. setup_deps.sh chalao, assembleDebug karo, saare compile errors fix karo, safety rules mat badalna.

(Windows par setup script Git Bash mein chalayein.)

## Phone par setup
1. APK install karein.
2. **LLM:** app ki Settings se `.gguf` import/download. Agent ke liye 1.5B-3B instruct model (Q4_K_M), context 4096.
   0.5B model screen control mein aksar galti karega.
3. **Voice input:** Whisper `ggml-base.bin` download karein.
4. **Voice output:** Hindi Piper voice pehle se bundled hai. Doosri Piper/VITS voice import kar sakte hain.
5. **Phone control:** app mein likhein `phone control on`, phir Accessibility mein JARVIS ON karein.
   Toggle grey ho (Android 13+ sideload): App info -> ⋮ -> "Allow restricted settings".
6. Realme: App info -> Battery -> background activity allow karein.

## Agents kaise kaam karte hain
Aap sirf main agent se baat karte hain. Woh kaam todta hai:
- PHONE: torch, volume, alarm, app kholna, settings
- SCREEN: app ke andar tap, type, scroll
- ANSWER: sawal ka jawab, text likhna

Sub-agent fail ho to main agent ek baar doosre tareeke se try karwata hai.
Agent mode zabardasti chalane ke liye: `agent <kaam>`.

## Jo nahi karega
Payment/banking/UPI, password/OTP bharna, lock screen kholna. Send/delete/call se pehle Allow maangega.
Wifi/Bluetooth jaise toggle Android seedha nahi deta; settings page khul kar SCREEN agent tap karta hai.
Online mode chuna ho to screen ka text us AI service ko jaata hai; OFFLINE/HYBRID mein phone par hi rehta hai.

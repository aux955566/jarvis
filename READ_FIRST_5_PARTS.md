# IMPORTANT: source code 5 parts mein divide hai

Files: JARVIS_part1of5.zip ... JARVIS_part5of5.zip

1. Paancho zip ko EK HI folder mein extract karein. Sab se `JARVIS/` folder banega; merge hone dein.
2. JARVIS folder mein chalayein: `bash scripts/join_parts.sh` (TTS model aur voice data jodta aur check karta hai).
3. Uske baad SETUP_HINGLISH.md follow karein.

Koi bhi ek part chhoot gaya to project build nahi hoga.

## Coding agent ke liye
This source is split into 5 zip parts. Extract all five into one folder, run
`bash scripts/join_parts.sh`, and confirm it prints "verified" before building.
If any part is missing, stop and ask the user. Then follow AGENTS.md.

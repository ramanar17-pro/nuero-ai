# Nuero for Android: design spec

- **Date:** 2026-10-28
- **Status:** Draft, for the owner's approval
- **Owner:** Ramanar

## 1. Goal
Nuero on the owner's Android phone, installed as an `.apk` downloaded from the private GitHub repo. It's the same assistant as the laptop version: same voice, personality and rules. It talks Tamil and English and can control the phone, including sending WhatsApp messages. It's personal use only for now. The Play Store comes later, as a separate project.

## 2. Rules carried over from the laptop
- Wake phrase is **"Hey Nuero"** only. Silent otherwise.
- One male voice: Gemini Live **Charon**.
- Calls the owner "sir", sometimes "Mr Ramanar".
- Answers questions out loud and never opens tabs to answer.
- `turn off` (the last words of a short command) ends the conversation and hides the orb.
- Messages and emails are read back and sent only after the owner says "yes", and only once.
- Recognised voice: straight in. Not sure: "Write the passkey below" and a dots-only bar.
- Home city: Trichy.
- No real passwords, passkey or API key in code, tests, docs, commits or logs.

## 3. Languages
- Tamil, English and mixed Tanglish. Nuero answers in the language the owner speaks.
- Same Charon voice for both languages.

## 4. Distribution
- Android project in `Nuero mobile/` in the private repo `nuero-ai`.
- **GitHub Actions** builds a signed release `Nuero.apk` on each push to `Nuero mobile/`, and attaches it to a GitHub Release (`android-vX.Y`).
- The signing key lives in **GitHub Secrets**, never in the repo. The same key every time, so updates install over the old app.
- The owner downloads the `.apk` from GitHub on the phone and installs it ("Allow from this source", and "Install anyway" if Play Protect warns).
- No Android Studio needed on the laptop.

## 5. Technology
- Kotlin and Jetpack Compose. Min Android 8 (API 26).
- Gemini Live over WebSocket (OkHttp), model `gemini-3.1-flash-live-preview`, voice Charon, input and output transcription on.
- Audio: mic 16 kHz mono PCM in, Gemini 24 kHz PCM out (AudioRecord / AudioTrack).
- Wake word: Vosk Android with the same small English model and the same grammar as the laptop.
- Voice check: the laptop's voice model (Resemblyzer) converted to ONNX and run with ONNX Runtime. Owner enrols again on the phone.
- Storage: app-private files, plus Android Keystore for secrets.

## 6. Setup and secrets
- On first launch: enter the Gemini API key, owner name, home city and passkey. Then record the voice: 10 sentences, as on the laptop.
- The API key is stored encrypted on the phone (Android Keystore). It's never inside the APK and never in GitHub.
- The passkey is stored only as an scrypt hash, must match exactly, and locks for 5 minutes after 3 wrong tries.

## 7. Shared brain
- `shared/brain.json` holds Nuero's personality, rules and common actions. The laptop and the phone both use it.
- Each platform adds its own action list: the laptop's for Windows, the phone's for Android.
- The current date and time are added to the instructions at the start of each conversation, for reminders.

## 8. Steps (each ends with something the owner can try)
1. **Talk:** tap the drop, Gemini Live answers in Charon, in Tamil or English. Mic muted while Nuero speaks, ends after 60 s of quiet, `turn off` works.
2. **Phone actions** (section 9).
3. **Voice lock and passkey bar.**
4. **Memory and reminders.**
5. **Hands-free "Hey Nuero":** a background service with a notification, the floating drop over other apps, starts at boot, ignores videos playing on the phone.
6. **Polish:** the 3D water drop with Siri colours reacting to the voice, headphones and Bluetooth, the lock screen, battery options.

## 9. Phone actions
- **Apps:** open any installed app by name. Close an app goes to the home screen.
- **YouTube:** search and play.
- **Websites:** open in the browser, only when asked.
- **Calls:** call a contact by name (contacts permission). The dialler is shown.
- **SMS:** opens the message filled in. Sent after "yes".
- **WhatsApp:**
  - Opens the chat with that contact, with the message filled in.
  - After the owner says "yes", Nuero presses Send (Accessibility). One person, one message, never bulk.
- **Email:** Gmail opens filled in, and it's sent after "yes".
- **Phone settings:** volume, brightness, torch, alarms and timers.
- **Lock screen:** replaces "shut down".
- **Weather:** Open-Meteo, silently, default Trichy.
- **Memory:** remember / remind / recall, same as the laptop: Nuero's folder, cleared every 4 days, future reminders kept.

## 10. Permissions (the owner allows each once)
- **Pop-up permissions:** microphone, contacts, phone, notifications.
- **Settings switches:** display over other apps, modify system settings, alarms and reminders, no battery restrictions, Accessibility (for WhatsApp send, home and lock).
- **Brand-specific settings:** Autostart / battery settings on Xiaomi, Vivo, Oppo and Realme phones.
- Each permission is asked for only when a feature first needs it, with one sentence explaining why.

## 11. Safety
- Before verification, nothing is acted on, and what's heard isn't logged.
- WhatsApp, SMS, email and calls always need a "yes" confirmation.
- Anything a voice asks while another app is playing sound needs a stricter check, as on the laptop.
- A log on the phone stores commands but never the passkey.

## 12. Testing
- Unit tests (JUnit, run in GitHub Actions) for the parts that don't need a phone:
  - wake phrase rules and turn-off detection
  - passkey hashing and lockout
  - memory and reminders
  - messages sent to Gemini
- The Gemini message format is checked against the real Live API.
- Real-phone checks at the end of each step, done by the owner, with the phone log used to fix problems.
- A build fails if any test fails, so no `.apk` is published.

## 13. Not in this version
- Play Store, user accounts, payments, other users.
- Sharing memory between the laptop and the phone (later).
- iPhone.

## 14. Known limits
- Needs internet to talk.
- Always-on listening uses battery; it will be measured in Step 5, with "only while charging" or "screen on" options.
- Some phone brands kill background apps unless their battery settings are changed.
- Google may tighten the rules for installing apps from outside the Play Store in 2026–2027. Installing over USB from the laptop stays possible.

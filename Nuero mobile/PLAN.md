# Nuero for Android: build plan

- **Spec:** [SPEC.md](SPEC.md)
- **Date:** 2026-10-28
- **How we work:** each step ends with an `.apk` the owner installs and tries on the phone. Tests are written before the code they check. A step is "done" only when the owner has tried it and it works.

---

## Step 0: Foundations (before any feature)

**Goal:** GitHub builds a signed `Nuero.apk` that installs on the phone and shows a blank Nuero screen.

### Tasks
1. **Phone check (owner).** Phone model, Android version, RAM. Turn on Developer options → USB debugging. Keep a USB cable ready.
2. **Project skeleton** in `Nuero mobile/`:
   - Gradle files: `settings.gradle.kts`, `build.gradle.kts`, `app/build.gradle.kts`.
   - Package `com.ramanar.nuero`, min SDK 26, Kotlin + Jetpack Compose.
   - `MainActivity` showing "Nuero" on a dark screen.
   - App icon taken from `assets/nuero_logo.png`.
3. **Signing key:**
   - Make one release keystore, once.
   - Store it base64-encoded, with its passwords, in **GitHub Secrets**: `NUERO_KEYSTORE`, `NUERO_KEYSTORE_PASS`, `NUERO_KEY_ALIAS`, `NUERO_KEY_PASS`.
   - Never in the repo. Keep a backup copy offline: losing it means the app must be uninstalled before the next version will install.
4. **GitHub Actions** `.github/workflows/android.yml`:
   - Triggers on a push that changes `Nuero mobile/**`, and on a manual run.
   - Sets up JDK 17 and Gradle, runs the unit tests, then `assembleRelease` signed with the secrets.
   - Uploads `Nuero.apk` to a GitHub Release named `android-v<versionName>`.
   - No `.apk` is published if any test fails.
5. **Version numbers:** `versionCode` goes up by one with each release, so Android accepts updates.
6. **Install test (owner):** download from GitHub on the phone, allow "install from this source", install, open.

**Done when:** the blank Nuero app opens on the phone, and a second build installs over the first without uninstalling.

---

## Step 1: Talk (tap to talk)

**Goal:** tap the drop, speak Tamil or English, and Nuero answers out loud in Charon.

### Tasks
1. **Shared brain**
   - Move Nuero's personality and rules out of `nuero/live.py` into `shared/brain.json`: the prompt text, how to address the owner, the "Hey Nuero" rule, answering out loud, `turn off`.
   - The laptop reads the same file, and the laptop tests must still pass (all 440).
   - Add a Tamil line: "Reply in the language the owner speaks: Tamil, English or Tanglish."
   - The Android build copies `shared/brain.json` into the app's assets.
2. **Setup screen** (first launch):
   - Fields: Gemini API key, owner name (default Ramanar), home city (default Trichy).
   - The key is saved encrypted with Android Keystore. A test checks that it isn't stored as plain text.
3. **Gemini Live client** (`live/LiveClient.kt`, OkHttp WebSocket):
   - **Setup message:** model, Charon voice, system instruction (brain plus the current date and time), tools (only `turn_off` for now), input and output transcription.
   - **Sending:** mic audio as 16 kHz PCM chunks.
   - **Receiving:** 24 kHz audio, transcriptions, `turnComplete`, `interrupted`, tool calls.
   - **Tests:**
     - The exact JSON messages are checked in JVM tests.
     - The same messages are tried once against the real Live API from the laptop, to prove the field names are right before building.
4. **Audio** (`audio/Mic.kt`, `audio/Speaker.kt`):
   - AudioRecord 16 kHz mono with echo cancel and noise suppression when the phone has them.
   - AudioTrack 24 kHz streaming.
   - A loudness meter for the drop.
5. **Conversation rules** (`live/Conversation.kt`), the same as the laptop:
   - The mic sends silence from Nuero's first word until `turnComplete`, so Nuero never hears itself.
   - Ends after 60 s of quiet.
   - `turn off` (the last words of a short command) or the `turn_off` tool ends it.
   - Logs "Heard: …" to the phone log.
   - Tests are ported from the laptop: turn-off detection, idle, mute while speaking.
6. **Screen:**
   - A simple drop (a circle with Siri colours for now) that pulses with the voice.
   - States: idle, listening, thinking, speaking.
   - Tap to start, tap again to stop. The microphone permission is asked on the first tap.
7. **Phone log:** a rotating file in app storage, readable via USB (`adb pull`) when something goes wrong.

**Done when:** on the real phone, the owner asks a question in English and one in Tamil and hears clear answers in Charon. Nuero doesn't answer itself, and `turn off` ends the conversation.

---

## Step 2: Phone actions

**Goal:** Nuero does things on the phone by voice.

### Tasks (each action: test first, then code, then try it on the phone)
1. **Action framework:** Kotlin versions of the laptop's action list (`actions/Registry.kt`). Tool declarations are sent to Gemini, and results are said back. Unknown or failed actions give a polite sentence, as on the laptop.
2. **Open app by name:**
   - List the installed apps and match the name loosely ("WhatsApp", "insta" → Instagram).
   - "Close the app" goes to the home screen.
3. **YouTube:** search and play (YouTube app if installed, otherwise the browser). **Website:** opens only when the owner asked for it, same rule as the laptop.
4. **Weather:** Open-Meteo, silent, default home city.
5. **Volume, brightness, torch, alarm, timer:**
   - Brightness needs "Modify system settings". Alarms and timers use the clock app.
6. **Contacts:** find a contact by name, Tamil or English, with close matches ("Amma", "Mani", "Manikandan ST").
7. **Call:** read the number back if there's more than one, then open the dialler and call.
8. **SMS:** prepare, read back, send after "yes" (the same prepare/send split as the laptop email, so it can never be sent twice).
9. **WhatsApp:**
   - `prepare_whatsapp(contact, message)`, then a read-back, then `send_whatsapp` only after "yes".
   - Opens WhatsApp's chat for that number with the text filled in.
   - **Accessibility service** (`access/NuereAccessibility.kt`): presses WhatsApp's Send button only right after an approved `send_whatsapp`, and only in WhatsApp. It also handles "go home" and "lock screen".
   - Without Accessibility switched on, the chat opens filled in and the owner taps Send.
   - Tests: never sends without "yes", never sends twice, refuses lists of contacts (no bulk).
10. **Email:** Gmail compose filled in, sent after "yes" (Accessibility presses Send in Gmail the same way).
11. **Lock screen:** replaces "shut down".
12. **Permissions screen:** each permission asked only when an action first needs it, with one sentence saying why.

**Done when:** the owner calls someone, sends a WhatsApp message in Tamil and in English, plays a song, and changes volume and brightness, all by voice, with every send asking for "yes" first.

---

## Step 3: Voice lock and passkey

**Goal:** the owner goes straight in. Anyone else types the passkey.

### Tasks
1. **Voice model on the phone:**
   - Convert the laptop's voice model (Resemblyzer) to ONNX on the laptop.
   - Check that it gives the same numbers as the laptop on the same clips.
   - Ship it in the app with ONNX Runtime.
2. **Enrol:** record 10 sentences on the phone and save the voiceprint in app storage.
3. **Checks:**
   - Same rules and thresholds as the laptop, re-tuned on real phone recordings.
   - At the start and on each longer sentence: the owner's voice goes through.
   - "Not sure": Nuero says "Write the passkey below" and a dots-only bar appears.
   - Right passkey: carry on. Esc, a timeout or 3 wrong tries: turn off. 3 wrong tries also lock for 5 minutes.
4. **Passkey:**
   - scrypt hash, exact match, set on the setup screen, changeable in settings after typing the current one.
   - A test checks that the passkey never appears in the log or in saved files.

**Done when:** the owner gets in by voice, and a friend gets the passkey bar and can't do anything without the passkey.

---

## Step 4: Memory and reminders

**Goal:** "Remind me at 7 am to…" works even with the phone asleep.

### Tasks
1. Port `nuero/memory.py` to Kotlin, with the same tests:
   - Nuero's folder with `memory.json` and a readable text file.
   - Clears every 4 days, keeping future reminders.
2. Tools: `remember_note`, `set_reminder` (Gemini works out the exact time from "Right now it is …"), `recall_memory`.
3. **Reminders:**
   - An Android exact alarm wakes the app at the time.
   - The drop appears and Nuero says the reminder in Charon, with a notification too.
   - A reminder missed while the phone was off is said when the phone next starts ("Sir, you missed a reminder at …").

**Done when:** a reminder set for 2 minutes later is spoken with the screen off, and survives a phone restart.

---

## Step 5: Hands-free "Hey Nuero"

**Goal:** say "Hey Nuero" with the phone on the table.

### Tasks
1. **Background listening service:**
   - A foreground service (microphone type) with a "Nuero is listening" notification.
   - Starts when the phone turns on.
2. **Wake word:**
   - Vosk Android with the same model, grammar and rules as the laptop: only "Hey Nuero", and near-misses get a second check.
   - The second check: the owner's voice, or Whisper-style "Hey" confirmation. Pick the lightest option that works on the phone: test whisper.cpp tiny, or the voice check alone.
3. **Floating drop:** over any app ("Display over other apps"), placed at the bottom centre, and it re-centres when the screen rotates.
4. **Mid-conversation gate:** only sentences that start with "Hey Nuero" reach Gemini, plus the first sentence and answers to Nuero's questions, as on the laptop.
5. **Ignore the phone's own sounds:**
   - When another app is playing audio (videos, music), the stricter check applies, as on the laptop.
   - Media is ducked while Nuero talks.
6. **Battery:**
   - Measure drain over a full day.
   - Settings: always / only while charging / only with the screen on.
   - Guide the owner through their brand's battery and Autostart settings.

**Done when:** "Hey Nuero" works from across the room for a full day, videos don't wake it, and the battery cost is known and acceptable.

---

## Step 6: Polish

### Tasks
1. The 3D water drop with Siri colours inside, reacting to the voice (port of `nuero/orb/drop.py` to a Compose shader).
2. Headphones and Bluetooth: mic and speaker routing.
3. Use from the lock screen: what is allowed before unlocking (questions only, no actions).
4. Mobile data and Wi-Fi changes mid-conversation: reconnect, or say "I'm offline".
5. A settings screen: name, city, language preference, listening mode, re-enrol voice, change passkey.
6. **Update reminder:** the app notices a newer `.apk` on GitHub and tells the owner.

**Done when:** Nuero is the owner's daily assistant on the phone for a week, with no blocking issues.

---

## After this plan (separate projects)
- Sharing memory and reminders between the laptop and the phone.
- Play Store / business version: accounts, payments, a server for the API key, privacy policy, 12 testers, and Accessibility as an opt-in feature.

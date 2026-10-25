# Nuero — Personal Voice Assistant for Windows (Design Spec)

**Date:** 2026-10-22
**Status:** Draft, awaiting owner review
**Owner:** single user, single laptop (Windows 11, < 8 GB RAM)

## 1. Goal

Nuero is a personal, Siri-like voice assistant for one Windows laptop. The owner says
**"Hey Nuero …"**, a small animated orb appears just above the taskbar, and Nuero carries
out the request (opens apps, searches Google, plays YouTube, writes text, opens folders,
answers out loud) without opening any full window.

Hard constraints:
- **$0 running cost.** Only free libraries and free service tiers.
- **Light:** total RAM ≈ 1 GB or less on a laptop with < 8 GB.
- **English only.**
- **Needs internet** for understanding commands, answering, and speaking. No offline mode in v1.
- **Only obeys the owner's voice**; anyone else must speak a passkey.

## 2. User experience

1. Nuero starts silently at Windows login. Nothing is visible except a tray icon.
2. Owner says "Hey Nuero, <command>" (or "Hey Nuero", pause, then the command).
3. The orb fades in above the taskbar and animates while Nuero listens, thinks, and speaks.
4. Nuero verifies the voice. If it is not clearly the owner, it asks for the passkey.
5. Nuero performs the action and speaks a short confirmation or answer.
6. The orb stays on screen (slow "awake" spin) until the owner says "turn off" (handled locally, no Gemini; "turn off" must be the last words of a command of 6 words or fewer, so "turn off the volume" still goes to Gemini). It then fades out 2 seconds later.

## 3. Architecture

Python 3.11 desktop app, one process, two threads:
- **Main (UI) thread:** PySide6 event loop, which runs the orb and the tray icon.
- **Worker thread:** the audio pipeline (wake → ears → voice lock → brain → action → voice).
  It sends state changes to the UI through Qt signals: `idle`, `listening`, `thinking`,
  `speaking`, `offline`, `hide`.

```
① Wake (Vosk, offline) → ② Orb shows → ③ Ears (record + Whisper, offline)
  → ④ Voice lock (Resemblyzer, offline) → ⑤ Brain (Gemini) → ⑥ Action (our code)
  → ⑦ Voice (edge-tts) → orb hides
```

| Part | Library / service | Internet | Cost |
|---|---|---|---|
| Wake word | `vosk` + `vosk-model-small-en-us-0.15` (~40 MB) | No | Free |
| Speech → text | `faster-whisper` (`base.en`, int8 CPU, offline) — mic capture via `SpeechRecognition` + `PyAudio`. (Google's unofficial free speech endpoint now rejects all requests with 400.) | No | Free |
| Voice lock | `resemblyzer` (CPU PyTorch) | No | Free |
| Brain | Google Gemini API free tier via `google-genai`, model `gemini-3.5-flash` (configurable) | Yes | Free tier |
| Text → speech | `edge-tts` (default voice `en-US-AriaNeural`), played with `pygame.mixer` | Yes | Free |
| Fallback speech (offline messages only) | `pyttsx3` (Windows SAPI) | No | Free |
| Orb + tray | `PySide6` | No | Free |

The free-tier limits of Gemini and Google speech recognition can change. When a limit is hit,
Nuero says so (see §9).

## 4. Components (project layout)

```
Nuero Ai/
├── main.py                 # entry point: builds Qt app, starts worker thread
├── install.py              # one-time setup (see §10)
├── settings.json           # owner preferences (see §8)
├── .env                    # GEMINI_API_KEY=... (git-ignored)
├── voiceprint.npy          # owner's voice fingerprint (git-ignored)
├── passkey.json            # salted hash of passkey (git-ignored)
├── nuero.log               # rotating error log (git-ignored)
├── assets/
│   ├── nuero_logo.png      # owner's logo (tray icon + colour reference)
│   └── models/vosk-small/  # downloaded by install.py (git-ignored)
├── nuero/
│   ├── config.py           # loads settings.json + .env
│   ├── pipeline.py         # worker loop wiring the parts below; emits UI states
│   ├── wake.py             # wake-word listener
│   ├── ears.py             # record a command, return (text, audio)
│   ├── voicelock.py        # voiceprint compare + passkey check + lockout
│   ├── brain.py            # Gemini call with action tools; returns action + reply
│   ├── voice.py            # speak text, report speaking start/stop
│   ├── orb/
│   │   ├── window.py       # frameless floating window, fade, position
│   │   ├── n_layer.py      # glowing N drawn in code, 3D coin spin
│   │   └── waves.py        # ribbon waves drawn in code, flat spin + pulse
│   ├── tray.py             # tray icon + menu
│   └── actions/
│       ├── registry.py     # the fixed list of actions exposed to the AI
│       ├── apps.py
│       ├── web.py
│       ├── system.py
│       ├── writing.py
│       └── files.py
└── tests/
```

Each module has one job and can be tested alone. `pipeline.py` is the only module that
knows the order of steps.

## 5. The orb

- **Window:** PySide6, frameless, translucent background, always-on-top, click-through
  (`WindowTransparentForInput`), and `Qt.Tool` so it never appears in the taskbar.
- **Size and position:** 110×110 px, bottom-right of the primary screen, 16 px above the
  taskbar and 16 px from the right edge (computed from `QScreen.availableGeometry()`).
- **Look:** recreates the owner's logo (`Nuero logo.png`) in code as three layers:
  1. **Base (static):** dark-blue radial-gradient circle with a silver rim.
  2. **Waves:** 4–5 glowing translucent blue ribbon ellipses at different angles.
     Flat 360° rotation, counter-clockwise, 6 s per turn.
  3. **N:** glowing light-blue ribbon-style "N". **3D coin spin** around its vertical
     axis (horizontal scale = cos(angle), with a slight brightness change on the far
     side), 2.5 s per turn.
- **Animation:** 60 fps `QTimer`.

| State | Orb behaviour |
|---|---|
| idle | hidden |
| listening | fade in (200 ms), normal spin speeds |
| thinking | N spins at 1 s per turn, waves at 3 s per turn |
| speaking | normal spin, waves pulse (glow opacity follows a 0.6 s sine wave) |
| offline | grey tint, shown for 3 s while the offline message plays |
| hide (command finished) | stays on screen as "awake": N 4 s per turn, waves 9 s per turn |
| sleep ("turn off") | fade out (300 ms) 2 s after speaking ends |

## 6. Voice pipeline details

### 6.1 Wake (`wake.py`)
- Vosk recognizer limited to a grammar: `["hey neuro", "hey nero", "[unk]"]` ("nuero" is not
  in Vosk's vocabulary; these sound the same).
- Microphone at 16 kHz mono. The wake listener releases the mic while `ears.py` records and
  reopens it afterwards.
- If the wake phrase is followed by more words in the same utterance, those words count as the
  start of the command and are not discarded.

### 6.2 Ears (`ears.py`)
- After the wake word: wait up to 5 s for speech to begin, record up to 15 s, and stop after
  1 s of silence.
- Returns the transcript (via Whisper `base.en`, offline, VAD filter on) and the raw audio, which
  the voice lock needs.
- Nothing heard → return nothing and the pipeline goes back to idle silently.

### 6.3 Voice lock (`voicelock.py`)
- **Enrollment** (install.py or tray "Re-train my voice"): owner reads 10 provided sentences.
  The average Resemblyzer embedding is saved to `voiceprint.npy`.
- **Check:** embedding of the command audio vs. voiceprint, cosine similarity.
  - `≥ voice_match_threshold` (default **0.62**, in settings; owner's real laptop-mic scores 0.53–0.85, typically ~0.68; other voices tested 0.41–0.61) → owner, continue.
  - Otherwise → Nuero says *"I'm not sure it's you. Say your passkey."* and records one
    reply. This applies to everyone who isn't a clear match (owner's choice: strangers may
    use Nuero if they know the passkey).
- **Passkey:** chosen during install (tray "Change passkey" can change it, after the current
  passkey is spoken). Stored as `scrypt(salt, normalized_text)` in `passkey.json`.
  Normalization: lowercase, convert digits 0–9 to words ("7" → "seven"), then keep letters
  only (no spaces), so speech-to-text formatting doesn't matter. Whisper sometimes merges
  words ("Bluetigers singing").
- **Correct passkey** → the original command (already captured) runs. No re-asking.
- **Wrong passkey:** Nuero says "That's not right." After **3 wrong attempts in a row**,
  Nuero says "Locked for 5 minutes" and ignores the wake word for 5 minutes. The counter
  resets after any success.
- If the voiceprint file is missing, every command needs the passkey, and the tray shows
  "Set up my voice".
- **Session:** once verified (voice or passkey), later commands skip the check until the
  owner says "turn off" or 10 minutes pass with no command. Short laptop-mic clips make
  per-command voice checks unreliable, so checking once per session is the default.
- The text of each command is logged (`Heard: ...`) to diagnose problems. The passkey reply
  is never logged.

### 6.3b Local commands (`router.py`)
- Before Gemini, simple commands are matched on the laptop: open app (exact or partial
  Start Menu name, no fuzzy guesses), open folder, open YouTube/Gmail/Google, play on
  YouTube, Google search, volume, brightness, find file, shutdown (still confirmed).
- Patterns search anywhere in the text, so a misheard wake word in front is ignored.
- Anything unclear goes to Gemini. Saves ~1.7 s per simple command and works offline.
- The Whisper name hint "Hey Nuero," is used only for the wake recording.

### 6.4 Brain (`brain.py`)
- One Gemini `generate_content` call per command, with:
  - **System prompt:** "You are Nuero, the owner's personal assistant on their Windows
    laptop. Use exactly one tool when the request matches one. Spoken replies must be 1–3
    short sentences, plain English, no markdown."
  - **Tools:** the function declarations from `actions/registry.py` (§7).
- The response is either a function call (→ run that action) or plain text (→ speak it).
- No memory between commands in v1. Each command stands alone.

### 6.5 Voice (`voice.py`)
- `edge-tts` → temporary MP3 → `pygame.mixer` playback. Emits `speaking` at start and
  `hide` (after 2 s) at the end.
- If edge-tts fails (no internet), fall back to `pyttsx3`.

## 7. Actions (the AI's only abilities)

The AI can only call these 11 functions. It cannot run shell commands, delete, move, or
rename anything.

| # | Function | Arguments | Behaviour |
|---|---|---|---|
| 1 | `open_app` | `name` | Scan `.lnk` shortcuts in both Start Menu folders (all users + current user), fuzzy-match the name (`difflib`, cutoff 0.6), and open with `os.startfile`. No match → "I couldn't find an app called X." |
| 2 | `google_search` | `query` | Open `https://www.google.com/search?q=<query>` in Chrome (default browser if Chrome isn't found). |
| 3 | `open_website` | `url` | AI supplies the full URL (e.g. Gmail → `https://mail.google.com`). Only `http(s)` is allowed. Opens in Chrome. |
| 4 | `play_youtube` | `query` | Fetch `https://www.youtube.com/results?search_query=<query>`, extract the first `"videoId":"…"`, and open `https://www.youtube.com/watch?v=<id>` (YouTube autoplays). On any failure, open the results page instead. |
| 5 | `set_volume` | `level` (0–100) or `change` ("up"/"down"/"mute"/"unmute") | `pycaw`. Up/down step = 10. |
| 6 | `set_brightness` | `level` (0–100) or `change` ("up"/"down") | `screen_brightness_control`. Step = 10. Unsupported display → "I can't change brightness on this screen." |
| 7 | `shutdown` | none | Ask "Shut down now? Say yes or no." Record one reply. "yes" → run `shutdown /s /t 5` and say "Shutting down in 5 seconds. Say cancel to stop." Listen for 5 s; on "cancel" run `shutdown /a` and say "Cancelled." Anything else → "Okay, I won't." |
| 8 | `write_text` | `text` (written by the AI) | Type into the window that was in front **when the wake word was heard** (handle saved via `win32gui.GetForegroundWindow`). Put the text on the clipboard, re-focus that window, and send Ctrl+V. If that window was the desktop, taskbar, or none → only copy and say "I copied it, paste it where you want." |
| 9 | `open_folder` | `name` | Known names: Desktop, Documents, Downloads, Pictures, Music, Videos (resolved via Windows known-folder paths, so OneDrive redirection works). Opens in Explorer. Unknown → "I don't know that folder." |
| 10 | `find_file` | `name` | Search Desktop, Documents, and Downloads recursively (skip hidden/system folders, max 20,000 files scanned). Score: all query words in the filename (case-insensitive) first, then most recently modified. Open the best match and say "Opened X. I found N other matches." if there are more. None → "I couldn't find a file called X." |
| 11 | `answer_question` | `question` | Separate Gemini call with Google Search grounding enabled (for live facts like scores and news), same 1–3 sentence rule. The free tier refuses grounding (429), so Nuero falls back to a plain Gemini answer from its own knowledge (may be out of date for live events). The answer is spoken. |

Every action returns a short sentence for Nuero to speak.

## 8. Settings (`settings.json`)

```json
{
  "voice": "en-US-AriaNeural",
  "gemini_model": "gemini-3.5-flash",
  "orb_size": 110,
  "orb_margin": 16,
  "voice_match_threshold": 0.62,
  "listen_start_timeout_s": 5,
  "listen_max_s": 15
}
```

The secret `GEMINI_API_KEY` lives in `.env` only.

## 9. Error handling

| Situation | Nuero does |
|---|---|
| No microphone at startup | Windows notification "Nuero can't find a microphone", then retry every 30 s |
| No internet (STT/Gemini/edge-tts unreachable) | Orb turns grey; `pyttsx3` says "I'm offline right now." |
| Gemini quota / rate limit (HTTP 429) | "I've hit my daily limit, try again later." |
| Invalid/missing API key | Tray notification "Gemini API key is missing or wrong — run install.py" |
| Didn't understand (empty transcript or unclear AI reply) | "Sorry, I didn't catch that." |
| Action raises an error | Speak the action's plain-English error. Full traceback goes to `nuero.log`. |
| Any unexpected exception in the worker | Logged; the pipeline returns to idle. Nuero never crashes silently. |

`nuero.log` is a rotating file (1 MB × 3).

## 10. Install and startup (`install.py`)

Run once from a terminal, in this order:
1. Check Python ≥ 3.11 and install `requirements.txt` (CPU-only PyTorch for Resemblyzer).
2. Download and unzip the Vosk small English model to `assets/models/vosk-small/`.
3. Ask for the Gemini API key (with a link to Google AI Studio) and save it to `.env`.
4. Voice enrollment: read 10 sentences → `voiceprint.npy`.
5. Choose a passkey (asked twice to confirm) → `passkey.json`.
6. Create a shortcut in the Windows Startup folder that runs `pythonw.exe main.py`
   (no console window).

Tray menu: **Pause / Resume listening**, **Re-train my voice**, **Change passkey**, **Quit**.

## 11. Testing

**Automatic (pytest, no real side effects):**
- Each action module, with OS calls mocked (`os.startfile`, `webbrowser`, `subprocess`,
  pycaw, brightness, clipboard, keyboard). Tests check correct paths/URLs/commands and spoken
  replies for success and failure.
- `play_youtube` video-ID extraction from a saved sample HTML.
- `find_file` scoring on a temporary folder tree.
- `voicelock`: passkey normalization and hashing, the 3-strike lockout with a fake clock,
  and the threshold decision with fake embeddings.
- `brain`: mapping Gemini responses (function call vs. text vs. 429 error) to pipeline results,
  using a fake client.
- `pipeline`: state order (listening → thinking → speaking → hide) with all parts faked.

**Manual checklist (human judgement):**
- Orb position, look vs. logo, smoothness of the coin spin and wave spin.
- Wake word detected from ~2 m away; TV/background talk doesn't trigger it often.
- Owner's voice passes; another person is asked for the passkey.
- Each of the 11 actions works for real once.
- Starts at login with no console window.

## 12. Out of scope for v1

Offline commands, languages other than English, conversation memory, lock screen, Wi-Fi
control, multi-monitor placement (primary screen only), wake-word model training,
and any paid service.

## 13. Known risks

- **Free-tier changes:** Google may change Gemini or speech-recognition free limits. The
  model name is configurable.
- **Wake-word accuracy:** Vosk grammar matching may produce false triggers. The voice lock
  stops strangers from acting, and the threshold can be tuned.
- **Voice lock is not strong security:** a recording of the owner can fool it, and the passkey
  can be overheard.
- **Resemblyzer install on Windows:** its `webrtcvad` dependency may need build tools. The plan
  should install `webrtcvad-wheels` instead if needed.
- **YouTube page format changes** could break video-ID extraction. The fallback opens the
  results page.

## 14. v2: Live conversation (2026-10-23)

Replaces the Whisper → Gemini → edge-tts chain for normal use, after owner feedback that v1 was
slow and misheard often (log examples: "and you're done off." for "turn off").

- After "Hey Nuero" and the voice check, a **Gemini Live** session (`live_model`, default
  `gemini-3.1-flash-live-preview`) receives the wake audio and then the mic stream (16 kHz PCM)
  and answers with streamed audio (24 kHz PCM) played as it arrives (`audio_io.AudioPlayer`).
  Measured end-to-end: action 0.73 s and first voice 1.32 s after the owner stops speaking.
- The owner talks freely while the conversation is open (no "Hey Nuero" per command).
  It closes after `conversation_idle_s` (60 s) of quiet; the orb stays on screen.
- Tools: every v1 action except `answer_question` (Live answers itself) and `shutdown`
  (Live asks for confirmation out loud, then calls `shutdown_now`), plus `cancel_shutdown`
  and `turn_off`. "turn off" (tool or the heard words) hides the orb and ends the session.
- While Nuero is speaking, the mic sends silence (no echo cancellation on a laptop mic),
  so the owner can't interrupt mid-sentence.
- If Live can't connect (offline, limit reached, model removed), the v1 path runs as before.
- Tray options require the owner's admin password (hash in `admin.json`, git-ignored).
- Cost: free tier, no billing on the account; when a daily limit is hit Nuero stops
  answering until the reset (midnight Pacific), it never charges.

### 14.1 Later additions (2026-10-23)
- Browser: Edge first (the owner's default, where Gmail is signed in), Chrome as fallback.
- `close_app` (WM_CLOSE, never desktop/taskbar) and `close_website` (Ctrl+Tab through browser tabs, Ctrl+W on the match).
- `send_email`: opens an empty Gmail compose window and types To (Enter picks Gmail's contact
  suggestion), Tab, Subject, Tab, message, then Ctrl+Enter; success = the compose window closes.
  Real test to the owner's own address: every field landed correctly and the window closed after Send.
  Live reads the email back and sends only after "yes".
- Live voice fixed to Charon; Nuero addresses the owner as "sir" and sometimes "Mr Ramanar".
- Different voice mid-conversation (2+ s of speech, checked before acting/answering) → passkey.

### 14.2 The orb, v2: a water drop (2026-10-24)
Replaces the logo orb (N + waves + silver rim), chosen by the owner after live previews:
- A small, perfectly round, dense 3D water drop (`nuero/orb/drop.py`), centred just above the
  taskbar. No letter, no rim, no glitter, no white glow.
- Realism: the screen behind it is shown magnified inside (the window excludes itself from screen
  capture with `SetWindowDisplayAffinity(WDA_EXCLUDEFROMCAPTURE)`), a dark curved edge, one small
  sharp highlight, and a shadow with focused light inside it.
- Siri-style lights (magenta, blue, cyan, purple) swirl inside, mixed so they stay coloured.
- Reacts to sound through one shared `Loudness` meter: the owner's voice (mic, after echo
  cancelling) and Nuero's voice (speaker). Louder = stronger colours, faster swirl, heartbeat swell.
  Thinking swirls on its own; doze is dimmed; offline is grey.

### 14.3 "Hello Nuero" only, every sentence checked (2026-10-25)
- Wake phrase is "Hello Nuero" only (not "Hey Nuero", not "Nuero" alone). Vosk's grammar also lists
  the look-alikes so "Hey Nuero" is recognised as itself and refused (real test).
- Mid-conversation a `WakeGate` (Vosk, local) lets only sentences starting with "Hello Nuero" reach
  Gemini; room chatter is replaced by silence. Exceptions: the first sentence after waking, and an
  answer within 8 s when Nuero just asked something ("?", pending email, passkey).
- Every sentence that gets through (0.8 s+) is voice-checked, and every "Hello Nuero" wake is
  checked too (within a session, against the session voice). One failed check -> "Oops, this is
  not Ramanar" and turn off.
- Real Live test: room chat and "Hey Nuero, open Notepad" never reached Gemini; "Hello Nuero, open
  Notepad" opened Notepad.

### 14.4 Nuero's memory and reminders (2026-10-25)

- Nuero keeps its own memory in **Documents\Nuero's folder**: `memory.json` (Nuero's data) and
  `Nuero's memory.txt` (the same, for the owner to read). Each time something is saved the text file opens,
  so the owner sees it written down.
- New actions: `remember_note(text)`, `set_reminder(text, when)` (Gemini works out the exact local time from
  "Right now it is …" in its prompt, e.g. "7 am tomorrow" → `2026-10-26T07:00`), `recall_memory()`.
  Times already passed are refused.
- A reminder clock checks every 20 s. When a reminder is due the orb pops up and Nuero says it in its own voice
  ("Sir, it's 7:00 AM. Reminder: write the test."), with a tray notice too; then the orb goes back as it was.
  It waits while a conversation is going on. Reminders missed while the laptop was off are said at the next
  start ("Sir, you missed a reminder at 7:00 AM: …").
- Every 4 days the memory is cleared and starts fresh; reminders that haven't happened yet are kept.

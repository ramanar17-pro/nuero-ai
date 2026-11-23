# Nuero voice service: provider, cost and languages

*Written 2026-11-03.*

## Who provides the voice

**Google.** Nuero's main voice engine is **Gemini Live**, model `gemini-3.1-flash-live-preview` (`nuero/config.py:20`). In one live connection it takes the mic audio, understands it, decides what to do, and speaks back in the **"Charon"** voice. It connects using the owner's own Gemini API key from Google AI Studio.

When Live isn't available, a backup path takes over:

| Job | Backup provider | Runs where |
|---|---|---|
| Wake word "Hey Nuero" | Vosk | On the laptop |
| Speech to text | Whisper `base.en` | On the laptop |
| Thinking | Gemini `gemini-3.5-flash` (Google) | Online |
| Spoken reply | edge-tts, voice `en-US-ChristopherNeural` (Microsoft) | Online |
| Checking it's the owner's voice | sherpa-onnx speaker models | On the laptop |

## Cost

**₹0 / $0.** The key is on Google's free tier and no billing is set up.

- The free tier has daily limits. On 23 Oct 2026 the normal Gemini model hit its limit (error 429), but Live kept working because it has separate limits.
- Google's built-in web search is blocked on the free tier (error 1011), so Nuero answers general questions from the model's own knowledge.
- On the free tier, Google may use what you send to improve its products. That includes your voice, so keep it in mind for private matters.
- edge-tts is free but unofficial. Microsoft could stop it at any time.
- Moving to paid would mean adding billing in Google AI Studio and paying per minute of audio. Check current prices on Google's pricing page before deciding.

## Other languages

Nuero is set up for **English only**.

- **Listening:** Live understands other languages. On 2 Nov 2026 it correctly wrote down a Tamil sentence. The backup Whisper model (`base.en`, `language="en"` in `nuero/ears.py`) only knows English, so it turns other languages into English-sounding nonsense.
- **Replying:** the instructions tell it to "Reply in … English" (`nuero/live.py:36`; the backup path says the same in `nuero/brain.py`), so it answers in English even when spoken to in Tamil.
- **Security:** the voice check works on how a voice sounds, not on the language. That Tamil sentence scored 0.08 against the owner's voiceprint, so Nuero said "Oops, this is not Ramanar" and turned off.
- **Email:** Tamil text in an email gets pasted in, because the keyboard can't type it (`nuero/actions/gmail.py:50`).

### Adding Tamil (not done yet)

- **Live path:** probably just a change to the instruction in `nuero/live.py`. Needs testing.
- **Backup path:** swap Whisper `base.en` for a multilingual model (more RAM, slower) and pick a Tamil edge-tts voice.

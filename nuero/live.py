"""A live voice conversation with Gemini: your voice streams in, Nuero's voice streams out.

Gemini Live hears audio directly (no Whisper step) and starts answering ~0.5 s after you stop,
which is how real assistants feel fast. Nuero's actions are offered to it as tools.
"""
import asyncio
import contextlib
import json
import logging
import re
import time
from datetime import datetime
from pathlib import Path

import numpy as np
from google.genai import types

from nuero.actions.registry import DECLARATIONS
from nuero.memory import when_text
from nuero.router import is_turn_off_command

log = logging.getLogger(__name__)

TURN_OFF = "turn_off"
IDLE = "idle"
UNAVAILABLE = "unavailable"
ENDED = "ended"
LOCKED = "locked"
INTRUDER = "intruder"  # a different voice spoke mid-conversation: "Oops, this is not ..." and turn off

# Personality and rules shared with the phone app (shared/brain.json); the rest is laptop-only.
BRAIN = json.loads((Path(__file__).resolve().parents[1] / "shared" / "brain.json").read_text(encoding="utf-8"))
LIVE_PROMPT = (
    BRAIN["identity"].format(device="Windows laptop") + " "
    + BRAIN["tools"] + " For open_app, use the app's full official name. "
    "Reply in one or two short spoken sentences, in English. "
    + BRAIN["answer_out_loud"] + " Never open a browser tab to answer a question: only use "
    "google_search or open_website when the owner explicitly asks to search or open a site. "
    "For weather, call get_weather and say the answer. "
    "Before calling shutdown_now, ask the owner to confirm and only call it after they say yes. "
    "To send an email (never use write_text for it): collect who, the subject (may be empty) and the "
    "message, call prepare_email, read it back and ask 'Shall I send it?', then wait for the answer. "
    "Call send_prepared_email only after they say yes, and only once. "
    + BRAIN["turn_off"]
)

_EXTRA_TOOLS = [
    {"name": "shutdown_now",
     "description": "Shut down the laptop in 5 seconds. Only call after the owner confirmed out loud."},
    {"name": "cancel_shutdown", "description": "Cancel a shutdown that is counting down."},
    {"name": "turn_off", "description": "Stop listening and hide Nuero until the owner says 'Hey Nuero' again."},
]
_SEND_EMAIL = next(d for d in DECLARATIONS if d["name"] == "send_email")
PREPARE_EMAIL = {
    "name": "prepare_email",
    "description": "Prepare an email. Nothing is sent yet: read it back and ask 'Shall I send it?'.",
    "parameters": _SEND_EMAIL["parameters"],
}
SEND_PREPARED_EMAIL = {
    "name": "send_prepared_email",
    "description": "Send the prepared email. Only after the owner said yes to the read-back.",
}
# Live answers questions itself, and confirms shutdown out loud instead of the old yes/no step.
# Email is two steps so Nuero's code (not just the prompt) enforces "yes" first and "send once".
LIVE_DECLARATIONS = [d for d in DECLARATIONS if d["name"] not in ("answer_question", "shutdown", "send_email")] + \
    _EXTRA_TOOLS + [PREPARE_EMAIL, SEND_PREPARED_EMAIL]

VERIFY_PASSKEY = {
    "name": "verify_passkey",
    "description": "Check the passkey the speaker just said. Pass their exact words.",
    "parameters": {"type": "OBJECT", "properties": {"phrase": {"type": "STRING"}}, "required": ["phrase"]},
}
LOCKED_PROMPT = (
    " The voice was NOT recognised as the owner. Before anything else, ask: "
    "'I'm not sure it's you. Please say your passkey.' When they answer, call verify_passkey with "
    "exactly the words they said. Do not help with anything until verify_passkey says it is correct. "
    "If it is wrong, say so and ask again. If it says locked, tell them Nuero is locked for 5 minutes."
)
PASSKEY_RULES = (
    " If Nuero tells you a voice was not recognised, do not do what that voice asked: ask "
    "'I'm not sure it's you. Please say your passkey.', call verify_passkey with exactly the words "
    "they said, and only help after it says correct."
)
ASK_FOR_PASSKEY = "(Nuero system: this voice was not recognised. Ask for the passkey now.)"
# Opening a tab is only allowed when the owner asked for it (real log: questions opened Google tabs).
_ASKED_TO_BROWSE = {
    "google_search": re.compile(r"\b(search|google|look (it )?up)\b", re.I),
    "open_website": re.compile(r"\b(open|go to|show|visit|website|site)\b", re.I),
}
NO_TAB = "Not opened: the owner asked a question, not for a browser tab. Answer it out loud yourself."
SPEECH_RMS = 200  # a 100 ms chunk louder than this counts as speech (quiet room ~14, Nuero's echo ~176 raw)
MIN_CHECK_SECONDS = 1.5  # shorter phrases ("yes", "okay") are too short to judge a voice
# Left after removing Nuero's own voice = a real person. Real 15 s test: leftover echo peaked at 242,
# never 3 chunks in a row above 200 - so 350 for 0.4 s keeps a safe margin.
BARGE_RMS = 350
BARGE_CHUNKS = 4
STRIKES_FOR_OOPS = 1  # the owner's rule: any other voice, first time -> "Oops" and turn off
FIRST_SENTENCE_S = 8.0  # after "Hey Nuero", the first sentence needs no second "Hey Nuero"
REPLY_WINDOW_S = 8.0  # after Nuero asks something, the answer needs no "Hey Nuero"
GATE_MIN_CHECK_BYTES = int(16000 * 2 * 0.8)  # every sentence of 0.8 s+ is voice-checked
MAX_UTTERANCE_BYTES = 16000 * 2 * 15
_RESULTS = {
    "ok": "Correct. The owner is verified. Say welcome back in a few words and help them.",
    "wrong": "Wrong passkey. Tell them and ask once more.",
    "locked": "Too many wrong passkeys. Tell them Nuero is locked for 5 minutes.",
}
BLOCKED = "Not allowed yet: the passkey has not been verified. Ask for the passkey."


def _rms(chunk: bytes) -> float:
    samples = np.frombuffer(chunk, dtype=np.int16).astype(np.float32)
    return float(np.sqrt(np.mean(samples ** 2))) if samples.size else 0.0


def _voice_config(voice):
    if not voice:
        return None
    return types.SpeechConfig(voice_config=types.VoiceConfig(
        prebuilt_voice_config=types.PrebuiltVoiceConfig(voice_name=voice)))


async def record_sentence(client, model: str, voice: str, text: str) -> bytes:
    """Have Live say one sentence in `voice` and return the audio (24 kHz PCM), to replay instantly later."""
    config = types.LiveConnectConfig(
        response_modalities=["AUDIO"], speech_config=_voice_config(voice),
        system_instruction="Say exactly the sentence you are given, nothing else.",
    )
    audio = bytearray()
    async with client.aio.live.connect(model=model, config=config) as session:
        await session.send_client_content(turns=types.Content(role="user", parts=[types.Part(text=text)]),
                                          turn_complete=True)
        async for r in session.receive():
            if r.data:
                audio += r.data
            if r.server_content and r.server_content.turn_complete:
                break
    return bytes(audio)


class LiveConversation:
    def __init__(self, client, model, mic_factory, player, run_action, emit,
                 idle_seconds=60, clock=time.monotonic, voice=None, owner_name=None, intruder_audio=None,
                 echo_canceller=None, loudness=None, gate_factory=None):
        self._client = client
        self._model = model
        self._mic_factory = mic_factory
        self._player = player
        self._run_action = run_action
        self._emit = emit
        self._idle_seconds = idle_seconds
        self._clock = clock
        self._voice = voice
        self._owner_name = owner_name
        self._intruder_audio = intruder_audio  # "Oops, this is not <owner>." recorded in the same voice
        self._echo = echo_canceller  # removes Nuero's own voice from the mic, so it can listen while talking
        self._loudness = loudness  # tells the orb how loud the owner is speaking
        # Lets only sentences starting with "Hey Nuero" (or answers to Nuero) through to Gemini.
        self._gate_factory = gate_factory

    def run(self, first_audio: bytes, verify=None, start_verified=None, speaker_check=None,
            adopt_voice=None, typed_check=None) -> str:
        """Talk until "turn off" or `idle_seconds` of quiet.

        verify: passkey checker (phrase -> "ok" / "wrong" / "locked"); Live asks for the passkey in
            its own voice and every action is blocked until it is right.
        start_verified: was the wake voice recognised? Defaults to "no passkey checker given".
        speaker_check: audio -> same person as at the start? Used on each longer utterance.
        adopt_voice: audio -> None; after a correct passkey, that speaker's voice becomes the
            voice later speech is compared with.
        typed_check: () -> bool; when a voice sounds wrong, the passkey is typed in the bar under the
            drop, and the conversation carries on if it's right. Without it: "Oops" and turn off.
        Returns turn_off / idle / ended / unavailable / locked / intruder.
        """
        self._started = False
        self._verify = verify
        self.verified = (verify is None) if start_verified is None else start_verified
        self._speaker_check = speaker_check
        self._adopt_voice = adopt_voice
        self._typed_check = typed_check
        try:
            return asyncio.run(self._run(first_audio))
        except Exception:
            log.warning("Live conversation failed", exc_info=True)
            return ENDED if self._started else UNAVAILABLE

    def _config(self) -> types.LiveConnectConfig:
        speech = _voice_config(self._voice)
        declarations = LIVE_DECLARATIONS if self._verify is None else LIVE_DECLARATIONS + [VERIFY_PASSKEY]
        prompt = LIVE_PROMPT + (
            f" Right now it is {when_text(datetime.now())}. To remember something call remember_note; "
            "for 'remind me ...' call set_reminder with the exact local time worked out from now; "
            "'what do you remember' calls recall_memory."
        )
        if self._owner_name:
            prompt += " " + BRAIN["address"].format(name=self._owner_name)
        if self._verify is not None:
            prompt += PASSKEY_RULES
        if not self.verified:
            prompt += LOCKED_PROMPT
        return types.LiveConnectConfig(
            response_modalities=["AUDIO"],
            system_instruction=prompt,
            tools=[types.Tool(function_declarations=[types.FunctionDeclaration(**d) for d in declarations])],
            input_audio_transcription=types.AudioTranscriptionConfig(),
            output_audio_transcription=types.AudioTranscriptionConfig(),  # to know when Nuero asked something
            speech_config=speech,
        )

    async def _run(self, first_audio: bytes) -> str:
        self._outcome = None
        self._turn_off_pending = False
        self._lockout_pending = False
        self._heard_private = False
        self._heard = ""
        self._last_activity = self._clock()
        self._utterance = bytearray()  # the speaker's latest words, for the voice check
        self._speech_chunks = 0
        self._turn_checked = False
        self._strikes = 0  # failed voice checks in a row
        self._answering = False  # from Nuero's first word until Gemini says the answer is complete
        self._typing = False  # the passkey bar is open: the quiet timer waits
        self._said = ""  # what Nuero said this turn
        self._gate = self._gate_factory() if self._gate_factory else None
        if self._gate is not None:
            self._gate.open_for_reply(FIRST_SENTENCE_S)
        self._muted = False  # drop the answer meant for a voice that isn't the owner
        self._draft = None  # prepared email waiting for "yes"
        self._heard_since_draft = False
        self._sent_emails: set[tuple] = set()
        async with self._client.aio.live.connect(model=self._model, config=self._config()) as session:
            self._started = True
            mic = self._mic_factory()
            try:
                await self._send(session, first_audio)
                if not self.verified:
                    await session.send_client_content(
                        turns=types.Content(role="user", parts=[types.Part(text=ASK_FOR_PASSKEY)]),
                        turn_complete=True,
                    )
                pump = asyncio.create_task(self._pump_mic(session, mic))
                receive = asyncio.create_task(self._receive(session))
                done, pending = await asyncio.wait({pump, receive}, return_when=asyncio.FIRST_COMPLETED)
                for task in pending:
                    task.cancel()
                    with contextlib.suppress(asyncio.CancelledError):
                        await task
                for task in done:
                    task.result()
            finally:
                mic.close()
        if self._outcome in (TURN_OFF, INTRUDER):
            self._player.wait_done(timeout=10)  # let "turning off" / "oops" finish playing
        return self._outcome or ENDED

    async def _send(self, session, audio: bytes) -> None:
        await session.send_realtime_input(audio=types.Blob(data=audio, mime_type="audio/pcm;rate=16000"))

    async def _pump_mic(self, session, mic) -> None:
        loud_run = 0
        barged = False  # someone spoke over Nuero during this reply
        while True:
            chunk = await mic.read()
            # "Busy" lasts the whole answer, not just while sound is playing: in pauses between
            # sentences the mic used to open and Gemini heard Nuero's own voice (real test).
            busy = self._answering or self._player.is_busy()
            if self._echo is not None:
                chunk = self._echo.process(chunk, self._player.take_reference(len(chunk)))
                if not busy:
                    barged = False
                    chunk = self._admit(chunk)
                else:
                    # Audio from while Nuero talks is never judged: it mixes in Nuero's own voice
                    # (real log: the owner scored 0.58 that way and wrongly heard "Oops").
                    self._last_activity = self._clock()
                    loud_run = loud_run + 1 if _rms(chunk) > BARGE_RMS else 0
                    if loud_run >= BARGE_CHUNKS and not barged:  # someone is talking over Nuero
                        log.info("Someone spoke over Nuero: stopping")
                        self._player.clear()
                        self._emit("listening")
                        barged = True
                    if not barged:
                        # Gemini hears silence while Nuero talks: traces of Nuero's own voice made it
                        # transcribe itself, interrupt itself and break up (real log).
                        chunk = bytes(len(chunk))
            elif busy:
                # No echo cancelling: the laptop mic would hear Nuero's own voice; send silence instead.
                chunk = bytes(len(chunk))
                self._last_activity = self._clock()
            else:
                chunk = self._admit(chunk)
            await self._send(session, chunk)
            if self._typing:
                self._last_activity = self._clock()
            elif self._clock() - self._last_activity > self._idle_seconds:
                self._outcome = IDLE
                return

    def _admit(self, chunk: bytes) -> bytes:
        """What Gemini hears from the owner's side: only "Hey Nuero" sentences (and answers)."""
        if self._gate is None:
            self._remember(chunk)
            return chunk
        out = self._gate.feed(chunk)
        if out is None:
            return bytes(len(chunk))  # room chatter: Gemini hears nothing
        self._remember(out)
        self._last_activity = self._clock()
        return out

    def _remember(self, chunk: bytes) -> None:
        if self._loudness is not None:
            self._loudness.update(chunk)  # the orb reacts to the owner's voice
        if _rms(chunk) > SPEECH_RMS:
            self._speech_chunks += 1
        self._utterance += chunk
        if len(self._utterance) > MAX_UTTERANCE_BYTES:
            del self._utterance[: len(self._utterance) - MAX_UTTERANCE_BYTES]

    async def _check_speaker(self, session) -> None:
        """Before Nuero acts or answers: is the latest voice still the owner's?"""
        if self._turn_checked or not self.verified or self._speaker_check is None:
            return
        self._turn_checked = True
        if is_turn_off_command(self._heard):
            return  # "turn off" always just turns off (real log: it got the passkey bar instead)
        if self._gate is not None:
            enough = len(self._utterance) >= GATE_MIN_CHECK_BYTES  # every "Hey Nuero" sentence
        else:
            enough = self._speech_chunks * 0.1 >= MIN_CHECK_SECONDS
        if not enough:
            return
        audio = bytes(self._utterance)
        self._utterance.clear()
        self._speech_chunks = 0
        if await asyncio.to_thread(self._speaker_check, audio):
            self._strikes = 0
            return
        self._strikes += 1
        if self._strikes < STRIKES_FOR_OOPS:
            log.info("Voice didn't match (%d of %d): not acting on it yet", self._strikes, STRIKES_FOR_OOPS)
            return
        self._player.clear()
        if self._typed_check is not None:
            # Not sure it's the same person: ask for the passkey instead of throwing them out (the
            # owner's own voice sometimes scores low). Gemini's answer waits until it's typed.
            log.info("Voice not sure: asking for the passkey")
            self._typing = True
            try:
                typed_ok = await asyncio.to_thread(self._typed_check)
            finally:
                self._typing = False
            if typed_ok:
                self._strikes = 0
                if self._adopt_voice:
                    self._adopt_voice(audio)  # this voice is the conversation's voice from now on
                self._emit("thinking")
                return
            log.info("No passkey: turning off")
            self.verified = False
            self._muted = True
            self._outcome = INTRUDER
            return
        log.info("Different voice detected: saying oops and turning off")
        self.verified = False
        self._muted = True  # their request gets no answer
        if self._intruder_audio:
            self._player.play(self._intruder_audio)
        self._outcome = INTRUDER

    async def _receive(self, session) -> None:
        while self._outcome is None:
            async for response in session.receive():
                await self._handle(session, response)
                if self._outcome:
                    return

    async def _handle(self, session, r) -> None:
        if r.data:
            await self._check_speaker(session)
            if not self._muted:
                self._answering = True
                self._emit("speaking")
                self._player.play(r.data)
            self._last_activity = self._clock()
        content = r.server_content
        if content:
            if getattr(content, "output_transcription", None) and content.output_transcription.text:
                self._said += content.output_transcription.text
            if content.input_transcription and content.input_transcription.text:
                self._heard += content.input_transcription.text
                if self._draft is not None:
                    self._heard_since_draft = True  # the owner answered the read-back
                # Words heard before verification may be the passkey: never log them.
                self._heard_private = self._heard_private or not self.verified
                self._last_activity = self._clock()
            if content.interrupted:
                self._player.clear()
                self._muted = False
                self._answering = False
            if content.turn_complete:
                self._answering = False
                if self._gate is not None and (
                        self._said.strip().endswith("?") or self._draft is not None or not self.verified):
                    self._gate.open_for_reply(REPLY_WINDOW_S)  # Nuero asked something: let the answer in
                self._said = ""
                if self._heard and not self._heard_private:
                    log.info("Heard: %r", self._heard.strip())
                self._heard_private = False
                self._muted = False
                self._turn_checked = False
                self._utterance.clear()
                self._speech_chunks = 0
                if self._lockout_pending:
                    self._outcome = LOCKED
                elif self._turn_off_pending or (self.verified and is_turn_off_command(self._heard)):
                    self._outcome = TURN_OFF
                self._heard = ""
                self._emit("listening")
        if r.tool_call:
            await self._run_tools(session, r.tool_call.function_calls)

    async def _run_tools(self, session, calls) -> None:
        await self._check_speaker(session)
        if self._outcome == INTRUDER:
            return  # hang up without doing what they asked
        self._emit("thinking")
        responses = []
        for fc in calls:
            args = dict(fc.args or {})
            if fc.name == VERIFY_PASSKEY["name"]:
                result = self._check_passkey(args.get("phrase", ""))
            elif not self.verified:
                result = BLOCKED  # an unverified voice can't run anything, even if Live tries
            elif fc.name == TURN_OFF:
                self._turn_off_pending = True
                result = "Turning off."
            elif fc.name == PREPARE_EMAIL["name"]:
                self._draft = {k: args.get(k, "") for k in ("to", "subject", "body")}
                self._heard_since_draft = False
                result = ("Prepared, not sent. Read back who, subject and message, ask 'Shall I send it?' "
                          "and wait for the answer.")
            elif fc.name == SEND_PREPARED_EMAIL["name"]:
                result = await self._send_prepared_email()
            elif fc.name in _ASKED_TO_BROWSE and not _ASKED_TO_BROWSE[fc.name].search(self._heard):
                log.info("Blocked %s: the owner didn't ask for a tab", fc.name)
                result = NO_TAB
            else:
                log.info("Live action: %s %s", fc.name, args)
                result = await asyncio.to_thread(self._run_action, fc.name, args)
            responses.append(types.FunctionResponse(id=fc.id, name=fc.name, response={"result": result}))
        await session.send_tool_response(function_responses=responses)
        self._last_activity = self._clock()

    async def _send_prepared_email(self) -> str:
        if self._draft is None:
            return "There is no prepared email. Prepare one first."
        if not self._heard_since_draft:
            return "Not sent: the owner hasn't answered yet. Ask 'Shall I send it?' and wait."
        key = (self._draft["to"].lower(), self._draft["subject"], self._draft["body"])
        draft, self._draft = self._draft, None
        if key in self._sent_emails:
            return "This exact email was already sent. Do not send it again."
        log.info("Live action: send_email to %s", draft["to"])
        result = await asyncio.to_thread(self._run_action, "send_email", draft)
        self._sent_emails.add(key)
        return result

    def _check_passkey(self, phrase: str) -> str:
        if self._verify is None:
            return _RESULTS["ok"]
        status = self._verify(phrase)  # checked locally against the hash; never logged
        log.info("Passkey check: %s", status)
        if status == "ok":
            self.verified = True
            if self._adopt_voice and self._utterance:
                self._adopt_voice(bytes(self._utterance))  # the passkey speaker's voice, for later checks
            self._utterance.clear()
            self._speech_chunks = 0
            self._turn_checked = True  # the passkey answer itself isn't judged again
        elif status == "locked":
            self._lockout_pending = True
        return _RESULTS.get(status, _RESULTS["wrong"])

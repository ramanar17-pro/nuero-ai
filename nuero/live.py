"""A live voice conversation with Gemini: your voice streams in, Nuero's voice streams out.

Gemini Live hears audio directly (no Whisper step) and starts answering ~0.5 s after you stop,
which is how real assistants feel fast. Nuero's actions are offered to it as tools.
"""
import asyncio
import contextlib
import logging
import time

from google.genai import types

from nuero.actions.registry import DECLARATIONS
from nuero.router import is_turn_off_command

log = logging.getLogger(__name__)

TURN_OFF = "turn_off"
IDLE = "idle"
UNAVAILABLE = "unavailable"
ENDED = "ended"
LOCKED = "locked"

LIVE_PROMPT = (
    "You are Nuero, the owner's personal voice assistant on their Windows laptop. "
    "The owner wakes you by saying 'Hey Nuero'; that phrase is not a request. "
    "Call a tool whenever a request matches one. For open_app, use the app's full official name. "
    "Reply in one or two short spoken sentences, in English. "
    "Before calling shutdown_now, ask the owner to confirm and only call it after they say yes. "
    "To send an email, use send_email (never write_text): collect who, the subject (may be empty) and "
    "the message, then read them back and ask 'Shall I send it?'. Only call send_email after they say yes. "
    "When the owner says 'turn off' on its own, call turn_off."
)

_EXTRA_TOOLS = [
    {"name": "shutdown_now",
     "description": "Shut down the laptop in 5 seconds. Only call after the owner confirmed out loud."},
    {"name": "cancel_shutdown", "description": "Cancel a shutdown that is counting down."},
    {"name": "turn_off", "description": "Stop listening and hide Nuero until the owner says 'Hey Nuero' again."},
]
# Live answers questions itself, and confirms shutdown out loud instead of the old yes/no step.
LIVE_DECLARATIONS = [d for d in DECLARATIONS if d["name"] not in ("answer_question", "shutdown")] + _EXTRA_TOOLS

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
ASK_FOR_PASSKEY = "(Nuero system: this voice was not recognised. Ask for the passkey now.)"
_RESULTS = {
    "ok": "Correct. The owner is verified. Say welcome back in a few words and help them.",
    "wrong": "Wrong passkey. Tell them and ask once more.",
    "locked": "Too many wrong passkeys. Tell them Nuero is locked for 5 minutes.",
}
BLOCKED = "Not allowed yet: the passkey has not been verified. Ask for the passkey."


class LiveConversation:
    def __init__(self, client, model, mic_factory, player, run_action, emit,
                 idle_seconds=60, clock=time.monotonic, voice=None):
        self._client = client
        self._model = model
        self._mic_factory = mic_factory
        self._player = player
        self._run_action = run_action
        self._emit = emit
        self._idle_seconds = idle_seconds
        self._clock = clock
        self._voice = voice

    def run(self, first_audio: bytes, verify=None) -> str:
        """Talk until "turn off" or `idle_seconds` of quiet.

        verify: None when the owner's voice was recognised. Otherwise a passkey checker
        (phrase -> "ok" / "wrong" / "locked"): Live asks for the passkey in its own voice and
        every action is blocked until it is right.
        Returns turn_off / idle / ended / unavailable / locked.
        """
        self._started = False
        self._verify = verify
        self.verified = verify is None
        try:
            return asyncio.run(self._run(first_audio))
        except Exception:
            log.warning("Live conversation failed", exc_info=True)
            return ENDED if self._started else UNAVAILABLE

    def _config(self) -> types.LiveConnectConfig:
        speech = None
        if self._voice:
            speech = types.SpeechConfig(voice_config=types.VoiceConfig(
                prebuilt_voice_config=types.PrebuiltVoiceConfig(voice_name=self._voice)))
        declarations = LIVE_DECLARATIONS if self.verified else LIVE_DECLARATIONS + [VERIFY_PASSKEY]
        return types.LiveConnectConfig(
            response_modalities=["AUDIO"],
            system_instruction=LIVE_PROMPT if self.verified else LIVE_PROMPT + LOCKED_PROMPT,
            tools=[types.Tool(function_declarations=[types.FunctionDeclaration(**d) for d in declarations])],
            input_audio_transcription=types.AudioTranscriptionConfig(),
            speech_config=speech,
        )

    async def _run(self, first_audio: bytes) -> str:
        self._outcome = None
        self._turn_off_pending = False
        self._lockout_pending = False
        self._heard_private = False
        self._heard = ""
        self._last_activity = self._clock()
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
        if self._outcome == TURN_OFF:
            self._player.wait_done(timeout=10)  # let "turning off" finish playing
        return self._outcome or ENDED

    async def _send(self, session, audio: bytes) -> None:
        await session.send_realtime_input(audio=types.Blob(data=audio, mime_type="audio/pcm;rate=16000"))

    async def _pump_mic(self, session, mic) -> None:
        while True:
            chunk = await mic.read()
            if self._player.is_busy():
                # The laptop mic would hear Nuero's own voice; send silence instead.
                chunk = bytes(len(chunk))
                self._last_activity = self._clock()
            await self._send(session, chunk)
            if self._clock() - self._last_activity > self._idle_seconds:
                self._outcome = IDLE
                return

    async def _receive(self, session) -> None:
        while self._outcome is None:
            async for response in session.receive():
                await self._handle(session, response)
                if self._outcome:
                    return

    async def _handle(self, session, r) -> None:
        if r.data:
            self._emit("speaking")
            self._player.play(r.data)
            self._last_activity = self._clock()
        content = r.server_content
        if content:
            if content.input_transcription and content.input_transcription.text:
                self._heard += content.input_transcription.text
                # Words heard before verification may be the passkey: never log them.
                self._heard_private = self._heard_private or not self.verified
                self._last_activity = self._clock()
            if content.interrupted:
                self._player.clear()
            if content.turn_complete:
                if self._heard and not self._heard_private:
                    log.info("Heard: %r", self._heard.strip())
                self._heard_private = False
                if self._lockout_pending:
                    self._outcome = LOCKED
                elif self._turn_off_pending or (self.verified and is_turn_off_command(self._heard)):
                    self._outcome = TURN_OFF
                self._heard = ""
                self._emit("listening")
        if r.tool_call:
            await self._run_tools(session, r.tool_call.function_calls)

    async def _run_tools(self, session, calls) -> None:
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
            else:
                log.info("Live action: %s %s", fc.name, args)
                result = await asyncio.to_thread(self._run_action, fc.name, args)
            responses.append(types.FunctionResponse(id=fc.id, name=fc.name, response={"result": result}))
        await session.send_tool_response(function_responses=responses)
        self._last_activity = self._clock()

    def _check_passkey(self, phrase: str) -> str:
        if self._verify is None:
            return _RESULTS["ok"]
        status = self._verify(phrase)  # checked locally against the hash; never logged
        log.info("Passkey check: %s", status)
        if status == "ok":
            self.verified = True
        elif status == "locked":
            self._lockout_pending = True
        return _RESULTS.get(status, _RESULTS["wrong"])

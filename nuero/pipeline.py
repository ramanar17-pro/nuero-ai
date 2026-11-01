"""The worker loop: wake → voice lock → live conversation (or the classic path as a backup)."""
import logging
import time

from nuero.actions import system
from nuero.actions.registry import ActionContext, dispatch
from nuero.errors import ApiKeyError, MicrophoneError, OfflineError
from nuero.router import is_turn_off_command, route
from nuero.wake import strip_wake

log = logging.getLogger(__name__)

OFFLINE_MESSAGE = "I'm offline right now."
ERROR_MESSAGE = "Sorry, something went wrong."
NOT_YOU = "I'm not sure it's you. Say your passkey."
WRONG = "That's not right."
LOCKED = "Locked for 5 minutes."
WRITE_PASSKEY = "Write the passkey below."
TRY_AGAIN = "That's not right. Try again."
LOCKED_TYPED = "Too many wrong tries. Nuero is locked for 5 minutes."
KEY_PROBLEM = "Gemini API key is missing or wrong — run install.py"
MIC_PROBLEM = "Nuero can't find a microphone"
MIC_RETRY_SECONDS = 30
TURNING_OFF = "Turning off."
SESSION_IDLE_SECONDS = 10 * 60  # after this long without a command, check the voice again


class Pipeline:
    def __init__(self, wake, ears, lock, brain, speaker, emit, notify, capture_window,
                 dispatch_fn=dispatch, sleep=time.sleep, route_fn=route, clock=time.monotonic,
                 live_factory=None, confirm_wake=None, ask_passkey=None, say_line=None):
        self._wake = wake
        self._ears = ears
        self._lock = lock
        self._brain = brain
        self._speaker = speaker
        self._emit = emit
        self._notify = notify
        self._capture_window = capture_window
        self._dispatch = dispatch_fn
        self._sleep = sleep
        self._route = route_fn
        self._clock = clock
        self._live_factory = live_factory  # run_action -> conversation with .run(first_audio)
        self._confirm_wake = confirm_wake  # wake audio -> really "Hey Nuero"? (a second opinion)
        self._ask_passkey = ask_passkey  # shows the box near the orb -> typed text, or None if closed
        self._say_line = say_line or self._say  # Nuero's own (Live) voice for its fixed sentences
        self.paused = False
        self._stopped = False
        self._sleep_requested = False
        self._session_until = 0.0  # owner verified until this time (voice or passkey)
        self.busy = False  # in a conversation: reminders wait until it ends
        self.rest_state = "sleep"  # how the orb was left, so a reminder can put it back

    def stop(self) -> None:
        self._stopped = True

    def run_forever(self) -> None:
        while not self._stopped:
            try:
                self.run_once()
            except MicrophoneError:
                log.exception("Microphone problem")
                self._emit("hide")
                self._notify(MIC_PROBLEM)
                self._sleep(MIC_RETRY_SECONDS)
            except Exception:
                log.exception("Unexpected error in pipeline")
                self._emit("hide")

    def _should_stop(self) -> bool:
        return self.paused or self._stopped or self._lock.is_locked()

    def run_once(self) -> None:
        if self._should_stop():
            self._sleep(0.5)
            return
        wake_audio = self._wake.wait(self._should_stop)
        if wake_audio is None:
            return
        if self._confirm_wake is not None and not self._confirm_wake(wake_audio):
            log.info("Not really 'Hey Nuero': ignored, orb stays hidden")
            return
        target = self._capture_window()
        self.busy = True
        self._emit("listening")
        self._sleep_requested = False
        self._doze = False
        try:
            self._handle(wake_audio, target)
        except OfflineError:
            log.warning("Offline", exc_info=True)
            self._emit("offline")
            self._speaker.say_offline(OFFLINE_MESSAGE)
        except ApiKeyError:
            log.exception("Gemini rejected the API key")
            self._notify(KEY_PROBLEM)
        except MicrophoneError:
            raise
        except Exception:
            log.exception("Command failed")
            self._say(ERROR_MESSAGE)
        finally:
            # "hide" leaves the orb on screen; "doze" dims it (say "Hey Nuero" again); "sleep" removes it.
            self.rest_state = "sleep" if self._sleep_requested else "doze" if self._doze else "hide"
            self._emit(self.rest_state)
            self.busy = False

    def _handle(self, wake_audio: bytes, target) -> None:
        if self._live_factory is None:
            return self._handle_classic(wake_audio, target)
        # Every "Hey Nuero" and every longer sentence is checked against the owner's voice: no "voice that
        # started the conversation" is kept (owner's choice B, 1 Nov), so with no session voice the lock's
        # same_speaker is the owner check.
        if self._clock() < self._session_until:
            owner = self._lock.same_speaker(wake_audio)
            if not owner:
                log.info("Wake voice differs from this session's voice: passkey needed")
                self._session_until = 0.0
        else:
            owner = self._lock.is_owner(wake_audio)
        if not owner and self._ask_passkey is not None:
            if not self._typed_passkey_ok():
                self._turn_off()
                return
            # The passkey allows this one request; anyone but the owner talking on gets "Oops".
            self._session_until = self._clock() + SESSION_IDLE_SECONDS
            owner = True
        # Live asks for the passkey itself (same voice) when the wake voice isn't recognised, or when a
        # different voice speaks later in the conversation; actions are blocked until it's right.
        conversation = self._live_factory(lambda name, args: self._run_live_action(name, args, target))
        typed = self._ask_passkey is not None  # the passkey is typed in the bar, never said out loud
        outcome = conversation.run(
            wake_audio, verify=None if typed else self._lock.try_passkey, start_verified=owner,
            speaker_check=self._lock.same_speaker, adopt_voice=None if typed else self._lock.start_session,
            typed_check=None,  # owner's rule: mid-conversation another voice gets "Oops" and turn off
        )
        log.info("Live conversation ended: %s", outcome)
        if outcome == "unavailable":
            log.warning("Gemini Live unavailable; using the classic path")
            self._handle_classic(wake_audio, target)
        elif outcome == "intruder":
            self._turn_off()  # "Oops, this is not ..." was said; next "Hey Nuero" checks the voice again
        elif outcome == "turn_off" and conversation.verified:
            self._turn_off()
        else:
            self._doze = True  # the talk is over; the orb stays, dimmed, until "Hey Nuero"
            if conversation.verified:
                self._session_until = self._clock() + SESSION_IDLE_SECONDS

    def _typed_passkey_ok(self) -> bool:
        """'Write the passkey below.' The passkey is typed (dots only), never spoken or logged."""
        self._line(WRITE_PASSKEY)
        while True:
            typed = self._ask_passkey()
            if typed is None:
                log.info("Passkey box closed")
                return False
            result = self._lock.try_passkey(typed)
            if result == "ok":
                return True
            if result == "locked":
                self._line(LOCKED_TYPED)
                return False
            self._line(TRY_AGAIN)

    def _line(self, text: str) -> None:
        self._emit("speaking")
        self._say_line(text)

    def _run_live_action(self, name: str, args: dict, target) -> str:
        if name == "shutdown_now":
            return system.shutdown_now()
        if name == "cancel_shutdown":
            return system.cancel_shutdown()
        ctx = ActionContext(
            say=self._say, listen=self._listen_text, target_window=target, answer=self._brain.answer_question,
        )
        return self._dispatch(name, args, ctx)

    def _turn_off(self) -> None:
        log.info("Turn off: hiding the orb")
        self._session_until = 0.0
        self._lock.end_session()
        self._sleep_requested = True

    def _handle_classic(self, wake_audio: bytes, target) -> None:
        text = strip_wake(self._ears.transcribe(wake_audio))
        audio = wake_audio
        if not text:
            heard = self._ears.listen()
            if heard is None:
                return
            text, audio = heard.text, heard.audio
        log.info("Heard: %r", text)  # the command only; the passkey is never logged
        if not self._verified(audio):
            return
        if is_turn_off_command(text):
            self._say(TURNING_OFF)
            self._turn_off()
            return
        self._emit("thinking")
        decision = self._route(text)
        if decision is not None:
            log.info("Handled locally: %s %s", decision.name, decision.args)
        else:
            decision = self._brain.decide(text)
        if decision.kind == "call":
            ctx = ActionContext(
                say=self._say, listen=self._listen_text,
                target_window=target, answer=self._brain.answer_question,
            )
            reply = self._dispatch(decision.name, decision.args, ctx)
        else:
            reply = decision.text
        self._say(reply)

    def _verified(self, audio: bytes) -> bool:
        """Check the owner once per session: until "turn off" or 10 idle minutes."""
        now = self._clock()
        if now < self._session_until:
            log.info("Voice check skipped: session active")
        elif not (self._lock.is_owner(audio) or self._passkey_ok()):
            return False
        self._session_until = now + SESSION_IDLE_SECONDS
        return True

    def _passkey_ok(self) -> bool:
        if self._ask_passkey is not None:
            return self._typed_passkey_ok()
        self._say(NOT_YOU)
        result = self._lock.try_passkey(self._listen_text())
        if result == "ok":
            return True
        self._say(LOCKED if result == "locked" else WRONG)
        return False

    def _say(self, text: str) -> None:
        self._emit("speaking")
        self._speaker.say(text)

    def _listen_text(self) -> str:
        self._emit("listening")
        heard = self._ears.listen()
        return heard.text if heard else ""

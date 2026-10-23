"""The worker loop: wake → ears → voice lock → brain → action → voice."""
import logging
import re
import time

from nuero.actions.registry import ActionContext, dispatch
from nuero.errors import ApiKeyError, MicrophoneError, OfflineError
from nuero.router import route
from nuero.wake import strip_wake

log = logging.getLogger(__name__)

OFFLINE_MESSAGE = "I'm offline right now."
ERROR_MESSAGE = "Sorry, something went wrong."
NOT_YOU = "I'm not sure it's you. Say your passkey."
WRONG = "That's not right."
LOCKED = "Locked for 5 minutes."
KEY_PROBLEM = "Gemini API key is missing or wrong — run install.py"
MIC_PROBLEM = "Nuero can't find a microphone"
MIC_RETRY_SECONDS = 30
TURNING_OFF = "Turning off."
SESSION_IDLE_SECONDS = 10 * 60  # after this long without a command, check the voice again
_TURN_OFF_MAX_WORDS = 6  # room for a misheard wake word, e.g. "Hey new arrow, turn off."


def is_turn_off_command(text: str) -> bool:
    """"turn off" at the very end hides the orb; "turn off the volume" is a normal command."""
    words = re.sub(r"[^a-z ]", " ", text.lower()).split()
    return 2 <= len(words) <= _TURN_OFF_MAX_WORDS and words[-2:] == ["turn", "off"]


class Pipeline:
    def __init__(self, wake, ears, lock, brain, speaker, emit, notify, capture_window,
                 dispatch_fn=dispatch, sleep=time.sleep, route_fn=route, clock=time.monotonic):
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
        self.paused = False
        self._stopped = False
        self._sleep_requested = False
        self._session_until = 0.0  # owner verified until this time (voice or passkey)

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
        target = self._capture_window()
        self._emit("listening")
        self._sleep_requested = False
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
            # "hide" leaves the orb on screen; only "sleep" makes it go away.
            self._emit("sleep" if self._sleep_requested else "hide")

    def _handle(self, wake_audio: bytes, target) -> None:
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
            log.info("Turn off: hiding the orb")
            self._session_until = 0.0
            self._say(TURNING_OFF)
            self._sleep_requested = True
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

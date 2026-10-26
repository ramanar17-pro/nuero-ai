"""Listens offline for "Hello Nuero": to wake Nuero, and to let only sentences addressed to it through."""
import json
import logging
import re
import time
from pathlib import Path
from typing import Callable, Iterable

import numpy as np

from nuero.errors import MicrophoneError

log = logging.getLogger(__name__)

SAMPLE_RATE = 16000
CHUNK_FRAMES = 4000
MAX_BUFFER_BYTES = SAMPLE_RATE * 2 * 20  # 20 seconds of 16-bit mono
# "nuero" is not in Vosk's vocabulary; these sound the same.
# The look-alikes are listed too, so "Hey Nuero" is recognised as itself (and refused) instead of
# being squeezed into the nearest allowed phrase "hello neuro" (real test).
GRAMMAR = ["hello neuro", "hello nero", "hey neuro", "hey nero", "neuro", "nero", "[unk]"]

# The owner's rule: ONLY "Hello Nuero" wakes Nuero (not "Hey Nuero", not "Nuero" alone).
_WAKE_IN_RESULT = re.compile(r"\bhello (neuro|nero)\b")
# Includes Whisper's real misspellings of "Nuero" ("new arrow", "Nwiro").
_WAKE_PREFIX = re.compile(
    r"\b(hello|hey|hi|hay|a)[\s,]+(nuero|neuro|nero|neero|niro|nearo|nehru|nuro|nwiro|newro|new arrow)\b[\s,.!?]*",
    re.I,
)
_GREETINGS = {"hello", "hey", "hi", "hay", "okay"}


def is_wake(result_text: str) -> bool:
    return bool(_WAKE_IN_RESULT.search(result_text.lower()))


# The small detector often hears the owner's real "Hello Nuero" as "hey neuro" (real log), so this goes
# to Whisper too; Whisper's second opinion still refuses a real "Hey Nuero".
_MISHEARD_WAKE = re.compile(r"\bhey (neuro|nero)\b")
_NAME = re.compile(r"\b(neuro|nero)\b")
HELLO_THEN_NAME_CHUNKS = 12  # "hello" ... "neuro" as two pieces, up to 3 s apart (a pause between words)


# Whisper's second opinion: it starts with "Hello" (not "Hey"). The small detector already heard the
# name, and Whisper can't spell "Nuero" ("girl", "New Arrow", "Nwiro" in real tests), so the name isn't
# checked here - only that it isn't a greeting to people ("Hello there", "Hello everyone").
_CONFIRM = re.compile(
    r"^\W*(?:[a-z']+\W+)?(hello|hallo|hullo|helo)\b(?![\s,]+(there|everyone|everybody|all|guys|friends)\b)",
    re.I,
)


def confirms_hello_nuero(transcript: str) -> bool:
    """True if an accurate transcript of the wake recording really says "Hello Nuero".

    The small always-on detector sometimes mistakes other talk for the wake phrase (real log:
    the orb popped up with nobody saying it), so its guess is double-checked with Whisper.
    """
    return bool(_CONFIRM.match(transcript))


def strip_wake(transcript: str) -> str:
    """Remove the wake phrase so only the command is left."""
    match = _WAKE_PREFIX.search(transcript)
    if match:
        return transcript[match.end():].strip()
    words = re.sub(r"[^a-z0-9 ]", " ", transcript.lower()).split()
    # Just the wake word, misheard ("Hello", "Hey there."): no command in it.
    if len(words) <= 1 or (words[0] in _GREETINGS and len(words) <= 3):
        return ""
    return transcript.strip()


def detect(chunks: Iterable[bytes], recognizer, should_stop: Callable[[], bool]) -> bytes | None:
    """Audio of a possible "Hello Nuero", for Whisper to confirm; None when stopped or the audio ends."""
    buffer = bytearray()
    since_hello = None  # chunks since a lone "hello", which may be followed by "neuro"
    for chunk in chunks:
        if should_stop():
            return None
        buffer += chunk
        if len(buffer) > MAX_BUFFER_BYTES:
            del buffer[: len(buffer) - MAX_BUFFER_BYTES]
        if since_hello is not None:
            since_hello += 1
            if since_hello > HELLO_THEN_NAME_CHUNKS:
                since_hello = None
        if recognizer.AcceptWaveform(chunk):
            text = json.loads(recognizer.Result()).get("text", "")
            if is_wake(text):
                log.info("Wake word heard")
                return bytes(buffer)
            if _MISHEARD_WAKE.search(text) or (since_hello is not None and _NAME.search(text)):
                log.info("Maybe the wake word (%r): asking Whisper", text)
                return bytes(buffer)
            if "hello" in text.split() or _NAME.search(text):
                log.info("Almost heard the wake word: %r", text)  # helps explain "Nuero didn't respond"
            if text.split()[-1:] == ["hello"]:
                since_hello = 0
                continue  # keep the audio: "neuro" may come next
            since_hello = None
            buffer.clear()
    return None


QUIET_RMS = 150  # below this a 100 ms chunk counts as silence
PREROLL_S = 3.0  # how much recent audio is kept, so "Hello Nuero" itself is included


def _rms(chunk: bytes) -> float:
    samples = np.frombuffer(chunk, dtype=np.int16).astype(np.float32)
    return float(np.sqrt(np.mean(samples ** 2))) if samples.size else 0.0


class WakeGate:
    """During a conversation, only sentences that start with "Hello Nuero" get through to Gemini.

    Everything else said in the room stays silent (real log: Nuero answered people chatting nearby).
    open_for_reply() lets one answer through without the wake phrase, e.g. after "Shall I send it?".
    """

    def __init__(self, recognizer, close_after_s: float = 1.2, clock=time.monotonic):
        self._rec = recognizer
        self._close_after = close_after_s
        self._clock = clock
        self._preroll = bytearray()
        self._sentence = bytearray()
        self._finished = b""
        self._quiet_s = 0.0
        self._reply_until = None
        self.is_open = False

    def open_for_reply(self, seconds: float) -> None:
        self._reply_until = self._clock() + seconds

    def take_sentence(self) -> bytes:
        """The last complete sentence that got through (for the voice check), once."""
        sentence, self._finished = self._finished, b""
        return sentence

    def feed(self, chunk: bytes) -> bytes | None:
        """Audio to send to Gemini now, or None to send silence."""
        if self.is_open:
            return self._continue(chunk)
        self._preroll += chunk
        if len(self._preroll) > SAMPLE_RATE * 2 * PREROLL_S:
            del self._preroll[: len(self._preroll) - int(SAMPLE_RATE * 2 * PREROLL_S)]
        if self._reply_until is not None:
            if self._clock() > self._reply_until:
                self._reply_until = None
            elif _rms(chunk) > QUIET_RMS:  # the owner is answering Nuero's question
                self._reply_until = None
                return self._open(chunk)
        if self._rec.AcceptWaveform(chunk):
            text = json.loads(self._rec.Result()).get("text", "")
        else:
            text = json.loads(self._rec.PartialResult()).get("partial", "")
        if is_wake(text):
            log.info("Hello Nuero heard mid-conversation")
            return self._open(bytes(self._preroll))
        return None

    def _open(self, audio: bytes) -> bytes:
        self.is_open = True
        self._quiet_s = 0.0
        self._sentence = bytearray(audio)
        self._preroll.clear()
        self._rec.Reset()
        return audio

    def _continue(self, chunk: bytes) -> bytes:
        self._sentence += chunk
        if _rms(chunk) > QUIET_RMS:
            self._quiet_s = 0.0
        else:
            self._quiet_s += len(chunk) / (SAMPLE_RATE * 2)
        if self._quiet_s >= self._close_after - 1e-9:  # the sentence is over
            self.is_open = False
            self._finished = bytes(self._sentence)
            self._sentence.clear()
        return chunk


class WakeListener:
    def __init__(self, model_dir: Path):
        from vosk import Model, SetLogLevel

        SetLogLevel(-1)
        self._model = Model(str(model_dir))

    def make_gate(self) -> WakeGate:
        from vosk import KaldiRecognizer

        return WakeGate(KaldiRecognizer(self._model, SAMPLE_RATE, json.dumps(GRAMMAR)))

    def wait(self, should_stop: Callable[[], bool] = lambda: False) -> bytes | None:
        """Block until the wake phrase is heard. The mic is released when this returns."""
        import pyaudio
        from vosk import KaldiRecognizer

        recognizer = KaldiRecognizer(self._model, SAMPLE_RATE, json.dumps(GRAMMAR))
        audio = pyaudio.PyAudio()
        try:
            try:
                stream = audio.open(
                    format=pyaudio.paInt16, channels=1, rate=SAMPLE_RATE,
                    input=True, frames_per_buffer=CHUNK_FRAMES,
                )
            except OSError as e:
                raise MicrophoneError(str(e)) from e
            try:
                chunks = iter(lambda: stream.read(CHUNK_FRAMES, exception_on_overflow=False), None)
                return detect(chunks, recognizer, should_stop)
            finally:
                stream.stop_stream()
                stream.close()
        finally:
            audio.terminate()

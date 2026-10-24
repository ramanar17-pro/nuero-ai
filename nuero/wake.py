"""Listens offline for "Hey Nuero" and returns the audio of that utterance."""
import json
import logging
import re
from pathlib import Path
from typing import Callable, Iterable

from nuero.errors import MicrophoneError

log = logging.getLogger(__name__)

SAMPLE_RATE = 16000
CHUNK_FRAMES = 4000
MAX_BUFFER_BYTES = SAMPLE_RATE * 2 * 20  # 20 seconds of 16-bit mono
# "nuero" is not in Vosk's vocabulary; these sound the same.
GRAMMAR = ["hey neuro", "hey nero", "[unk]"]

# Only the full "Hey Nuero" wakes Nuero (the owner's rule), never "Nuero" on its own.
_WAKE_IN_RESULT = re.compile(r"\bhey (neuro|nero)\b")
# Includes Whisper's real misspellings of "Nuero" ("new arrow", "Nwiro").
_WAKE_PREFIX = re.compile(
    r"\b(hey|hi|hay|a)[\s,]+(nuero|neuro|nero|neero|niro|nearo|nehru|nuro|nwiro|newro|new arrow)\b[\s,.!?]*",
    re.I,
)
_GREETINGS = {"hey", "hi", "hay", "okay"}


def is_wake(result_text: str) -> bool:
    return bool(_WAKE_IN_RESULT.search(result_text.lower()))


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
    buffer = bytearray()
    for chunk in chunks:
        if should_stop():
            return None
        buffer += chunk
        if len(buffer) > MAX_BUFFER_BYTES:
            del buffer[: len(buffer) - MAX_BUFFER_BYTES]
        if recognizer.AcceptWaveform(chunk):
            text = json.loads(recognizer.Result()).get("text", "")
            if is_wake(text):
                log.info("Wake word heard")
                return bytes(buffer)
            if "hey" in text.split() or "neuro" in text or "nero" in text:
                log.info("Almost heard the wake word: %r", text)  # helps explain "Nuero didn't respond"
            buffer.clear()
    return None


class WakeListener:
    def __init__(self, model_dir: Path):
        from vosk import Model, SetLogLevel

        SetLogLevel(-1)
        self._model = Model(str(model_dir))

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

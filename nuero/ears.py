"""Records a spoken command and turns it into text with Whisper, offline on the laptop."""
import threading
from dataclasses import dataclass

import numpy as np
import speech_recognition as sr

from nuero.errors import MicrophoneError

SAMPLE_RATE = 16000
WHISPER_MODEL = "base.en"


@dataclass
class Heard:
    text: str
    audio: bytes  # 16 kHz, 16-bit mono PCM (used by the voice lock)


def _load_whisper():
    from faster_whisper import WhisperModel

    return WhisperModel(WHISPER_MODEL, device="cpu", compute_type="int8")


class WhisperTranscriber:
    """Speech to text. The model loads on first use and is then reused."""

    def __init__(self, model_factory=_load_whisper):
        self._model_factory = model_factory
        self._model = None
        self._lock = threading.Lock()

    def __call__(self, raw: bytes) -> str:
        if not raw:
            return ""
        with self._lock:
            if self._model is None:
                self._model = self._model_factory()
        audio = np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0
        segments, _ = self._model.transcribe(audio, language="en", beam_size=1, vad_filter=True)
        return " ".join(s.text.strip() for s in segments).strip()


class Ears:
    def __init__(self, start_timeout=5, max_seconds=15, recognizer=None, microphone_factory=None,
                 transcriber=None):
        self._start_timeout = start_timeout
        self._max_seconds = max_seconds
        self._recognizer = recognizer or sr.Recognizer()
        self._recognizer.pause_threshold = 1.0
        self._microphone_factory = microphone_factory or (lambda: sr.Microphone(sample_rate=SAMPLE_RATE))
        self._transcriber = transcriber or WhisperTranscriber()

    def listen(self) -> Heard | None:
        try:
            with self._microphone_factory() as source:
                audio = self._recognizer.listen(
                    source, timeout=self._start_timeout, phrase_time_limit=self._max_seconds
                )
        except sr.WaitTimeoutError:
            return None
        except OSError as e:
            raise MicrophoneError(str(e)) from e
        raw = audio.get_raw_data(convert_rate=SAMPLE_RATE, convert_width=2)
        text = self._transcriber(raw)
        return Heard(text, raw) if text else None

    def transcribe(self, raw: bytes) -> str:
        return self._transcriber(raw)

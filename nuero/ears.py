"""Records a spoken command and turns it into text with Google's free speech recognition."""
from dataclasses import dataclass

import speech_recognition as sr

from nuero.errors import MicrophoneError, OfflineError

SAMPLE_RATE = 16000


@dataclass
class Heard:
    text: str
    audio: bytes  # 16 kHz, 16-bit mono PCM (used by the voice lock)


class Ears:
    def __init__(self, start_timeout=5, max_seconds=15, recognizer=None, microphone_factory=None):
        self._start_timeout = start_timeout
        self._max_seconds = max_seconds
        self._recognizer = recognizer or sr.Recognizer()
        self._recognizer.pause_threshold = 1.0
        self._microphone_factory = microphone_factory or (lambda: sr.Microphone(sample_rate=SAMPLE_RATE))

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
        text = self._recognize(audio)
        if not text:
            return None
        return Heard(text, audio.get_raw_data(convert_rate=SAMPLE_RATE, convert_width=2))

    def transcribe(self, raw: bytes) -> str:
        return self._recognize(sr.AudioData(raw, SAMPLE_RATE, 2))

    def _recognize(self, audio) -> str:
        try:
            return self._recognizer.recognize_google(audio, language="en-US").strip()
        except sr.UnknownValueError:
            return ""
        except sr.RequestError as e:
            raise OfflineError(str(e)) from e

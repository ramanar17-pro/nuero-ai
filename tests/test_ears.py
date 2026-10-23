import pytest
import speech_recognition as sr

from nuero.ears import Ears, Heard
from nuero.errors import OfflineError


class FakeAudio:
    def get_raw_data(self, convert_rate=None, convert_width=None):
        return b"\x01\x02"


class FakeMic:
    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class FakeRecognizer:
    def __init__(self, text="open downloads", listen_error=None, recognize_error=None):
        self.text = text
        self.listen_error = listen_error
        self.recognize_error = recognize_error
        self.pause_threshold = 0.8
        self.recognized = []

    def listen(self, source, timeout, phrase_time_limit):
        self.listen_args = (timeout, phrase_time_limit)
        if self.listen_error:
            raise self.listen_error
        return FakeAudio()

    def recognize_google(self, audio, language):
        self.recognized.append((audio, language))
        if self.recognize_error:
            raise self.recognize_error
        return self.text


def make_ears(recognizer):
    return Ears(start_timeout=5, max_seconds=15, recognizer=recognizer, microphone_factory=FakeMic)


def test_listen_returns_text_and_audio():
    recognizer = FakeRecognizer()
    assert make_ears(recognizer).listen() == Heard("open downloads", b"\x01\x02")
    assert recognizer.listen_args == (5, 15)
    assert recognizer.recognized[0][1] == "en-US"
    assert recognizer.pause_threshold == 1.0


def test_listen_timeout_returns_none():
    assert make_ears(FakeRecognizer(listen_error=sr.WaitTimeoutError())).listen() is None


def test_unintelligible_speech_returns_none():
    assert make_ears(FakeRecognizer(recognize_error=sr.UnknownValueError())).listen() is None


def test_network_failure_raises_offline():
    with pytest.raises(OfflineError):
        make_ears(FakeRecognizer(recognize_error=sr.RequestError("down"))).listen()


def test_transcribe_raw_audio():
    recognizer = FakeRecognizer(text="hey neuro open downloads")
    assert make_ears(recognizer).transcribe(b"\x00\x00" * 100) == "hey neuro open downloads"
    audio, _ = recognizer.recognized[0]
    assert isinstance(audio, sr.AudioData)
    assert audio.sample_rate == 16000

import numpy as np
import pytest
import speech_recognition as sr

from nuero.ears import Ears, Heard, WhisperTranscriber
from nuero.errors import MicrophoneError


class FakeAudio:
    def get_raw_data(self, convert_rate=None, convert_width=None):
        self.convert = (convert_rate, convert_width)
        return b"\x01\x02"


class FakeMic:
    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class FakeRecognizer:
    def __init__(self, listen_error=None):
        self.listen_error = listen_error
        self.pause_threshold = 0.8

    def listen(self, source, timeout, phrase_time_limit):
        self.listen_args = (timeout, phrase_time_limit)
        if self.listen_error:
            raise self.listen_error
        self.audio = FakeAudio()
        return self.audio


class FakeTranscriber:
    def __init__(self, text="open downloads"):
        self.text = text
        self.received = []
        self.hints = []

    def __call__(self, raw, hint=None):
        self.received.append(raw)
        self.hints.append(hint)
        return self.text


def make_ears(recognizer, transcriber=None):
    return Ears(
        start_timeout=5, max_seconds=15, recognizer=recognizer,
        microphone_factory=FakeMic, transcriber=transcriber or FakeTranscriber(),
    )


def test_listen_returns_text_and_audio():
    recognizer = FakeRecognizer()
    transcriber = FakeTranscriber()
    assert make_ears(recognizer, transcriber).listen() == Heard("open downloads", b"\x01\x02")
    assert recognizer.listen_args == (5, 15)
    assert recognizer.audio.convert == (16000, 2)
    assert transcriber.received == [b"\x01\x02"]
    assert recognizer.pause_threshold == 1.0


def test_listen_timeout_returns_none():
    assert make_ears(FakeRecognizer(listen_error=sr.WaitTimeoutError())).listen() is None


def test_silence_or_mumble_returns_none():
    assert make_ears(FakeRecognizer(), FakeTranscriber(text="")).listen() is None


def test_missing_microphone_raises():
    with pytest.raises(MicrophoneError):
        make_ears(FakeRecognizer(listen_error=OSError("no device"))).listen()


def test_transcribe_raw_audio():
    transcriber = FakeTranscriber(text="hey neuro open downloads")
    assert make_ears(FakeRecognizer(), transcriber).transcribe(b"\x00\x00") == "hey neuro open downloads"
    assert transcriber.received == [b"\x00\x00"]


class FakeSegment:
    def __init__(self, text):
        self.text = text


class FakeWhisperModel:
    def __init__(self):
        self.calls = []

    def transcribe(self, audio, **options):
        self.calls.append((audio, options))
        return iter([FakeSegment(" Open my Downloads"), FakeSegment(" folder please. ")]), None


def test_whisper_transcriber_joins_segments_and_scales_audio():
    model = FakeWhisperModel()
    transcriber = WhisperTranscriber(model_factory=lambda: model)
    raw = np.array([16384, -16384], dtype=np.int16).tobytes()
    assert transcriber(raw) == "Open my Downloads folder please."
    audio, options = model.calls[0]
    np.testing.assert_allclose(audio, [0.5, -0.5])
    assert options["language"] == "en"
    assert options["vad_filter"] is True
    assert options["initial_prompt"] is None


def test_name_hint_only_for_the_wake_recording():
    # The hint fixes "Hey new arrow" but hurt the passkey ("more tigers singing"),
    # so only the recording that starts with "Hey Nuero" gets it.
    transcriber = FakeTranscriber()
    ears = make_ears(FakeRecognizer(), transcriber)
    ears.transcribe(b"\x00\x00")
    ears.listen()
    assert transcriber.hints == ["Hey Nuero,", None]


def test_whisper_transcriber_loads_model_once():
    loads = []

    def factory():
        loads.append(1)
        return FakeWhisperModel()

    transcriber = WhisperTranscriber(model_factory=factory)
    transcriber(b"\x00\x00")
    transcriber(b"\x00\x00")
    assert loads == [1]


def test_whisper_warm_up_really_runs_the_model():
    # Silence is dropped by the VAD filter before the model runs, so warm-up must skip VAD.
    model = FakeWhisperModel()
    WhisperTranscriber(model_factory=lambda: model).warm_up()
    audio, options = model.calls[0]
    assert len(audio) >= 16000
    assert options["vad_filter"] is False


def test_whisper_transcriber_empty_audio():
    transcriber = WhisperTranscriber(model_factory=FakeWhisperModel)
    assert transcriber(b"") == ""

import json

import pytest

from nuero.wake import detect, is_wake, strip_wake


class FakeRecognizer:
    """Each AcceptWaveform call returns a final result if the next scripted entry is text."""

    def __init__(self, results):
        self.results = list(results)
        self.current = None

    def AcceptWaveform(self, chunk):
        self.current = self.results.pop(0)
        return self.current is not None

    def Result(self):
        return json.dumps({"text": self.current})


def test_detect_returns_audio_of_the_wake_utterance():
    chunks = [b"aaaa", b"bbbb", b"cccc", b"dddd"]
    recognizer = FakeRecognizer([None, "the", None, "hey neuro"])
    assert detect(chunks, recognizer, lambda: False) == b"ccccdddd"


def test_wake_and_near_misses_are_logged(caplog):
    recognizer = FakeRecognizer(["hey [unk]", "neuro", "the", "hey neuro"])
    with caplog.at_level("INFO", logger="nuero.wake"):
        detect([b"a", b"b", b"c", b"d"], recognizer, lambda: False)
    assert "Almost heard the wake word: 'hey [unk]'" in caplog.text
    assert "Almost heard the wake word: 'neuro'" in caplog.text  # "Nuero" alone doesn't wake it
    assert "'the'" not in caplog.text  # ordinary talk isn't logged
    assert "Wake word heard" in caplog.text


def test_detect_stops_when_asked():
    recognizer = FakeRecognizer(["hey neuro"])
    assert detect([b"aaaa"], recognizer, lambda: True) is None


def test_detect_returns_none_when_audio_ends():
    recognizer = FakeRecognizer([None, "hello"])
    assert detect([b"aaaa", b"bbbb"], recognizer, lambda: False) is None


@pytest.mark.parametrize(
    "text, expected",
    [("hey neuro", True), ("[unk] hey nero", True), ("hey", False), ("", False),
     # The owner wants Nuero to wake ONLY on "Hey Nuero", never on "Nuero" alone.
     ("neuro", False), ("nero", False), ("neuro [unk]", False), ("[unk] nero", False)],
)
def test_is_wake(text, expected):
    assert is_wake(text) is expected


@pytest.mark.parametrize(
    "transcript, expected",
    [
        ("Hey Nero, open Downloads", "open Downloads"),
        ("hey neuro", ""),
        ("Hey Nuero play believer on YouTube", "play believer on YouTube"),
        ("hello", ""),
        ("open my downloads folder please", "open my downloads folder please"),
        # Real Whisper spellings of "Nuero"
        ("Hey new arrow, turn off.", "turn off."),
        ("Hey Nwiro, turn off.", "turn off."),
        # With the name hint, Whisper may drop the wake phrase entirely
        ("Open Notepad.", "Open Notepad."),
        ("Volume 30.", "Volume 30."),
        # The wake word alone, misheard
        ("Hey there.", ""),
    ],
)
def test_strip_wake(transcript, expected):
    assert strip_wake(transcript) == expected

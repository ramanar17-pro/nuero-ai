import json

import pytest

from nuero.wake import WakeGate, detect, is_wake, strip_wake

SPEAK = b"\x00\x10" * 1600  # 100 ms of someone talking
QUIET = b"\x00\x00" * 1600  # 100 ms of silence


class ScriptedRecognizer:
    """Hears whatever text is scripted for each chunk (None = nothing recognised yet)."""

    def __init__(self, heard):
        self.heard = list(heard)
        self.current = ""

    def AcceptWaveform(self, chunk):
        self.current = self.heard.pop(0) if self.heard else None
        return False

    def PartialResult(self):
        return json.dumps({"partial": self.current or ""})

    def Reset(self):
        pass


def feed_all(gate, chunks):
    return [gate.feed(c) for c in chunks]


def test_gate_stays_shut_for_random_talk():
    # Real log: people talking in the room ("I bought just one shirt") got answered.
    gate = WakeGate(ScriptedRecognizer(["i bought", "one shirt", None]))
    assert feed_all(gate, [SPEAK, SPEAK, QUIET]) == [None, None, None]


def test_gate_opens_on_hey_nuero_and_includes_the_words_said_before():
    gate = WakeGate(ScriptedRecognizer([None, "hey", "hey neuro", "hey neuro open"]))
    out = feed_all(gate, [SPEAK, SPEAK, SPEAK, SPEAK])
    assert out[:2] == [None, None]
    assert out[2] == SPEAK * 3  # the sentence so far, "Hey Nuero" included
    assert out[3] == SPEAK
    assert gate.is_open


def test_gate_closes_after_the_sentence_ends():
    gate = WakeGate(ScriptedRecognizer(["hey neuro"] + [None] * 20), close_after_s=1.0)
    feed_all(gate, [SPEAK] + [QUIET] * 10)
    assert not gate.is_open
    assert gate.feed(SPEAK) is None  # the next sentence needs "Hey Nuero" again


def test_hello_nuero_no_longer_opens_it():
    gate = WakeGate(ScriptedRecognizer(["hello neuro", "neuro"]))
    assert feed_all(gate, [SPEAK, SPEAK]) == [None, None]


def test_gate_can_open_for_an_answer_to_nuero():
    # "Shall I send it?" -> "Yes" without saying "Hey Nuero" first.
    clock = [0.0]
    gate = WakeGate(ScriptedRecognizer(["yes send it"] * 5), clock=lambda: clock[0])
    gate.open_for_reply(8.0)
    assert gate.feed(SPEAK) == SPEAK


def test_answer_window_expires():
    clock = [0.0]
    gate = WakeGate(ScriptedRecognizer([None] * 5), clock=lambda: clock[0])
    gate.open_for_reply(8.0)
    clock[0] = 9.0
    assert gate.feed(SPEAK) is None


@pytest.mark.parametrize(
    "heard, expected",
    [
        # What Whisper really wrote for the test recordings
        ("Hey New Arrow, Open Notepad.", True),
        ("Hey Nwiro, Open Notepad.", True),
        ("Hey Nuero, what is the weather?", True),
        ("hey neuro", True),
        ("Okay, Hey Nuero.", True),                   # a word before it is fine
        # Whisper can't spell "Nuero" (real test: "girl"); the small detector already heard the name,
        # so Whisper only has to confirm it was "Hey", not "Hello".
        ("Hey girl, open note.", True),
        ("Hey.", True),
        ("Hello, girl. What is the weather?", False),   # "Hello Nuero" is not the wake phrase
        ("Hello New Arrow.", False),
        ("Hey guys, welcome back.", False),
        ("I bought only one shirt from the shop today.", False),  # room chat
        ("Hey there, how are you doing?", False),     # a greeting to people
        ("", False),
    ],
)
def test_second_opinion_confirms_only_hey_nuero(heard, expected):
    from nuero.wake import confirms_hey_nuero

    assert confirms_hey_nuero(heard) is expected


def test_finished_sentence_is_handed_over_for_the_voice_check():
    gate = WakeGate(ScriptedRecognizer(["hey neuro"] + [None] * 20), close_after_s=0.5)
    feed_all(gate, [SPEAK, SPEAK] + [QUIET] * 6)
    assert gate.take_sentence() == SPEAK * 2 + QUIET * 5  # ends after 0.5 s of quiet
    assert gate.take_sentence() == b""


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
    recognizer = FakeRecognizer(["hey [unk]", "the", "neuro", "the", "hey neuro"])
    with caplog.at_level("INFO", logger="nuero.wake"):
        detect([b"a", b"b", b"c", b"d", b"e"], recognizer, lambda: False)
    assert "Almost heard the wake word: 'hey [unk]'" in caplog.text
    assert "Almost heard the wake word: 'neuro'" in caplog.text  # "Nuero" alone doesn't wake it
    assert "'the'" not in caplog.text  # ordinary talk isn't logged
    assert "Wake word heard" in caplog.text


def test_detect_stops_when_asked():
    recognizer = FakeRecognizer(["hey neuro"])
    assert detect([b"aaaa"], recognizer, lambda: True) is None


def test_detect_returns_none_when_audio_ends():
    recognizer = FakeRecognizer([None, "hey"])
    assert detect([b"aaaa", b"bbbb"], recognizer, lambda: False) is None


@pytest.mark.parametrize(
    "text, expected",
    [("hey neuro", True), ("[unk] hey nero", True), ("hey", False), ("", False),
     # The owner's rule: ONLY "Hey Nuero" - not "Hello Nuero", not "Nuero" alone.
     ("hello neuro", False), ("neuro", False), ("nero", False), ("[unk] nero", False)],
)
def test_is_wake(text, expected):
    assert is_wake(text) is expected


@pytest.mark.parametrize(
    "transcript, expected",
    [
        ("Hey Nuero, open Downloads", "open Downloads"),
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


def test_misheard_hey_nuero_goes_to_whisper():
    # Real log: the small detector mixes up "hey" and "hello", and threw the owner's call away
    # before Whisper could hear it. Whisper still refuses a real "Hello Nuero".
    recognizer = FakeRecognizer(["the", "hello neuro"])
    assert detect([b"aaaa", b"bbbb"], recognizer, lambda: False) == b"bbbb"


def test_hey_and_nuero_heard_as_two_pieces_still_count():
    # Real log: the greeting and "neuro" as separate results when the owner paused between the words.
    recognizer = FakeRecognizer(["hey", None, "neuro"])
    assert detect([b"aaaa", b"bbbb", b"cccc"], recognizer, lambda: False) == b"aaaabbbbcccc"


def test_hey_long_before_nuero_does_not_count():
    recognizer = FakeRecognizer(["hey"] + [None] * 20 + ["neuro"])
    assert detect([b"x"] * 22, recognizer, lambda: False) is None


def test_nuero_alone_still_does_not_wake():
    assert detect([b"aaaa"], FakeRecognizer(["neuro"]), lambda: False) is None


def test_while_a_video_plays_a_hey_nuero_sentence_is_checked_before_gemini_hears_it():
    checked = []
    gate = WakeGate(ScriptedRecognizer(["hey neuro"] + [None] * 30), close_after_s=0.3,
                    strict=lambda: True, confirm=lambda audio: checked.append(audio) or False)
    out = feed_all(gate, [SPEAK, SPEAK] + [QUIET] * 5)
    assert all(o is None for o in out)  # the video said it: Gemini hears nothing
    assert len(checked) == 1


def test_a_confirmed_sentence_reaches_gemini_in_one_piece():
    gate = WakeGate(ScriptedRecognizer(["hey neuro"] + [None] * 30), close_after_s=0.3,
                    strict=lambda: True, confirm=lambda audio: True)
    out = feed_all(gate, [SPEAK, SPEAK] + [QUIET] * 5)
    sent = [o for o in out if o is not None]
    assert sent == [SPEAK * 2 + QUIET * 3]  # the whole sentence, once it was confirmed
    assert gate.take_sentence() == sent[0]  # still voice-checked


def test_without_other_sound_the_gate_opens_straight_away():
    gate = WakeGate(ScriptedRecognizer(["hey neuro"] + [None] * 30), strict=lambda: False,
                    confirm=lambda audio: False)
    assert gate.feed(SPEAK) == SPEAK

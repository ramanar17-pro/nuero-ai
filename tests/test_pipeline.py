from types import SimpleNamespace

import pytest

from nuero.brain import Decision
from nuero.ears import Heard
from nuero.errors import ApiKeyError, MicrophoneError, OfflineError
from nuero.pipeline import (
    ERROR_MESSAGE, GOING_TO_SLEEP, KEY_PROBLEM, LOCKED, MIC_PROBLEM, NOT_YOU, OFFLINE_MESSAGE, WRONG,
    Pipeline, is_sleep_command,
)


class FakeWake:
    def __init__(self, error=None):
        self.calls = 0
        self.error = error

    def wait(self, should_stop):
        self.calls += 1
        if self.error:
            raise self.error
        return b"wake-audio"


class FakeEars:
    def __init__(self, transcript="hey neuro open downloads", heard=(), transcribe_error=None):
        self.transcript = transcript
        self.heard = list(heard)
        self.transcribe_error = transcribe_error

    def transcribe(self, raw):
        if self.transcribe_error:
            raise self.transcribe_error
        return self.transcript

    def listen(self):
        return self.heard.pop(0) if self.heard else None


class FakeLock:
    def __init__(self, owner=True, passkey=(), locked=False):
        self.owner = owner
        self.passkey = list(passkey)
        self.locked = locked
        self.checked = []

    def is_locked(self):
        return self.locked

    def is_owner(self, audio):
        self.checked.append(audio)
        return self.owner

    def try_passkey(self, spoken):
        return self.passkey.pop(0)


class FakeBrain:
    def __init__(self, decision=None, error=None):
        self.decision = decision or Decision("call", name="open_folder", args={"name": "downloads"})
        self.error = error
        self.texts = []

    def decide(self, text):
        self.texts.append(text)
        if self.error:
            raise self.error
        return self.decision

    def answer_question(self, question):
        return "answer"


class FakeSpeaker:
    def __init__(self):
        self.said = []
        self.offline = []

    def say(self, text):
        self.said.append(text)

    def say_offline(self, text):
        self.offline.append(text)


def build(wake=None, ears=None, lock=None, brain=None):
    parts = SimpleNamespace(
        wake=wake or FakeWake(), ears=ears or FakeEars(), lock=lock or FakeLock(),
        brain=brain or FakeBrain(), speaker=FakeSpeaker(),
        states=[], notices=[], dispatched=[], sleeps=[],
    )

    def fake_dispatch(name, args, ctx):
        parts.dispatched.append((name, args, ctx))
        return "Opening Downloads."

    pipeline = Pipeline(
        wake=parts.wake, ears=parts.ears, lock=parts.lock, brain=parts.brain, speaker=parts.speaker,
        emit=parts.states.append, notify=parts.notices.append, capture_window=lambda: 777,
        dispatch_fn=fake_dispatch, sleep=parts.sleeps.append,
    )
    return pipeline, parts


def test_command_in_wake_utterance_runs_action():
    pipeline, parts = build()
    pipeline.run_once()
    assert parts.brain.texts == ["open downloads"]
    assert parts.lock.checked == [b"wake-audio"]
    name, args, ctx = parts.dispatched[0]
    assert (name, args, ctx.target_window) == ("open_folder", {"name": "downloads"}, 777)
    assert parts.speaker.said == ["Opening Downloads."]
    assert parts.states == ["listening", "thinking", "speaking", "hide"]


def test_wake_only_then_listens_for_command():
    ears = FakeEars(transcript="hey neuro", heard=[Heard("open downloads", b"cmd-audio")])
    pipeline, parts = build(ears=ears)
    pipeline.run_once()
    assert parts.brain.texts == ["open downloads"]
    assert parts.lock.checked == [b"cmd-audio"]


def test_nothing_heard_hides_silently():
    pipeline, parts = build(ears=FakeEars(transcript="hey neuro"))
    pipeline.run_once()
    assert parts.brain.texts == []
    assert parts.speaker.said == []
    assert parts.states == ["listening", "hide"]


def test_stranger_with_correct_passkey():
    ears = FakeEars(heard=[Heard("blue tiger", b"pk")])
    pipeline, parts = build(ears=ears, lock=FakeLock(owner=False, passkey=["ok"]))
    pipeline.run_once()
    assert parts.speaker.said == [NOT_YOU, "Opening Downloads."]
    assert parts.brain.texts == ["open downloads"]


def test_stranger_with_wrong_passkey():
    ears = FakeEars(heard=[Heard("red tiger", b"pk")])
    pipeline, parts = build(ears=ears, lock=FakeLock(owner=False, passkey=["wrong"]))
    pipeline.run_once()
    assert parts.speaker.said == [NOT_YOU, WRONG]
    assert parts.brain.texts == []


def test_stranger_gets_locked_out():
    ears = FakeEars(heard=[Heard("red tiger", b"pk")])
    pipeline, parts = build(ears=ears, lock=FakeLock(owner=False, passkey=["locked"]))
    pipeline.run_once()
    assert parts.speaker.said == [NOT_YOU, LOCKED]


def test_offline_speaks_offline_message():
    pipeline, parts = build(ears=FakeEars(transcribe_error=OfflineError("down")))
    pipeline.run_once()
    assert parts.speaker.offline == [OFFLINE_MESSAGE]
    assert parts.states == ["listening", "offline", "hide"]


def test_bad_api_key_notifies():
    pipeline, parts = build(brain=FakeBrain(error=ApiKeyError("bad key")))
    pipeline.run_once()
    assert parts.notices == [KEY_PROBLEM]
    assert parts.states[-1] == "hide"


def test_unexpected_error_is_spoken():
    pipeline, parts = build(brain=FakeBrain(error=RuntimeError("boom")))
    pipeline.run_once()
    assert parts.speaker.said == [ERROR_MESSAGE]


def test_plain_reply_is_spoken():
    pipeline, parts = build(brain=FakeBrain(decision=Decision("reply", "Hello!")))
    pipeline.run_once()
    assert parts.dispatched == []
    assert parts.speaker.said == ["Hello!"]


def test_go_to_sleep_hides_the_orb_without_asking_gemini():
    pipeline, parts = build(ears=FakeEars(transcript="Hey Nuero, go to sleep."))
    pipeline.run_once()
    assert parts.brain.texts == []
    assert parts.speaker.said == [GOING_TO_SLEEP]
    assert parts.states[-1] == "sleep"
    assert "hide" not in parts.states


@pytest.mark.parametrize(
    "text, expected",
    [
        ("go to sleep", True),
        ("Bye Nuero!", True),
        ("goodbye", True),
        ("Okay, sleep now.", True),
        ("write an email to my teacher saying goodbye for the holidays", False),
        ("play sleep music on YouTube", False),
        ("open notepad", False),
    ],
)
def test_is_sleep_command(text, expected):
    assert is_sleep_command(text) is expected


def test_paused_does_not_listen():
    pipeline, parts = build()
    pipeline.paused = True
    pipeline.run_once()
    assert parts.wake.calls == 0
    assert parts.sleeps == [0.5]


def test_locked_does_not_listen():
    pipeline, parts = build(lock=FakeLock(locked=True))
    pipeline.run_once()
    assert parts.wake.calls == 0


def test_missing_microphone_notifies_and_waits():
    pipeline, parts = build(wake=FakeWake(error=MicrophoneError("no mic")))

    def stop_after_sleep(seconds):
        parts.sleeps.append(seconds)
        pipeline.stop()

    pipeline._sleep = stop_after_sleep
    pipeline.run_forever()
    assert parts.notices == [MIC_PROBLEM]
    assert parts.sleeps == [30]

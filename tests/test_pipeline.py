from types import SimpleNamespace

import pytest

from nuero.brain import Decision
from nuero.ears import Heard
from nuero.errors import ApiKeyError, MicrophoneError, OfflineError
from nuero.pipeline import (
    ERROR_MESSAGE, KEY_PROBLEM, LOCKED, MIC_PROBLEM, NOT_YOU, OFFLINE_MESSAGE, TURNING_OFF, WRONG,
    Pipeline, is_turn_off_command,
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

    def start_session(self, audio):
        self.sessions = getattr(self, "sessions", []) + [audio]

    def end_session(self):
        self.ended = getattr(self, "ended", 0) + 1

    def same_speaker(self, audio):
        return True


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


class FakeLive:
    def __init__(self, outcome="idle", passkey_ok=False):
        self.outcome = outcome
        self.passkey_ok = passkey_ok  # result when Live asks for the passkey
        self.started_with = []
        self.verifiers = []
        self.run_action = None
        self.verified = True

    def factory(self, run_action):
        self.run_action = run_action
        return self

    def run(self, first_audio, verify=None, start_verified=None, speaker_check=None, adopt_voice=None,
            typed_check=None):
        self.typed_checks = getattr(self, "typed_checks", []) + [typed_check]
        self.started_with.append(first_audio)
        self.adopters = getattr(self, "adopters", []) + [adopt_voice]
        self.verifiers.append(verify)
        self.starts_verified = getattr(self, "starts_verified", []) + [start_verified]
        self.speaker_checks = getattr(self, "speaker_checks", []) + [speaker_check]
        self.verified = bool(start_verified) or self.passkey_ok
        return self.outcome


def build(wake=None, ears=None, lock=None, brain=None, route_fn=lambda text: None, clock=None, live=None):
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
        dispatch_fn=fake_dispatch, sleep=parts.sleeps.append, route_fn=route_fn,
        live_factory=live.factory if live else None,
        **({"clock": clock} if clock else {}),
    )
    return pipeline, parts


class RecordingEars(FakeEars):
    def __init__(self, **kwargs):
        super().__init__(**kwargs)
        self.transcribed = 0

    def transcribe(self, raw):
        self.transcribed += 1
        return super().transcribe(raw)


def test_live_conversation_handles_the_talk():
    live = FakeLive("idle")
    ears = RecordingEars()
    pipeline, parts = build(ears=ears, live=live)
    pipeline.run_once()
    assert live.started_with == [b"wake-audio"]
    assert ears.transcribed == 0  # no Whisper step
    assert parts.brain.texts == []
    assert parts.states[0] == "listening"
    assert parts.states[-1] == "doze"  # orb stays on screen, dimmed


def test_quiet_conversation_end_dims_the_orb():
    # The orb stays on screen, but dimmed: Nuero is no longer listening without "Hey Nuero".
    pipeline, parts = build(live=FakeLive("idle"))
    pipeline.run_once()
    assert parts.states[-1] == "doze"


def test_live_turn_off_hides_the_orb_and_ends_the_session():
    lock = FakeLock(owner=True)
    pipeline, parts = build(lock=lock, live=FakeLive("turn_off"), clock=Clock())
    pipeline.run_once()
    pipeline.run_once()
    assert parts.states[-1] == "sleep"
    assert len(lock.checked) == 2  # voice checked again after "turn off"


def test_false_wake_is_ignored_without_showing_the_orb():
    # Real log: the orb popped up at 22:23:55 although nobody said "Hey Nuero" (voice 0.55).
    live = FakeLive()
    pipeline, parts = build(live=live)
    pipeline._confirm_wake = lambda audio: False
    pipeline.run_once()
    assert parts.states == []  # the orb never appears
    assert live.started_with == []


def test_confirmed_wake_goes_ahead():
    live = FakeLive()
    pipeline, parts = build(live=live)
    pipeline._confirm_wake = lambda audio: True
    pipeline.run_once()
    assert live.started_with == [b"wake-audio"]


def test_every_hey_nuero_is_voice_checked_even_within_a_session():
    # Real log: "Voice check skipped: session active" - a second wake within 10 minutes was never checked.
    class Lock(FakeLock):
        def same_speaker(self, audio):
            self.compared = getattr(self, "compared", 0) + 1
            return False  # a different voice says "Hey Nuero" the second time

    lock = Lock(owner=True)
    live = FakeLive()
    pipeline, parts = build(lock=lock, live=live, clock=Clock())
    pipeline.run_once()
    pipeline.run_once()
    assert lock.compared == 1
    assert live.starts_verified == [True, False]  # second time: not trusted, passkey needed


def test_mid_conversation_is_always_checked_against_the_owner():
    # Owner's choice B (1 Nov): no "voice that started the conversation"; only the owner keeps it going.
    lock = FakeLock(owner=True)
    live = FakeLive()
    pipeline, parts = build_typed(lock, [], live=live)  # the real setup: passkey typed in the bar
    pipeline.run_once()
    assert not hasattr(lock, "sessions")
    assert live.speaker_checks[0] == lock.same_speaker  # with no conversation voice, that's the owner check
    assert live.adopters[0] is None


def test_turn_off_and_intruder_forget_the_conversation_voice():
    for outcome in ("turn_off", "intruder"):
        lock = FakeLock(owner=True)
        pipeline, parts = build(lock=lock, live=FakeLive(outcome))
        pipeline.run_once()
        assert lock.ended == 1, outcome


def test_intruder_turns_nuero_off_and_next_start_checks_the_voice_again():
    lock = FakeLock(owner=True)
    pipeline, parts = build(lock=lock, live=FakeLive("intruder"), clock=Clock())
    pipeline.run_once()
    assert parts.states[-1] == "sleep"  # orb hidden
    pipeline.run_once()
    assert len(lock.checked) == 2  # session ended: the voice is checked again at the next "Hey Nuero"


def test_live_unavailable_falls_back_to_the_old_path():
    pipeline, parts = build(live=FakeLive("unavailable"))
    pipeline.run_once()
    assert parts.brain.texts == ["open downloads"]
    assert parts.speaker.said == ["Opening Downloads."]


def test_owner_voice_starts_live_without_passkey():
    live = FakeLive()
    pipeline, parts = build(live=live)
    pipeline.run_once()
    assert live.starts_verified == [True]
    # ...but Live can still ask for the passkey if another voice speaks later
    assert live.verifiers[0] is not None and live.speaker_checks[0] is not None


def test_unknown_voice_gets_passkey_from_live_not_the_old_voice():
    lock = FakeLock(owner=False, passkey=["ok"])
    live = FakeLive(passkey_ok=True)
    pipeline, parts = build(lock=lock, live=live, clock=Clock())
    pipeline.run_once()
    assert parts.speaker.said == []  # the old voice says nothing
    assert live.starts_verified == [False]
    assert live.verifiers[0]("blue tigers singing") == "ok"
    pipeline.run_once()
    assert live.starts_verified[1] is True  # session started: no passkey at the start next time


def test_wrong_passkey_in_live_does_not_start_a_session():
    lock = FakeLock(owner=False)
    live = FakeLive(passkey_ok=False)
    pipeline, parts = build(lock=lock, live=live, clock=Clock())
    pipeline.run_once()
    pipeline.run_once()
    assert live.starts_verified == [False, False]
    assert parts.speaker.said == []


def test_live_actions_use_the_saved_window():
    live = FakeLive()
    pipeline, parts = build(live=live)
    pipeline.run_once()
    assert live.run_action("open_folder", {"name": "Downloads"}) == "Opening Downloads."
    name, args, ctx = parts.dispatched[0]
    assert (name, args, ctx.target_window) == ("open_folder", {"name": "Downloads"}, 777)


def test_simple_command_skips_gemini():
    decision = Decision("call", name="open_folder", args={"name": "downloads"})
    pipeline, parts = build(route_fn=lambda text: decision)
    pipeline.run_once()
    assert parts.brain.texts == []
    assert parts.dispatched[0][:2] == ("open_folder", {"name": "downloads"})
    assert parts.speaker.said == ["Opening Downloads."]


def test_what_nuero_heard_is_logged(caplog):
    pipeline, parts = build()
    with caplog.at_level("INFO", logger="nuero.pipeline"):
        pipeline.run_once()
    assert "Heard: 'open downloads'" in caplog.text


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


def test_turn_off_hides_the_orb_without_asking_gemini():
    pipeline, parts = build(ears=FakeEars(transcript="Hey Nuero, turn off."))
    pipeline.run_once()
    assert parts.brain.texts == []
    assert parts.speaker.said == [TURNING_OFF]
    assert parts.states[-1] == "sleep"
    assert "hide" not in parts.states


def test_turn_off_works_when_whisper_misspells_the_wake_word():
    # Real Whisper output: "Nuero" heard as "new arrow", so the wake phrase is not stripped.
    pipeline, parts = build(ears=FakeEars(transcript="Hey new arrow, turn off."))
    pipeline.run_once()
    assert parts.brain.texts == []
    assert parts.states[-1] == "sleep"


@pytest.mark.parametrize(
    "text, expected",
    [
        ("turn off", True),
        ("Turn off.", True),
        ("Hey new arrow, turn off.", True),
        ("Nuero turn off", True),
        ("turn off the volume", False),
        ("turn off wifi", False),
        ("open notepad", False),
        ("write an email saying I will turn up late and then turn off my phone after class", False),
    ],
)
def test_is_turn_off_command(text, expected):
    assert is_turn_off_command(text) is expected


class Clock:
    def __init__(self):
        self.t = 1000.0

    def __call__(self):
        return self.t


def test_voice_is_checked_once_per_session():
    lock = FakeLock(owner=False, passkey=["ok"])
    ears = FakeEars(heard=[Heard("blue tigers singing", b"pk")])
    pipeline, parts = build(ears=ears, lock=lock, clock=Clock())
    pipeline.run_once()
    pipeline.run_once()  # FakeLock has no passkey answers left: asking again would fail
    assert len(lock.checked) == 1
    assert parts.speaker.said == [NOT_YOU, "Opening Downloads.", "Opening Downloads."]


def test_turn_off_ends_the_session():
    lock = FakeLock(owner=True)
    ears = FakeEars()
    pipeline, parts = build(ears=ears, lock=lock, clock=Clock())
    pipeline.run_once()
    ears.transcript = "Hey Nuero, turn off."
    pipeline.run_once()
    ears.transcript = "hey neuro open downloads"
    pipeline.run_once()
    assert len(lock.checked) == 2  # first command, and again after "turn off"


def test_session_expires_after_ten_idle_minutes():
    lock = FakeLock(owner=True)
    clock = Clock()
    pipeline, parts = build(lock=lock, clock=clock)
    pipeline.run_once()
    clock.t += 9 * 60
    pipeline.run_once()
    assert len(lock.checked) == 1
    clock.t += 10 * 60 + 1
    pipeline.run_once()
    assert len(lock.checked) == 2


def test_wrong_passkey_does_not_start_a_session():
    lock = FakeLock(owner=False, passkey=["wrong", "ok"])
    ears = FakeEars(heard=[Heard("red tiger", b"pk"), Heard("blue tigers singing", b"pk")])
    pipeline, parts = build(ears=ears, lock=lock, clock=Clock())
    pipeline.run_once()
    pipeline.run_once()
    assert parts.speaker.said == [NOT_YOU, WRONG, NOT_YOU, "Opening Downloads."]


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


def test_pipeline_is_busy_only_during_a_conversation_and_remembers_the_orb():
    seen = []

    class WatchingLive(FakeLive):
        def run(self, *args, **kwargs):
            seen.append(pipeline.busy)
            return super().run(*args, **kwargs)

    pipeline, parts = build(live=WatchingLive("idle"))
    assert not pipeline.busy and pipeline.rest_state == "sleep"
    pipeline.run_once()
    assert seen == [True]
    assert not pipeline.busy
    assert pipeline.rest_state == "doze"  # a reminder puts the orb back like this afterwards


def build_typed(lock, typed, live=None, clock=None):
    """A pipeline whose passkey is typed in the box near the orb."""
    pipeline, parts = build(lock=lock, live=live or FakeLive(), clock=clock)
    parts.lines, parts.typed = [], list(typed)
    pipeline._say_line = lambda text: parts.lines.append(text)
    pipeline._ask_passkey = lambda: parts.typed.pop(0) if parts.typed else None
    return pipeline, parts


def test_unknown_voice_is_asked_to_type_the_passkey():
    from nuero.pipeline import WRITE_PASSKEY

    lock = FakeLock(owner=False, passkey=["ok"])
    live = FakeLive()
    pipeline, parts = build_typed(lock, ["blue tigers singing"], live=live)
    pipeline.run_once()
    assert parts.lines == [WRITE_PASSKEY]  # "Write the passkey below."
    assert live.starts_verified == [True]  # right passkey: the conversation goes ahead
    assert not hasattr(lock, "sessions")  # the passkey allows this one request, not the voice


def test_wrong_typed_passkey_can_be_tried_again():
    from nuero.pipeline import TRY_AGAIN, WRITE_PASSKEY

    lock = FakeLock(owner=False, passkey=["wrong", "ok"])
    live = FakeLive()
    pipeline, parts = build_typed(lock, ["nope", "blue tigers singing"], live=live)
    pipeline.run_once()
    assert parts.lines == [WRITE_PASSKEY, TRY_AGAIN]
    assert live.starts_verified == [True]


def test_typed_passkey_lockout_turns_nuero_off():
    from nuero.pipeline import LOCKED_TYPED

    lock = FakeLock(owner=False, passkey=["wrong", "wrong", "locked"])
    live = FakeLive()
    pipeline, parts = build_typed(lock, ["a", "b", "c"], live=live)
    pipeline.run_once()
    assert parts.lines[-1] == LOCKED_TYPED
    assert live.started_with == []  # no conversation
    assert parts.states[-1] == "sleep"


def test_closing_the_passkey_box_turns_nuero_off():
    lock = FakeLock(owner=False)
    live = FakeLive()
    pipeline, parts = build_typed(lock, [], live=live)  # Esc / nothing typed in time
    pipeline.run_once()
    assert live.started_with == []
    assert parts.states[-1] == "sleep"


def test_owner_is_never_asked_to_type():
    live = FakeLive()
    pipeline, parts = build_typed(FakeLock(owner=True), [], live=live)
    pipeline.run_once()
    assert parts.lines == [] and live.starts_verified == [True]


def test_other_voice_mid_conversation_gets_oops_not_the_passkey():
    # The owner's rule (29 Oct): passkey only at the start; mid-conversation another voice hears
    # "Oops, this is not Ramanar" and Nuero turns off.
    lock = FakeLock(owner=True)
    live = FakeLive()
    pipeline, parts = build_typed(lock, [], live=live)
    pipeline.run_once()
    assert live.verifiers == [None]  # Gemini never asks for the passkey out loud
    assert live.typed_checks == [None]  # so Live says "Oops" and turns off
    assert parts.lines == []


def test_backup_path_also_types_the_passkey():
    from nuero.pipeline import WRITE_PASSKEY

    lock = FakeLock(owner=False, passkey=["ok"])
    pipeline, parts = build_typed(lock, ["blue tigers singing"], live=FakeLive("unavailable"))
    pipeline.run_once()
    assert parts.lines.count(WRITE_PASSKEY) == 1  # asked once, at the start; not out loud again
    assert parts.brain.texts == ["open downloads"]

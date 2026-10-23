from pathlib import Path

from nuero.voice import Speaker


def make_speaker(events, synth=None):
    def default_synth(text, voice, path):
        events.append(("synth", text, voice))
        Path(path).write_bytes(b"mp3")

    def play(path):
        events.append(("play", Path(path).read_bytes()))

    return Speaker(
        "en-US-AriaNeural",
        synth=synth or default_synth,
        play=play,
        fallback=lambda text: events.append(("fallback", text)),
    )


def test_say_synthesizes_then_plays():
    events = []
    make_speaker(events).say("Hello")
    assert events == [("synth", "Hello", "en-US-AriaNeural"), ("play", b"mp3")]


def test_say_falls_back_when_edge_fails():
    events = []

    def broken(text, voice, path):
        raise OSError("no internet")

    make_speaker(events, synth=broken).say("Hello")
    assert events == [("fallback", "Hello")]


def test_temp_file_is_removed():
    paths = []

    def synth(text, voice, path):
        paths.append(path)
        Path(path).write_bytes(b"mp3")

    make_speaker([], synth=synth).say("Hello")
    assert not Path(paths[0]).exists()


def test_empty_text_says_nothing():
    events = []
    make_speaker(events).say("")
    assert events == []


def test_warm_up_synthesizes_without_playing():
    events = []
    make_speaker(events).warm_up()
    assert [e[0] for e in events] == ["synth"]


def test_warm_up_ignores_errors():
    def broken(text, voice, path):
        raise OSError("no internet")

    make_speaker([], synth=broken).warm_up()  # must not raise


def test_windows_backup_voice_is_male():
    from types import SimpleNamespace

    from nuero.voice import pick_male_voice

    voices = [SimpleNamespace(id="zira", name="Microsoft Zira Desktop"),
              SimpleNamespace(id="david", name="Microsoft David Desktop")]
    assert pick_male_voice(voices) == "david"
    assert pick_male_voice([SimpleNamespace(id="x", name="Other")]) is None


def test_say_offline_uses_fallback():
    events = []
    make_speaker(events).say_offline("I'm offline right now.")
    assert events == [("fallback", "I'm offline right now.")]

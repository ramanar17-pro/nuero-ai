import logging

import main


def test_installer_command_uses_console_python(tmp_path):
    (tmp_path / "python.exe").write_text("")
    (tmp_path / "pythonw.exe").write_text("")
    command = main.installer_command("--voice", executable=str(tmp_path / "pythonw.exe"))
    assert command == [str(tmp_path / "python.exe"), str(main.ROOT / "install.py"), "--voice"]


def test_installer_command_falls_back_to_current_python(tmp_path):
    (tmp_path / "pythonw.exe").write_text("")
    command = main.installer_command("--passkey", executable=str(tmp_path / "pythonw.exe"))
    assert command[0] == str(tmp_path / "pythonw.exe")


def test_warm_up_warms_every_slow_part():
    calls = []

    class Part:
        def __init__(self, name):
            self.name = name

        def warm_up(self):
            calls.append(self.name)

    main.warm_up(Part("ears"), Part("lock"), Part("speaker"))
    assert calls == ["ears", "lock", "speaker"]


def test_live_factory_builds_conversations_from_settings():
    from nuero.config import Settings
    from nuero.live import LiveConversation

    settings = Settings(live_model="live-x", live_voice="Kore", conversation_idle_s=45)
    factory = main.make_live_factory(settings, client="CLIENT", player="PLAYER", emit=print)
    convo = factory(lambda name, args: "ok")
    assert isinstance(convo, LiveConversation)
    assert (convo._model, convo._voice, convo._idle_seconds) == ("live-x", "Kore", 45)
    assert (convo._client, convo._player) == ("CLIENT", "PLAYER")


def test_intruder_clip_is_recorded_once_then_loaded(tmp_path):
    calls = []

    def record():
        calls.append(1)
        return b"OOPS"

    path = tmp_path / "cache" / "oops.pcm"
    assert main.load_or_record(path, record) == b"OOPS"
    assert main.load_or_record(path, record) == b"OOPS"
    assert calls == [1]


def test_intruder_clip_failure_is_not_fatal(tmp_path):
    def record():
        raise OSError("offline")

    assert main.load_or_record(tmp_path / "oops.pcm", record) is None


def test_intruder_sentence_uses_owner_name():
    from nuero.config import Settings

    assert main.intruder_sentence(Settings(owner_name="Ramanar")) == "Oops, this is not Ramanar."


def test_live_factory_passes_the_intruder_clip():
    from nuero.config import Settings

    clips = {}
    factory = main.make_live_factory(Settings(), client=None, player=None, emit=print, clips=clips)
    clips["intruder"] = b"OOPS"  # recorded in the background after startup
    assert factory(lambda n, a: "ok")._intruder_audio == b"OOPS"


def test_live_factory_shares_one_echo_canceller():
    from nuero.config import Settings

    factory = main.make_live_factory(Settings(), client=None, player=None, emit=print, echo="ECHO")
    assert factory(lambda n, a: "ok")._echo == "ECHO"
    assert factory(lambda n, a: "ok")._echo == "ECHO"  # stays tuned to the room between conversations


def test_live_factory_feeds_the_orb_voice_meter():
    from nuero.config import Settings

    factory = main.make_live_factory(Settings(), client=None, player=None, emit=print, loudness="METER")
    assert factory(lambda n, a: "ok")._loudness == "METER"


def test_talking_over_nuero_is_off_by_default():
    # Real test on the laptop speaker: ~65% of Nuero's voice survived echo cancelling, so with nobody
    # talking it "heard" interruptions, cut its own sentences and transcribed itself.
    from nuero.config import Settings

    assert Settings().interrupt_while_speaking is False
    assert main.echo_for(Settings()) is None


def test_talking_over_nuero_can_be_switched_on_later():
    from nuero.config import Settings

    assert main.echo_for(Settings(interrupt_while_speaking=True), make=lambda: "ECHO") == "ECHO"


def test_live_factory_uses_the_hey_nuero_gate():
    from nuero.config import Settings

    make_gate = object()
    factory = main.make_live_factory(Settings(), client=None, player=None, emit=print, gate_factory=make_gate)
    assert factory(lambda n, a: "ok")._gate_factory is make_gate


def test_no_live_model_means_classic_path():
    from nuero.config import Settings

    assert main.make_live_factory(Settings(live_model=""), client=None, player=None, emit=print) is None


def test_only_one_nuero_can_run(tmp_path):
    lock_path = tmp_path / "nuero.lock"
    first = main.acquire_single_instance(lock_path)
    assert first is not None
    assert main.acquire_single_instance(lock_path) is None
    first.unlock()
    assert main.acquire_single_instance(lock_path) is not None


def test_allow_ctrl_c_restores_default_interrupt():
    import signal

    previous = signal.getsignal(signal.SIGINT)
    try:
        main.allow_ctrl_c()
        assert signal.getsignal(signal.SIGINT) is signal.SIG_DFL
    finally:
        signal.signal(signal.SIGINT, previous)


def test_setup_logging_writes_to_file(tmp_path):
    log_file = tmp_path / "nuero.log"
    main.setup_logging(log_file)
    logging.getLogger("nuero.test").warning("hello log")
    for handler in logging.getLogger().handlers:
        handler.flush()
    assert "hello log" in log_file.read_text(encoding="utf-8")


class FakeReminderPipeline:
    def __init__(self, busy=False, rest_state="sleep"):
        self.busy = busy
        self.rest_state = rest_state


def test_reminder_is_said_with_the_orb_then_the_orb_goes_back():
    states, notices, spoken = [], [], []
    announce = main.make_announcer(FakeReminderPipeline(rest_state="doze"), states.append, notices.append,
                                   spoken.append)
    assert announce("Sir, it's 7:00 AM. Reminder: write the test.") is True
    assert spoken == ["Sir, it's 7:00 AM. Reminder: write the test."]
    assert notices == spoken
    assert states == ["speaking", "doze"]


def test_reminder_waits_while_nuero_is_talking_with_the_owner():
    spoken = []
    announce = main.make_announcer(FakeReminderPipeline(busy=True), lambda s: None, lambda n: None, spoken.append)
    assert announce("Sir, reminder.") is False
    assert spoken == []


def test_reminder_voice_failure_still_counts_as_said():
    states = []

    def broken(text):
        raise RuntimeError("no speakers")

    announce = main.make_announcer(FakeReminderPipeline(), states.append, lambda n: None, broken)
    assert announce("Sir, reminder.") is True  # the tray notice already showed it
    assert states == ["speaking", "sleep"]


def test_speak_in_live_voice_falls_back_to_backup_voice():
    played, backup = [], []

    class Player:
        def play(self, data):
            played.append(data)

        def is_busy(self):
            return False

    speak = main.make_speaker(lambda text: b"pcm:" + text.encode(), Player(), backup.append, sleep=lambda s: None)
    speak("hi")
    assert played == [b"pcm:hi"] and backup == []

    def no_live(text):
        raise RuntimeError("offline")

    main.make_speaker(no_live, Player(), backup.append, sleep=lambda s: None)("hello")
    assert backup == ["hello"]


def test_nuero_folder_lives_in_documents(tmp_path, monkeypatch):
    monkeypatch.setattr(main.files, "known_folder", lambda name: tmp_path / name)
    assert main.nuero_folder() == tmp_path / "documents" / "Nuero's folder"


def test_wake_check_logs_what_whisper_heard_when_it_says_no(caplog):
    confirm = main.make_wake_check(lambda audio: "Hello Nwiro, open notepad and type a very long letter")
    with caplog.at_level("INFO", logger="nuero"):
        assert confirm(b"audio") is False
    assert "Whisper heard: 'Hello Nwiro, open notepad'" in caplog.text  # only the start, never a whole sentence
    assert main.make_wake_check(lambda audio: "Hey Nuero.")(b"audio") is True


def test_owners_voice_wakes_nuero_even_when_whisper_mishears_the_name():
    # Real log 10:30-10:32: the owner said "Hey Nuero" 5 times; Whisper wrote "and you know" each time.
    heard = []
    confirm = main.make_wake_check(lambda audio: heard.append(audio) or "and you know", is_owner=lambda audio: True)
    assert confirm(b"audio") is True
    assert heard == []  # Whisper isn't even needed


def test_unknown_voice_still_needs_whisper_to_hear_hey():
    confirm = main.make_wake_check(lambda audio: "and you know", is_owner=lambda audio: False)
    assert confirm(b"audio") is False
    confirm = main.make_wake_check(lambda audio: "Hey Nuero.", is_owner=lambda audio: False)
    assert confirm(b"audio") is True  # a stranger can wake it, and is then asked for the passkey


def test_passkey_sentences_are_said_in_nuero_s_own_voice(monkeypatch, tmp_path):
    from nuero.config import Settings
    from nuero.pipeline import LOCKED_TYPED, TRY_AGAIN, WRITE_PASSKEY

    monkeypatch.setattr(main, "VOICE_CACHE", tmp_path)
    recorded = []

    async def fake_record(client, model, voice, text):
        recorded.append(text)
        return b"pcm:" + text.encode()

    monkeypatch.setattr("nuero.live.record_sentence", fake_record)
    clips = {}
    main.prepare_clips(Settings(owner_name="Ramanar"), None, clips)
    for line in (WRITE_PASSKEY, TRY_AGAIN, LOCKED_TYPED):
        assert clips[line] == b"pcm:" + line.encode()
    assert clips["intruder"] == b"pcm:Oops, this is not Ramanar."


def test_while_a_video_plays_the_owner_s_voice_alone_does_not_wake_nuero():
    # Real log 27 Oct 17:33: video voices scored 0.72 (like the owner), so Whisper must hear "Hey".
    confirm = main.make_wake_check(lambda audio: "Qual e o primeiro", is_owner=lambda audio: True,
                                   sound_playing=lambda: True)
    assert confirm(b"audio") is False
    confirm = main.make_wake_check(lambda audio: "Hey Nuero, pause it", is_owner=lambda audio: True,
                                   sound_playing=lambda: True)
    assert confirm(b"audio") is True

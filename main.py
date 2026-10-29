"""Start Nuero. Use `pythonw main.py` to run without a console window."""
import asyncio
import hashlib
import logging
import signal
import subprocess
import sys
import threading
import time
from logging.handlers import RotatingFileHandler
from pathlib import Path

from PySide6.QtCore import QLockFile, QObject, Signal
from PySide6.QtWidgets import QApplication

from nuero.actions import files
from nuero.config import ROOT, load_api_key, load_settings
from nuero.memory import FOLDER_NAME

LOGO = ROOT / "assets" / "nuero_logo.png"
VOSK_DIR = ROOT / "assets" / "models" / "vosk-small"
LOCK_FILE = ROOT / "nuero.lock"
VOICE_CACHE = ROOT / "assets" / "voice_cache"
SPEAKER_DIR = ROOT / "assets" / "models" / "speaker"
SETUP_NEEDED = "Nuero isn't set up yet — run install.py"


class Bridge(QObject):
    """Carries messages from the pipeline thread to the Qt thread."""

    state = Signal(str)
    notice = Signal(str)


def setup_logging(path: Path = ROOT / "nuero.log") -> None:
    handler = RotatingFileHandler(path, maxBytes=1_000_000, backupCount=3, encoding="utf-8")
    handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(name)s: %(message)s"))
    root = logging.getLogger()
    root.handlers = [handler]
    root.setLevel(logging.INFO)


def acquire_single_instance(path: Path = LOCK_FILE) -> QLockFile | None:
    """Return a held lock, or None if another Nuero is already running.

    Two copies would both hear "Hey Nuero" and both answer (two voices).
    A lock left by a crashed Nuero is cleared automatically because its process is gone.
    """
    lock = QLockFile(str(path))
    lock.setStaleLockTime(0)
    return lock if lock.tryLock(0) else None


def allow_ctrl_c() -> None:
    """Qt's event loop swallows Ctrl+C; restore the default so it quits Nuero."""
    signal.signal(signal.SIGINT, signal.SIG_DFL)


def installer_command(flag: str, executable: str = sys.executable) -> list[str]:
    python = Path(executable).with_name("python.exe")
    if not python.exists():
        python = Path(executable)
    return [str(python), str(ROOT / "install.py"), flag]


def open_installer(flag: str) -> None:
    subprocess.Popen(installer_command(flag), cwd=ROOT, creationflags=subprocess.CREATE_NEW_CONSOLE)


def warm_up(ears, lock, speaker) -> None:
    """Load Whisper, the voice check and the voice service at startup, not on the first command (~8 s)."""
    start = time.monotonic()
    ears.warm_up()
    lock.warm_up()
    speaker.warm_up()
    logging.getLogger("nuero").info("Warm-up done in %.1fs", time.monotonic() - start)


def intruder_sentence(settings) -> str:
    return f"Oops, this is not {settings.owner_name}."


def load_or_record(path: Path, record) -> bytes | None:
    """A clip in Nuero's own voice: recorded from Live once, then loaded from disk."""
    if path.exists():
        return path.read_bytes()
    try:
        audio = record()
    except Exception:
        logging.getLogger("nuero").warning("Couldn't record %s", path.name, exc_info=True)
        return None
    if audio:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(audio)
    return audio or None


def prepare_clips(settings, client, clips: dict) -> None:
    """Nuero's fixed sentences, in its own Live voice: recorded once, then loaded from disk."""
    from nuero import live
    from nuero.pipeline import LOCKED_TYPED, TRY_AGAIN, WRITE_PASSKEY

    sentences = {"intruder": intruder_sentence(settings), WRITE_PASSKEY: WRITE_PASSKEY,
                 TRY_AGAIN: TRY_AGAIN, LOCKED_TYPED: LOCKED_TYPED}
    for name, text in sentences.items():
        key = hashlib.sha1(f"{settings.live_voice}|{text}".encode()).hexdigest()[:10]
        prefix = "intruder" if name == "intruder" else "line"
        clips[name] = load_or_record(
            VOICE_CACHE / f"{prefix}_{key}.pcm",
            lambda text=text: asyncio.run(live.record_sentence(client, settings.live_model, settings.live_voice, text)),
        )


def echo_for(settings, make=None):
    """Echo cancelling only when listening-while-talking is switched on (see Settings)."""
    if not settings.interrupt_while_speaking:
        return None
    try:
        if make is None:
            from nuero.echo import EchoCanceller as make
        return make()
    except Exception:
        logging.getLogger("nuero").warning("Echo cancelling unavailable", exc_info=True)
        return None


def make_live_factory(settings, client, player, emit, clips=None, echo=None, loudness=None, gate_factory=None):
    """Returns run_action -> LiveConversation, or None when no live model is configured."""
    if not settings.live_model:
        return None
    from nuero.audio_io import Microphone
    from nuero.live import LiveConversation

    clips = {} if clips is None else clips

    def factory(run_action):
        return LiveConversation(
            client=client, model=settings.live_model, mic_factory=Microphone, player=player,
            run_action=run_action, emit=emit, idle_seconds=settings.conversation_idle_s,
            voice=settings.live_voice, owner_name=settings.owner_name, intruder_audio=clips.get("intruder"),
            echo_canceller=echo, loudness=loudness, gate_factory=gate_factory,
        )

    return factory


def nuero_folder() -> Path:
    """Nuero's folder, in the owner's Documents."""
    documents = files.known_folder("documents") or Path.home() / "Documents"
    return documents / FOLDER_NAME


def make_speaker(record, player, backup, sleep=time.sleep):
    """Says one sentence in Nuero's Live voice; the backup male voice if Live can't record it."""
    def speak(text: str) -> None:
        try:
            audio = record(text)
        except Exception:
            logging.getLogger("nuero").warning("Live voice unavailable for a reminder", exc_info=True)
            audio = None
        if not audio:
            backup(text)
            return
        player.play(audio)
        sleep(0.2)
        while player.is_busy():
            sleep(0.1)

    return speak


def make_announcer(pipeline, emit, notify, speak):
    """A reminder pops the orb up and is said out loud, unless Nuero is in a conversation (then it waits)."""
    def announce(text: str) -> bool:
        if pipeline.busy:
            return False
        notify(text)
        emit("speaking")
        try:
            speak(text)
        except Exception:
            logging.getLogger("nuero").exception("Couldn't say a reminder")
        finally:
            emit(pipeline.rest_state)
        return True

    return announce


def start_memory(settings, client, player, speaker, pipeline, bridge) -> None:
    from nuero.actions import registry
    from nuero.live import record_sentence
    from nuero.memory import Memory
    from nuero.reminders import ReminderClock

    memory = Memory(nuero_folder())
    registry.use_memory(memory)
    record = lambda text: asyncio.run(record_sentence(client, settings.live_model, settings.live_voice, text))
    speak = make_speaker(record if settings.live_model else (lambda text: None), player, speaker.say)
    clock = ReminderClock(memory, make_announcer(pipeline, bridge.state.emit, bridge.notice.emit, speak),
                          settings.owner_name)
    threading.Thread(target=clock.run_forever, name="nuero-reminders", daemon=True).start()


def make_wake_check(transcribe, sound_playing=lambda: False):
    """Second opinion on a possible "Hey Nuero"; logs the first few words when it says no.

    With nothing else playing, the detector's "Hey Nuero" is trusted: the owner's short wake clip
    scored 0.53-0.60 (under the threshold) and Whisper wrote it as "noodle" (real log, 28 Oct), so
    Nuero ignored its owner. Who is speaking is checked after the orb appears (voice, then passkey).
    While a video plays, Whisper must hear "Hey": video voices scored like the owner's (real log).
    """
    from nuero.wake import confirms_hey_nuero

    def check(audio: bytes) -> bool:
        if not sound_playing():
            return True
        logging.getLogger("nuero").info("Other sound is playing: Whisper must hear 'Hey'")
        heard = transcribe(audio)
        if confirms_hey_nuero(heard):
            return True
        logging.getLogger("nuero").info("Whisper heard: %r", " ".join(heard.split()[:4]))
        return False

    return check


def build_pipeline(settings, api_key: str, lock, bridge: Bridge, loudness=None, ask_passkey=None):
    from google import genai

    from nuero.actions.writing import capture_foreground
    from nuero.audio_io import AudioPlayer
    from nuero.brain import Brain
    from nuero.ears import Ears
    from nuero.pipeline import Pipeline
    from nuero.voice import Speaker
    from nuero.media import other_sound_playing
    from nuero.wake import WakeListener, confirms_hey_nuero

    ears = Ears(settings.listen_start_timeout_s, settings.listen_max_s)
    speaker = Speaker(settings.voice)
    threading.Thread(target=warm_up, args=(ears, lock, speaker), daemon=True).start()
    client = genai.Client(api_key=api_key)
    clips: dict = {}
    echo = echo_for(settings)  # one instance: it stays tuned to the room between conversations
    wake = WakeListener(VOSK_DIR)
    hears_hey = lambda audio: confirms_hey_nuero(ears.transcribe_plain(audio))
    player = AudioPlayer(loudness=loudness)
    live_factory = make_live_factory(
        settings, client, player, bridge.state.emit, clips, echo, loudness,
        # mid-conversation, only "Hey Nuero" sentences reach Gemini; while a video plays, Whisper checks them
        gate_factory=lambda: wake.make_gate(strict=other_sound_playing, confirm=hears_hey),
    )
    if live_factory:
        threading.Thread(target=prepare_clips, args=(settings, client, clips), daemon=True).start()
    pipeline = Pipeline(
        wake=wake,
        ears=ears,
        lock=lock,
        brain=Brain(client, settings.gemini_model),
        speaker=speaker,
        emit=bridge.state.emit,
        notify=bridge.notice.emit,
        capture_window=capture_foreground,
        live_factory=live_factory,
        # while a video plays, its "hey neuro" could wake Nuero: then Whisper double-checks
        confirm_wake=make_wake_check(ears.transcribe_plain, other_sound_playing),
        ask_passkey=ask_passkey,  # an unknown voice types the passkey in the bar under the drop
        say_line=make_speaker(clips.get, player, speaker.say),  # in Nuero's own voice, if recorded
    )
    start_memory(settings, client, player, speaker, pipeline, bridge)
    return pipeline


def main() -> int:
    setup_logging()
    allow_ctrl_c()
    log = logging.getLogger("nuero")
    instance_lock = acquire_single_instance()
    if instance_lock is None:
        log.info("Nuero is already running; this copy exits")
        print("Nuero is already running (look for its icon near the clock).")
        return 0
    settings = load_settings()

    app = QApplication(sys.argv)
    app.setQuitOnLastWindowClosed(False)

    from nuero.audio_io import Loudness
    from nuero.orb.window import OrbWindow
    from nuero.tray import Tray
    from nuero.voicelock import VoiceLock, speaker_embedder

    loudness = Loudness()  # the owner's voice and Nuero's voice, so the drop reacts to sound
    orb = OrbWindow(settings.orb_size, settings.orb_margin, level_source=loudness.read)
    bridge = Bridge()
    bridge.state.connect(orb.set_state)
    lock = VoiceLock(
        ROOT / "voiceprint.npy", ROOT / "passkey.json",
        settings.voice_match_threshold, speaker_embedder(SPEAKER_DIR),
    )

    api_key = load_api_key()
    from nuero.orb.passkey_box import PasskeyAsker, PasskeyBox

    passkey_box = PasskeyBox(settings.orb_size, settings.orb_margin)
    asker = PasskeyAsker(passkey_box)
    pipeline = (build_pipeline(settings, api_key, lock, bridge, loudness, ask_passkey=asker.ask)
                if api_key and VOSK_DIR.is_dir() else None)

    def set_paused(paused: bool) -> None:
        if pipeline:
            pipeline.paused = paused

    tray = Tray(
        LOGO,
        on_pause_toggled=set_paused,
        on_voice=lambda: open_installer("--voice"),
        on_passkey=lambda: open_installer("--passkey"),
        on_quit=app.quit,
        has_voiceprint=lock.has_voiceprint(),
    )
    bridge.notice.connect(tray.notify)

    if pipeline is None:
        log.error(SETUP_NEEDED)
        tray.notify(SETUP_NEEDED)
    else:
        threading.Thread(target=pipeline.run_forever, name="nuero-pipeline", daemon=True).start()
        app.aboutToQuit.connect(pipeline.stop)
        log.info("Nuero started")
    return app.exec()


if __name__ == "__main__":
    sys.exit(main())

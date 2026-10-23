"""Start Nuero. Use `pythonw main.py` to run without a console window."""
import logging
import signal
import subprocess
import sys
import threading
from logging.handlers import RotatingFileHandler
from pathlib import Path

from PySide6.QtCore import QLockFile, QObject, Signal
from PySide6.QtWidgets import QApplication

from nuero.config import ROOT, load_api_key, load_settings

LOGO = ROOT / "assets" / "nuero_logo.png"
VOSK_DIR = ROOT / "assets" / "models" / "vosk-small"
LOCK_FILE = ROOT / "nuero.lock"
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


def build_pipeline(settings, api_key: str, lock, bridge: Bridge):
    from nuero.actions.writing import capture_foreground
    from nuero.brain import Brain
    from nuero.ears import Ears
    from nuero.pipeline import Pipeline
    from nuero.voice import Speaker
    from nuero.wake import WakeListener

    ears = Ears(settings.listen_start_timeout_s, settings.listen_max_s)
    # Load Whisper now so the first command isn't slow.
    threading.Thread(target=ears.transcribe, args=(b"\x00\x00" * 1600,), daemon=True).start()
    return Pipeline(
        wake=WakeListener(VOSK_DIR),
        ears=ears,
        lock=lock,
        brain=Brain.from_key(api_key, settings.gemini_model),
        speaker=Speaker(settings.voice),
        emit=bridge.state.emit,
        notify=bridge.notice.emit,
        capture_window=capture_foreground,
    )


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

    from nuero.orb.window import OrbWindow
    from nuero.tray import Tray
    from nuero.voicelock import VoiceLock, resemblyzer_embedder

    orb = OrbWindow(settings.orb_size, settings.orb_margin)
    bridge = Bridge()
    bridge.state.connect(orb.set_state)
    lock = VoiceLock(
        ROOT / "voiceprint.npy", ROOT / "passkey.json",
        settings.voice_match_threshold, resemblyzer_embedder(),
    )

    api_key = load_api_key()
    pipeline = build_pipeline(settings, api_key, lock, bridge) if api_key and VOSK_DIR.is_dir() else None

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

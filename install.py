"""One-time Nuero setup.

    .venv\\Scripts\\python install.py            full setup
    .venv\\Scripts\\python install.py --voice    re-train the voiceprint
    .venv\\Scripts\\python install.py --passkey  change the passkey
"""
import argparse
import getpass
import os
import shutil
import subprocess
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
VOSK_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
VOSK_DIR = ROOT / "assets" / "models" / "vosk-small"
VOICEPRINT = ROOT / "voiceprint.npy"
PASSKEY = ROOT / "passkey.json"
ENROLL_SENTENCES = [
    "Hey Nuero, open my downloads folder.",
    "The quick brown fox jumps over the lazy dog.",
    "Please play some relaxing music on YouTube.",
    "What is the weather going to be like tomorrow?",
    "Turn the volume up a little bit.",
    "I need to write an email to my teacher.",
    "Search Google for the best laptops this year.",
    "Open Visual Studio Code and Google Chrome.",
    "My voice is my password, so listen carefully.",
    "Thank you Nuero, that is all for now.",
]


def check_python(version=sys.version_info) -> None:
    if tuple(version[:2]) < (3, 11):
        raise SystemExit("Nuero needs Python 3.11 or newer.")


def pip(*args: str) -> None:
    subprocess.check_call([sys.executable, "-m", "pip", "install", *args])


def install_requirements() -> None:
    print("Installing Python packages (this can take a few minutes)...")
    pip("-r", str(ROOT / "requirements.txt"))
    pip("sherpa-onnx")


def download_speaker_models(target: Path = ROOT / "assets" / "models" / "speaker", fetch=None) -> None:
    """The two voice models for the voice check (free, offline once downloaded)."""
    from nuero.voicelock import SPEAKER_MODEL_URL, SPEAKER_MODELS

    fetch = fetch or urllib.request.urlretrieve
    target.mkdir(parents=True, exist_ok=True)
    for name in SPEAKER_MODELS:
        if not (target / name).exists():
            print(f"Downloading voice model {name}...")
            fetch(SPEAKER_MODEL_URL + name, str(target / name))


def extract_model(zip_path, target: Path) -> None:
    target = Path(target)
    with zipfile.ZipFile(zip_path) as zf:
        top = zf.namelist()[0].split("/")[0]
        zf.extractall(target.parent)
    if target.exists():
        shutil.rmtree(target)
    (target.parent / top).rename(target)


def download_vosk(url: str = VOSK_URL, target: Path = VOSK_DIR) -> None:
    if (target / "am").is_dir():
        print("Wake-word model already downloaded.")
        return
    target.parent.mkdir(parents=True, exist_ok=True)
    print("Downloading the wake-word model (about 40 MB)...")
    fd, tmp = tempfile.mkstemp(suffix=".zip")
    os.close(fd)
    try:
        urllib.request.urlretrieve(url, tmp)
        extract_model(tmp, target)
    finally:
        os.remove(tmp)
    print("Wake-word model ready.")


def prepare_whisper() -> None:
    from nuero.ears import WhisperTranscriber

    print("Preparing the offline speech model (about 145 MB the first time)...")
    WhisperTranscriber()(b"\x00\x00" * 1600)
    print("Speech model ready.")


def ask_api_key() -> None:
    from nuero.config import load_api_key, save_api_key

    if load_api_key():
        if input("A Gemini API key is already saved. Replace it? (y/N) ").strip().lower() != "y":
            return
    print("\nGet a free Gemini API key at https://aistudio.google.com/apikey")
    print("(sign in with Google, click 'Create API key', copy it).")
    key = ""
    while not key:
        key = getpass.getpass("Paste your Gemini API key (hidden): ").strip()
    save_api_key(key)
    print("API key saved to .env")


def _record(ears, prompt: str):
    while True:
        print(prompt)
        heard = ears.listen()
        if heard:
            return heard
        print("I didn't hear that clearly. Let's try again.")


def enroll_voice() -> None:
    import numpy as np

    from nuero.ears import Ears
    import wave

    from nuero.voicelock import SPEAKER_MODELS, build_voiceprint, speaker_embedder

    ears = Ears(start_timeout=8, max_seconds=10)
    print("\nVoice setup: read each sentence aloud in your normal voice.")
    clips = []
    for number, sentence in enumerate(ENROLL_SENTENCES, 1):
        clips.append(_record(ears, f'\n[{number}/{len(ENROLL_SENTENCES)}] Say: "{sentence}"').audio)
    print("Building your voiceprint...")
    samples = ROOT / "voice_samples"  # kept on this laptop only, to re-tune the voice check later
    samples.mkdir(exist_ok=True)
    for number, clip in enumerate(clips, 1):
        with wave.open(str(samples / f"long_{number:02}.wav"), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(16000)
            w.writeframes(clip)
    download_speaker_models()
    np.save(VOICEPRINT, build_voiceprint(clips, speaker_embedder(ROOT / "assets" / "models" / "speaker"),
                                         parts=len(SPEAKER_MODELS)))
    print("Voiceprint saved.")


def choose_passkey() -> None:
    """Typed and hidden: the passkey is typed in the bar under the drop, never said out loud."""
    from nuero.voicelock import check_passkey, save_typed_passkey

    if PASSKEY.exists():
        if not check_passkey(getpass.getpass("\nType your CURRENT passkey (hidden): "), PASSKEY):
            raise SystemExit("That's not the current passkey. Nothing was changed.")
    while True:
        first = getpass.getpass("\nType your NEW passkey (hidden; capitals, numbers and symbols count): ")
        if len(first.strip()) < 6:
            print("Use at least 6 characters.")
            continue
        if getpass.getpass("Type it again: ").strip() != first.strip():
            print("Those don't match. Try again.")
            continue
        break
    save_typed_passkey(first, PASSKEY)
    print("Passkey saved. Nuero uses it from now on.")


def pythonw_path(executable: str = sys.executable) -> Path:
    windowless = Path(executable).with_name("pythonw.exe")
    return windowless if windowless.exists() else Path(executable)


def create_startup_shortcut() -> None:
    import win32com.client

    startup = Path(os.environ["APPDATA"]) / "Microsoft/Windows/Start Menu/Programs/Startup"
    shortcut = win32com.client.Dispatch("WScript.Shell").CreateShortCut(str(startup / "Nuero.lnk"))
    shortcut.TargetPath = str(pythonw_path())
    shortcut.Arguments = f'"{ROOT / "main.py"}"'
    shortcut.WorkingDirectory = str(ROOT)
    shortcut.Description = "Nuero voice assistant"
    shortcut.save()
    print(f"Nuero will start automatically when you log in ({startup / 'Nuero.lnk'}).")


def main(argv=None) -> None:
    parser = argparse.ArgumentParser(description="Set up Nuero.")
    parser.add_argument("--voice", action="store_true", help="re-train the voiceprint only")
    parser.add_argument("--passkey", action="store_true", help="change the passkey only")
    args = parser.parse_args(argv)
    check_python()
    if args.voice or args.passkey:
        try:
            enroll_voice() if args.voice else choose_passkey()
            print("\nDone.")
        except SystemExit as stop:  # keep the tray's window open so the message can be read
            print(f"\n{stop}" if isinstance(stop.code, str) else "\nStopped.")
        input("Press Enter to close this window.")
        return
    install_requirements()
    download_vosk()
    download_speaker_models()
    prepare_whisper()
    ask_api_key()
    enroll_voice()
    choose_passkey()
    create_startup_shortcut()
    print("\nAll set! Start Nuero now with:  .venv\\Scripts\\pythonw main.py")


if __name__ == "__main__":
    main()

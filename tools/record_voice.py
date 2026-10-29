"""Record the owner's voice once, to test and set up Nuero's voice check. Opens in its own window.

The recordings stay on this laptop in voice_samples/ (never committed). Normal sentences build the
voiceprint; short phrases ("Hey Nuero", "turn off") are what the old voice model got wrong.
"""
import sys
import wave
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from install import ENROLL_SENTENCES  # noqa: E402

OUT = ROOT / "voice_samples"
SHORT_PHRASES = [
    "Hey Nuero.",
    "Hey Nuero, turn off.",
    "Turn off.",
    "Hey Nuero, open YouTube.",
    "What's the weather today?",
    "Hey Nuero, call Amma.",
    "Play Believer on YouTube.",
    "Vanakkam Nuero, eppadi irukeenga?",
    "Send a WhatsApp message to Mani.",
    "Hey Nuero, what time is it?",
]


def save(path: Path, audio: bytes) -> None:
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(16000)
        w.writeframes(audio)


def record(ears, prompt: str):
    while True:
        print(f'\n  Say:  "{prompt}"')
        heard = ears.listen()
        if heard and len(heard.audio) > 16000:  # at least half a second
            print(f"  Got it ({len(heard.audio) / 32000:.1f} s).")
            return heard.audio
        print("  I didn't hear that clearly. Let's try again.")


def main() -> None:
    from nuero.ears import Ears

    OUT.mkdir(exist_ok=True)
    print("Nuero voice recording - about 3 minutes.")
    print("Speak in your normal voice, at your normal distance from the laptop. Wait for each line.")
    input("\nPress Enter to start...")
    ears = Ears(start_timeout=10, max_seconds=12)
    for i, sentence in enumerate(ENROLL_SENTENCES, 1):
        print(f"\n[{i}/20]", end="")
        save(OUT / f"long_{i:02}.wav", record(ears, sentence))
    for i, phrase in enumerate(SHORT_PHRASES, 1):
        print(f"\n[{10 + i}/20]", end="")
        save(OUT / f"short_{i:02}.wav", record(ears, phrase))
    print("\nAll done, thank you! You can close this window and tell Claude 'done'.")
    input("Press Enter to close.")


if __name__ == "__main__":
    main()

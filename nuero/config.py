"""Loads owner settings (settings.json) and the secret API key (.env)."""
import json
from dataclasses import dataclass, fields
from pathlib import Path

from dotenv import dotenv_values

ROOT = Path(__file__).resolve().parent.parent


@dataclass
class Settings:
    voice: str = "en-US-ChristopherNeural"  # backup voice when Live is unavailable (male, like Charon)
    gemini_model: str = "gemini-3.5-flash"
    orb_size: int = 220  # the water-drop window (the drop itself is about half of it)
    orb_margin: int = 8  # gap above the taskbar
    voice_match_threshold: float = 0.42  # TitaNet + ERes2Net combined (29 Oct real test, see voicelock)
    listen_start_timeout_s: float = 5
    listen_max_s: float = 15
    live_model: str = "gemini-3.1-flash-live-preview"  # "" = classic path only
    live_voice: str | None = "Charon"  # owner's choice of 4 male Live voices; None would let it vary
    conversation_idle_s: float = 60  # close the live talk after this much quiet
    owner_name: str = "Ramanar"  # Nuero calls the owner "sir" or "Mr <owner_name>"
    home_city: str = "Trichy"  # weather when no place is named
    # Listen while Nuero talks (echo cancelling + "talk over Nuero"). Off: on the laptop's own
    # speaker ~65% of Nuero's voice leaked into the mic and it interrupted itself. Try it with a headset.
    interrupt_while_speaking: bool = False


def load_settings(path: Path = ROOT / "settings.json") -> Settings:
    if not path.exists():
        return Settings()
    data = json.loads(path.read_text(encoding="utf-8"))
    known = {f.name for f in fields(Settings)}
    return Settings(**{k: v for k, v in data.items() if k in known})


def load_api_key(path: Path = ROOT / ".env") -> str | None:
    if not path.exists():
        return None
    key = dotenv_values(path).get("GEMINI_API_KEY") or ""
    return key.strip() or None


def save_api_key(key: str, path: Path = ROOT / ".env") -> None:
    path.write_text(f"GEMINI_API_KEY={key.strip()}\n", encoding="utf-8")

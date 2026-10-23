"""Owner's admin password for the tray menu. Stored only as a salted scrypt hash."""
import hashlib
import hmac
import json
import os
from pathlib import Path

from nuero.config import ROOT

ADMIN_FILE = ROOT / "admin.json"


def _hash(text: str, salt: bytes) -> bytes:
    return hashlib.scrypt(text.encode(), salt=salt, n=2**14, r=8, p=1, dklen=32)


def save_admin_password(text: str, path: Path = ADMIN_FILE) -> None:
    salt = os.urandom(16)
    Path(path).write_text(json.dumps({"salt": salt.hex(), "hash": _hash(text, salt).hex()}), encoding="utf-8")


def check_admin_password(text: str, path: Path = ADMIN_FILE) -> bool:
    """Exact match (case and symbols count). No admin file means no access."""
    path = Path(path)
    if not text or not path.exists():
        return False
    data = json.loads(path.read_text(encoding="utf-8"))
    return hmac.compare_digest(_hash(text, bytes.fromhex(data["salt"])), bytes.fromhex(data["hash"]))

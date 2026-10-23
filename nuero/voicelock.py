"""Owner voice check, spoken passkey, and lockout after repeated wrong passkeys."""
import hashlib
import hmac
import json
import logging
import os
import re
import time
from pathlib import Path

import numpy as np

log = logging.getLogger(__name__)

SAMPLE_RATE = 16000
MAX_WRONG = 3
LOCK_SECONDS = 300
_DIGIT_WORDS = {
    "0": "zero", "1": "one", "2": "two", "3": "three", "4": "four",
    "5": "five", "6": "six", "7": "seven", "8": "eight", "9": "nine",
}


def normalize_passkey(text: str) -> str:
    """Letters only: speech-to-text may merge words ("Bluetigers") or add punctuation."""
    text = re.sub(r"\d", lambda m: _DIGIT_WORDS[m.group()], text.lower())
    return re.sub(r"[^a-z]", "", text)


def hash_passkey(text: str, salt: bytes) -> bytes:
    return hashlib.scrypt(normalize_passkey(text).encode(), salt=salt, n=2**14, r=8, p=1, dklen=32)


def save_passkey(text: str, path: Path) -> None:
    salt = os.urandom(16)
    data = {"salt": salt.hex(), "hash": hash_passkey(text, salt).hex()}
    Path(path).write_text(json.dumps(data), encoding="utf-8")


def check_passkey(spoken: str, path: Path) -> bool:
    path = Path(path)
    if not path.exists():
        return False
    data = json.loads(path.read_text(encoding="utf-8"))
    expected = bytes.fromhex(data["hash"])
    return hmac.compare_digest(hash_passkey(spoken, bytes.fromhex(data["salt"])), expected)


def build_voiceprint(clips, embed) -> np.ndarray:
    mean = np.array([embed(clip) for clip in clips]).mean(axis=0)
    return mean / np.linalg.norm(mean)


def resemblyzer_embedder(sample_rate: int = 16000):
    from resemblyzer import VoiceEncoder, preprocess_wav

    encoder = VoiceEncoder("cpu", verbose=False)

    def embed(audio: bytes) -> np.ndarray:
        wav = np.frombuffer(audio, dtype=np.int16).astype(np.float32) / 32768.0
        return encoder.embed_utterance(preprocess_wav(wav, source_sr=sample_rate))

    return embed


class VoiceLock:
    def __init__(self, voiceprint_path, passkey_path, threshold, embed, clock=time.monotonic):
        self._voiceprint_path = Path(voiceprint_path)
        self._passkey_path = Path(passkey_path)
        self._threshold = threshold
        self._embed = embed
        self._clock = clock
        self._wrong = 0
        self._locked_until = 0.0

    def has_voiceprint(self) -> bool:
        return self._voiceprint_path.exists()

    def is_locked(self) -> bool:
        return self._clock() < self._locked_until

    def warm_up(self) -> None:
        """Run the voice model once so the first check isn't ~4 s slower."""
        t = np.arange(int(SAMPLE_RATE * 1.5)) / SAMPLE_RATE
        voiced = np.sin(2 * np.pi * 180 * t) * (1 + np.sin(2 * np.pi * 3 * t)) * 8000
        noise = np.random.default_rng(0).normal(0, 2000, t.size)
        try:
            self._embed((voiced + noise).astype(np.int16).tobytes())
        except Exception:
            log.info("Voice check warm-up failed", exc_info=True)

    def is_owner(self, audio: bytes) -> bool:
        if not self.has_voiceprint():
            return False
        try:
            score = float(np.dot(self._embed(audio), np.load(self._voiceprint_path)))
        except Exception:
            log.warning("Voice check failed", exc_info=True)
            return False
        log.info("Voice match score %.2f", score)
        return score >= self._threshold

    def try_passkey(self, spoken: str) -> str:
        if self.is_locked():
            return "locked"
        if check_passkey(spoken, self._passkey_path):
            self._wrong = 0
            return "ok"
        self._wrong += 1
        if self._wrong >= MAX_WRONG:
            self._wrong = 0
            self._locked_until = self._clock() + LOCK_SECONDS
            return "locked"
        return "wrong"

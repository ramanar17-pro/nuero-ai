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
# Mid-conversation, voices are compared with the voice verified at the start of the conversation
# (same mic, same room): real test 0.89 same voice vs 0.50 another voice, far clearer than the
# setup voiceprint (0.44 vs 0.59).
SESSION_MATCH = 0.70
SESSION_LEARN_RATE = 0.3  # each accepted utterance nudges the reference toward the speaker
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
    # "letters" (length only) lets check_passkey find the passkey inside a longer sentence quickly.
    data = {"salt": salt.hex(), "hash": hash_passkey(text, salt).hex(), "letters": len(normalize_passkey(text))}
    Path(path).write_text(json.dumps(data), encoding="utf-8")


def _words(text: str) -> list[str]:
    text = re.sub(r"\d", lambda m: f" {_DIGIT_WORDS[m.group()]} ", text.lower())
    return re.findall(r"[a-z]+", text.replace("'", ""))


def check_passkey(spoken: str, path: Path) -> bool:
    """True if the passkey was said, alone or inside a sentence ("my passkey is ...")."""
    path = Path(path)
    if not path.exists():
        return False
    data = json.loads(path.read_text(encoding="utf-8"))
    salt, expected = bytes.fromhex(data["salt"]), bytes.fromhex(data["hash"])

    def matches(text: str) -> bool:
        return hmac.compare_digest(hash_passkey(text, salt), expected)

    if matches(spoken):
        return True
    letters = data.get("letters")
    if not letters:
        return False
    words = _words(spoken)
    for start in range(len(words)):  # every run of consecutive words with the right letter count
        total = 0
        for end in range(start, len(words)):
            total += len(words[end])
            if total == letters and matches("".join(words[start:end + 1])):
                return True
            if total >= letters:
                break
    return False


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
        self._session_ref = None

    def start_session(self, audio: bytes) -> None:
        """Remember the verified speaker's voice for the rest of this conversation."""
        try:
            ref = np.asarray(self._embed(audio), dtype=float)
            self._session_ref = ref / np.linalg.norm(ref)
        except Exception:
            log.warning("Couldn't learn the conversation voice", exc_info=True)

    def end_session(self) -> None:
        self._session_ref = None

    def session_score(self, audio: bytes) -> float:
        return float(np.dot(self._embed(audio), self._session_ref))

    def same_speaker(self, audio: bytes) -> bool:
        """Mid-conversation check: still the person verified at the start?"""
        if self._session_ref is None:
            return self.is_owner(audio)
        try:
            emb = np.asarray(self._embed(audio), dtype=float)
        except Exception:
            log.warning("Voice check failed", exc_info=True)
            return True  # not enough voice to judge: don't throw the owner out
        score = float(np.dot(emb, self._session_ref))
        log.info("Conversation voice score %.2f", score)
        if score < SESSION_MATCH:
            return False
        blended = (1 - SESSION_LEARN_RATE) * self._session_ref + SESSION_LEARN_RATE * emb
        self._session_ref = blended / np.linalg.norm(blended)
        return True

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

"""Owner voice check, spoken passkey, and lockout after repeated wrong passkeys."""
import difflib
import hashlib
import hmac
import json
import logging
import os
import re
import threading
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


def _dpapi_protect(data: bytes) -> bytes:
    import win32crypt

    return win32crypt.CryptProtectData(data, None, None, None, None, 0)


def _dpapi_unprotect(blob: bytes) -> bytes:
    import win32crypt

    return win32crypt.CryptUnprotectData(blob, None, None, None, 0)[1]


def save_passkey(text: str, path: Path, protect=_dpapi_protect, unprotect=None) -> None:
    salt = os.urandom(16)
    normalized = normalize_passkey(text)
    data = {
        "salt": salt.hex(),
        "hash": hash_passkey(text, salt).hex(),
        # "letters" (length only) lets check_passkey find the passkey inside a longer sentence quickly.
        "letters": len(normalized),
        # Encrypted by Windows for this user account only, so small mishearings can be tolerated.
        "secret": protect(normalized.encode()).hex(),
    }
    Path(path).write_text(json.dumps(data), encoding="utf-8")


def save_typed_passkey(text: str, path: Path) -> None:
    """A passkey that is typed (dots in the bar): it must match exactly, so only a hash is kept."""
    salt = os.urandom(16)
    data = {"typed": True, "salt": salt.hex(), "hash": _hash_typed(text, salt).hex()}
    Path(path).write_text(json.dumps(data), encoding="utf-8")


def _hash_typed(text: str, salt: bytes) -> bytes:
    return hashlib.scrypt(text.strip().encode("utf-8"), salt=salt, n=2**14, r=8, p=1, dklen=32)


def _words(text: str) -> list[str]:
    text = re.sub(r"\d", lambda m: f" {_DIGIT_WORDS[m.group()]} ", text.lower())
    return re.findall(r"[a-z]+", text.replace("'", ""))


def _word_runs(spoken: str, near_letters: int, slack: int):
    """Every run of consecutive words whose letter count is close to the passkey's."""
    words = _words(spoken)
    for start in range(len(words)):
        total = 0
        for end in range(start, len(words)):
            total += len(words[end])
            if total > near_letters + slack:
                break
            if total >= near_letters - slack:
                yield "".join(words[start:end + 1])


PASSKEY_CLOSE_ENOUGH = 0.88  # a missing "s" or "rockin'" passes; different words don't


def passkey_closeness(spoken: str, path: Path, unprotect=_dpapi_unprotect, protect=None) -> float:
    """0..1: how close the heard words are to the passkey (for tolerance and for the log)."""
    path = Path(path)
    if not path.exists():
        return 0.0
    data = json.loads(path.read_text(encoding="utf-8"))
    if "secret" not in data:
        return 0.0
    try:
        target = unprotect(bytes.fromhex(data["secret"])).decode()
    except Exception:
        log.warning("Couldn't unlock the passkey copy", exc_info=True)
        return 0.0
    runs = _word_runs(spoken, len(target), slack=4)
    return max((difflib.SequenceMatcher(None, run, target).ratio() for run in runs), default=0.0)


def check_passkey(spoken: str, path: Path, unprotect=_dpapi_unprotect, protect=None) -> bool:
    """True if the passkey was said, alone or inside a sentence ("my passkey is ..."),
    allowing small mishearings (real log: the correct passkey was rejected 3 times)."""
    path = Path(path)
    if not path.exists():
        return False
    data = json.loads(path.read_text(encoding="utf-8"))
    salt, expected = bytes.fromhex(data["salt"]), bytes.fromhex(data["hash"])
    if data.get("typed"):
        return hmac.compare_digest(_hash_typed(spoken, salt), expected)

    def matches(text: str) -> bool:
        return hmac.compare_digest(hash_passkey(text, salt), expected)

    if matches(spoken):
        return True
    letters = data.get("letters")
    if letters and any(matches(run) for run in _word_runs(spoken, letters, slack=0)):
        return True
    return passkey_closeness(spoken, path, unprotect=unprotect) >= PASSKEY_CLOSE_ENOUGH


def combine(parts) -> np.ndarray:
    """Several models' voice vectors as one: the dot product of two combined vectors is the
    average of each model's own score."""
    units = [np.asarray(p, dtype=float) / np.linalg.norm(p) for p in parts]
    return np.concatenate(units) / np.sqrt(len(units))


def build_voiceprint(clips, embed, parts: int = 1) -> np.ndarray:
    """The average voice; with combined models each model's share is averaged and kept balanced."""
    mean = np.array([embed(clip) for clip in clips]).mean(axis=0)
    return combine(np.split(mean, parts))


# 29 Oct real test (owner's 20 recordings vs 233 clips of 17 other voices): the old Resemblyzer
# model overlapped (gap -0.07); these two together kept every other voice below the owner (+0.10).
SPEAKER_MODELS = ("nemo_en_titanet_small.onnx", "3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx")
SPEAKER_MODEL_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/"


def speaker_embedder(model_dir: Path, sample_rate: int = 16000):
    import sherpa_onnx

    extractors = [
        sherpa_onnx.SpeakerEmbeddingExtractor(
            sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=str(Path(model_dir) / name), num_threads=2))
        for name in SPEAKER_MODELS
    ]
    lock = threading.Lock()  # the wake check and the conversation can ask at the same time

    def embed(audio: bytes) -> np.ndarray:
        wav = np.frombuffer(audio, dtype=np.int16).astype(np.float32) / 32768.0
        vectors = []
        with lock:
            for extractor in extractors:
                stream = extractor.create_stream()
                stream.accept_waveform(sample_rate, wav)
                stream.input_finished()
                vectors.append(extractor.compute(stream))
        return combine(vectors)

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
        if score < self._threshold:
            # The start clip is short ("Hey Nuero"), so the owner's own sentences can score low against
            # it (real: 0.40, 0.65); matching the set-up voiceprint is enough.
            owner_score = self._owner_score(emb)
            log.info("Conversation voice score %.2f, owner voice %.2f", score, owner_score)
            return owner_score >= self._threshold
        log.info("Conversation voice score %.2f", score)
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

    def _owner_score(self, emb) -> float:
        if not self.has_voiceprint():
            return 0.0
        return float(np.dot(emb, np.load(self._voiceprint_path)))

    def is_owner(self, audio: bytes) -> bool:
        if not self.has_voiceprint():
            return False
        try:
            score = self._owner_score(self._embed(audio))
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
        # How close it was (a number only, never the words): tells a mishearing from a wrong passkey.
        log.info("Passkey not accepted (closeness %.2f)", passkey_closeness(spoken, self._passkey_path))
        self._wrong += 1
        if self._wrong >= MAX_WRONG:
            self._wrong = 0
            self._locked_until = self._clock() + LOCK_SECONDS
            return "locked"
        return "wrong"

"""Streaming microphone input (16 kHz) and speaker output (24 kHz) for live conversations."""
import asyncio
import audioop
import math
import threading
import time
from collections import deque

import numpy as np

MIC_RATE = 16000
MIC_CHUNK_FRAMES = 1600  # 100 ms
SPEAKER_RATE = 24000
MAX_REFERENCE_BYTES = MIC_RATE * 2 * 3  # 3 s of what was played, for the echo canceller


class Loudness:
    """How loud the voice is right now (0..1), for the orb. Fades by itself when nothing is heard."""

    def __init__(self, floor: float = 40.0, full: float = 900.0, fade_s: float = 0.25, clock=time.monotonic):
        self._floor, self._full, self._fade_s, self._clock = floor, full, fade_s, clock
        self._value = 0.0
        self._at = clock()

    def update(self, chunk: bytes) -> None:
        samples = np.frombuffer(chunk[: len(chunk) // 2 * 2], dtype=np.int16).astype(np.float32)
        rms = float(np.sqrt(np.mean(samples ** 2))) if samples.size else 0.0
        target = min(1.0, max(0.0, (rms - self._floor) / self._full))
        old = self.read()
        self._value = old + (target - old) * (0.6 if target > old else 0.3)  # quick up, gentle down
        self._at = self._clock()

    def read(self) -> float:
        return self._value * math.exp(-(self._clock() - self._at) / self._fade_s)


def _open_speaker():
    import pyaudio

    return pyaudio.PyAudio().open(format=pyaudio.paInt16, channels=1, rate=SPEAKER_RATE, output=True)


def _open_mic():
    import pyaudio

    return pyaudio.PyAudio().open(
        format=pyaudio.paInt16, channels=1, rate=MIC_RATE, input=True, frames_per_buffer=MIC_CHUNK_FRAMES
    )


class AudioPlayer:
    """Plays audio chunks in a background thread as they arrive."""

    def __init__(self, open_stream=_open_speaker, clock=time.monotonic, tail_s=0.4, start=True, loudness=None):
        self._stream = open_stream()
        self._loudness = loudness  # tells the orb how loud Nuero is speaking
        self._clock = clock
        self._tail_s = tail_s
        self._chunks: deque[bytes] = deque()
        self._cond = threading.Condition()
        self._writing = False
        self._last_done = float("-inf")
        self._closed = False
        self._reference = bytearray()  # what was played, at the mic's 16 kHz
        self._resample_state = None
        self._thread = threading.Thread(target=self._run, daemon=True)
        if start:
            self.start()

    def start(self) -> None:
        self._thread.start()

    def play(self, data: bytes) -> None:
        with self._cond:
            self._chunks.append(data)
            self._cond.notify_all()

    def clear(self) -> None:
        with self._cond:
            self._chunks.clear()
            self._reference.clear()

    def is_busy(self) -> bool:
        """True while playing and for a short tail after, so the mic doesn't hear Nuero itself."""
        with self._cond:
            if self._chunks or self._writing:
                return True
        return self._clock() - self._last_done < self._tail_s

    def take_reference(self, n: int) -> bytes:
        """The next n bytes of what was played (16 kHz), padded with silence, for echo cancelling."""
        with self._cond:
            out = bytes(self._reference[:n])
            del self._reference[:n]
        return out.ljust(n, b"\x00")

    def wait_done(self, timeout: float = 30) -> bool:
        with self._cond:
            return self._cond.wait_for(lambda: not self._chunks and not self._writing, timeout)

    def close(self) -> None:
        with self._cond:
            self._closed = True
            self._chunks.clear()
            self._cond.notify_all()
        if self._thread.is_alive():
            self._thread.join(timeout=2)
        self._stream.stop_stream()
        self._stream.close()

    def _run(self) -> None:
        while True:
            with self._cond:
                self._cond.wait_for(lambda: self._chunks or self._closed)
                if self._closed:
                    return
                chunk = self._chunks.popleft()
                self._writing = True
            self._stream.write(chunk)
            if self._loudness is not None:
                self._loudness.update(chunk)
            whole = chunk[: len(chunk) // 2 * 2]  # whole 16-bit samples only; never let this stop playback
            played, self._resample_state = audioop.ratecv(whole, 2, 1, SPEAKER_RATE, MIC_RATE, self._resample_state)
            with self._cond:
                self._reference += played
                if len(self._reference) > MAX_REFERENCE_BYTES:
                    del self._reference[: len(self._reference) - MAX_REFERENCE_BYTES]
                self._writing = False
                self._last_done = self._clock()
                self._cond.notify_all()


class Microphone:
    def __init__(self, open_stream=_open_mic):
        self._stream = open_stream()

    async def read(self) -> bytes:
        return await asyncio.to_thread(self._stream.read, MIC_CHUNK_FRAMES, exception_on_overflow=False)

    def close(self) -> None:
        self._stream.stop_stream()
        self._stream.close()

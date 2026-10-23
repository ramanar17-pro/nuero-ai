"""Streaming microphone input (16 kHz) and speaker output (24 kHz) for live conversations."""
import asyncio
import threading
import time
from collections import deque

MIC_RATE = 16000
MIC_CHUNK_FRAMES = 1600  # 100 ms
SPEAKER_RATE = 24000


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

    def __init__(self, open_stream=_open_speaker, clock=time.monotonic, tail_s=0.4, start=True):
        self._stream = open_stream()
        self._clock = clock
        self._tail_s = tail_s
        self._chunks: deque[bytes] = deque()
        self._cond = threading.Condition()
        self._writing = False
        self._last_done = float("-inf")
        self._closed = False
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

    def is_busy(self) -> bool:
        """True while playing and for a short tail after, so the mic doesn't hear Nuero itself."""
        with self._cond:
            if self._chunks or self._writing:
                return True
        return self._clock() - self._last_done < self._tail_s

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
            with self._cond:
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

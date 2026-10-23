import numpy as np

from nuero.echo import EchoCanceller


class FakeAPM:
    def __init__(self):
        self.calls = []

    def process_reverse_stream(self, frame):
        self.calls.append(("reference", bytes(frame.data)[:2]))

    def process_stream(self, frame):
        self.calls.append(("mic", bytes(frame.data)[:2]))
        frame.data[:] = np.zeros(len(frame.data), dtype=np.int16)  # pretend everything was echo


def test_processes_ten_millisecond_frames_reference_first():
    apm = FakeAPM()
    mic = b"\x01\x00" * 1600  # 100 ms
    ref = b"\x02\x00" * 1600
    cleaned = EchoCanceller(apm=apm).process(mic, ref)
    assert cleaned == b"\x00\x00" * 1600
    assert len(apm.calls) == 20  # 10 frames x (reference, mic)
    assert apm.calls[0][0] == "reference" and apm.calls[1][0] == "mic"


def test_short_reference_is_padded_with_silence():
    apm = FakeAPM()
    EchoCanceller(apm=apm).process(b"\x01\x00" * 1600, b"")
    assert apm.calls[0] == ("reference", b"\x00\x00")


def test_real_echo_canceller_removes_a_pure_echo():
    rng = np.random.default_rng(0)
    canceller = EchoCanceller()
    loud, quiet = [], []
    for i in range(30):  # 3 s: the canceller adapts during the first second
        ref = (rng.normal(0, 3000, 1600)).astype(np.int16).tobytes()
        mic = (np.frombuffer(ref, np.int16) * 0.5).astype(np.int16).tobytes()
        out = np.frombuffer(canceller.process(mic, ref), np.int16).astype(np.float32)
        (loud if i < 10 else quiet).append(np.sqrt(np.mean(out ** 2)))
    assert np.mean(quiet) < 0.2 * 1500  # most of the echo (rms ~1500) is gone

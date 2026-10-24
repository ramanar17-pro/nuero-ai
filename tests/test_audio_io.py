import asyncio

from nuero.audio_io import AudioPlayer, Loudness, Microphone

LOUD = b"\x00\x10" * 1600
SILENT = b"\x00\x00" * 1600


def test_loudness_rises_with_voice_and_fades_after():
    clock = Clock()
    meter = Loudness(clock=clock)
    assert meter.read() == 0.0
    for _ in range(5):
        meter.update(LOUD)
    loud = meter.read()
    assert loud > 0.8
    clock.t += 1.0  # nothing heard for a second: fades on its own
    assert meter.read() < 0.1 * loud


def test_loudness_falls_gently_on_silence():
    meter = Loudness(clock=Clock())
    for _ in range(5):
        meter.update(LOUD)
    meter.update(SILENT)
    assert 0.3 < meter.read() < 0.95  # settles smoothly, no sudden drop


def test_player_reports_how_loud_nuero_speaks():
    meter = Loudness(clock=Clock())
    player = AudioPlayer(open_stream=FakeOutput, loudness=meter)
    player.play(b"\x00\x10" * 2400)
    player.wait_done(timeout=2)
    assert meter.read() > 0.3
    player.close()


class FakeOutput:
    def __init__(self):
        self.written = []
        self.closed = False

    def write(self, data):
        self.written.append(data)

    def stop_stream(self):
        pass

    def close(self):
        self.closed = True


class Clock:
    def __init__(self):
        self.t = 100.0

    def __call__(self):
        return self.t


def test_player_plays_chunks_in_order():
    out = FakeOutput()
    player = AudioPlayer(open_stream=lambda: out)
    player.play(b"a")
    player.play(b"b")
    assert player.wait_done(timeout=2)
    assert out.written == [b"a", b"b"]
    player.close()
    assert out.closed


def test_player_stays_busy_briefly_after_playing():
    # The laptop mic still hears the tail of Nuero's voice for a moment.
    clock = Clock()
    player = AudioPlayer(open_stream=FakeOutput, clock=clock, tail_s=0.4)
    assert not player.is_busy()
    player.play(b"a")
    player.wait_done(timeout=2)
    assert player.is_busy()
    clock.t += 0.5
    assert not player.is_busy()
    player.close()


def test_player_keeps_what_it_played_for_the_echo_canceller():
    player = AudioPlayer(open_stream=FakeOutput)
    player.play(b"\x10\x00" * 2400)  # 100 ms at 24 kHz
    player.wait_done(timeout=2)
    ref = player.take_reference(3200)  # 100 ms at 16 kHz
    assert len(ref) == 3200 and ref != bytes(3200)
    assert player.take_reference(3200) == bytes(3200)  # nothing more was played: silence
    player.close()


def test_clear_drops_queued_audio():
    out = FakeOutput()
    player = AudioPlayer(open_stream=lambda: out, start=False)
    player.play(b"a")
    player.play(b"b")
    player.clear()
    player.start()
    player.wait_done(timeout=2)
    assert out.written == []
    player.close()


class FakeInput:
    def __init__(self):
        self.reads = 0

    def read(self, frames, exception_on_overflow=True):
        self.reads += 1
        return b"\x00\x00" * frames

    def stop_stream(self):
        pass

    def close(self):
        pass


def test_microphone_reads_100ms_chunks():
    stream = FakeInput()
    mic = Microphone(open_stream=lambda: stream)
    chunk = asyncio.run(mic.read())
    assert len(chunk) == 3200  # 100 ms of 16 kHz 16-bit mono
    mic.close()

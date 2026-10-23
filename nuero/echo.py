"""Remove Nuero's own voice from the microphone (WebRTC echo cancellation, via LiveKit).

Real test on the owner's laptop: mic level while Nuero spoke 176 -> 3 after cancelling (room noise 14).
That lets Nuero keep listening while it talks, so someone speaking over it is heard.
"""
FRAME_BYTES = 320  # 10 ms of 16 kHz 16-bit mono: the canceller works in 10 ms frames
RATE = 16000


def _frame(data: bytes):
    from livekit import rtc

    return rtc.AudioFrame(bytearray(data), RATE, 1, FRAME_BYTES // 2)


class EchoCanceller:
    def __init__(self, apm=None, delay_ms: int = 40):
        if apm is None:
            from livekit import rtc

            apm = rtc.AudioProcessingModule(echo_cancellation=True, noise_suppression=True, high_pass_filter=True)
            apm.set_stream_delay_ms(delay_ms)
        self._apm = apm

    def process(self, mic: bytes, reference: bytes) -> bytes:
        """mic and reference: the same stretch of time (16 kHz PCM). Returns the mic minus Nuero's voice."""
        reference = reference.ljust(len(mic), b"\x00")[: len(mic)]
        cleaned = bytearray()
        for i in range(0, len(mic) - FRAME_BYTES + 1, FRAME_BYTES):
            self._apm.process_reverse_stream(_frame(reference[i:i + FRAME_BYTES]))
            frame = _frame(mic[i:i + FRAME_BYTES])
            self._apm.process_stream(frame)
            cleaned += bytes(frame.data)
        return bytes(cleaned)

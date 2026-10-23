import pytest

from nuero.actions import system


class FakeEndpoint:
    def __init__(self, level=0.5):
        self.level = level
        self.muted = 0

    def GetMasterVolumeLevelScalar(self):
        return self.level

    def SetMasterVolumeLevelScalar(self, value, context):
        self.level = value

    def SetMute(self, mute, context):
        self.muted = mute


@pytest.mark.parametrize(
    "level, change, start, expected, reply",
    [
        (30, None, 0.5, 0.30, "Volume 30."),
        (None, "up", 0.5, 0.60, "Volume 60."),
        (None, "down", 0.05, 0.0, "Volume 0."),
        (150, None, 0.5, 1.0, "Volume 100."),
        (40.0, None, 0.5, 0.40, "Volume 40."),
    ],
)
def test_set_volume(level, change, start, expected, reply):
    endpoint = FakeEndpoint(start)
    assert system.set_volume(level, change, endpoint=endpoint) == reply
    assert endpoint.level == pytest.approx(expected)


def test_mute_and_unmute():
    endpoint = FakeEndpoint()
    assert system.set_volume(change="mute", endpoint=endpoint) == "Muted."
    assert endpoint.muted == 1
    assert system.set_volume(change="unmute", endpoint=endpoint) == "Unmuted."
    assert endpoint.muted == 0


def test_volume_needs_level_or_change():
    assert "volume level" in system.set_volume(endpoint=FakeEndpoint())


class FakeSbc:
    def __init__(self, current=50, fail=False):
        self.current = current
        self.fail = fail

    def get_brightness(self, display=0):
        if self.fail:
            raise RuntimeError("unsupported")
        return [self.current]

    def set_brightness(self, value, display=0):
        self.current = value


def test_brightness_level():
    sbc = FakeSbc()
    assert system.set_brightness(70, sbc_module=sbc) == "Brightness 70."
    assert sbc.current == 70


def test_brightness_up_is_clamped():
    sbc = FakeSbc(current=95)
    assert system.set_brightness(change="up", sbc_module=sbc) == "Brightness 100."


def test_brightness_unsupported_screen():
    assert system.set_brightness(50, sbc_module=FakeSbc(fail=True)) == "I can't change brightness on this screen."


def make_io(replies):
    said = []
    answers = iter(replies)
    return said, said.append, lambda: next(answers)


def test_shutdown_yes_then_silence():
    said, say, listen = make_io(["Yes.", ""])
    commands = []
    reply = system.shutdown(say, listen, run=lambda cmd, check: commands.append(cmd))
    assert said == ["Shut down now? Say yes or no.", "Shutting down in 5 seconds. Say cancel to stop."]
    assert commands == [["shutdown", "/s", "/t", "5"]]
    assert reply == "Goodbye."


def test_shutdown_cancelled():
    said, say, listen = make_io(["yes", "cancel"])
    commands = []
    reply = system.shutdown(say, listen, run=lambda cmd, check: commands.append(cmd))
    assert commands == [["shutdown", "/s", "/t", "5"], ["shutdown", "/a"]]
    assert reply == "Cancelled."


def test_shutdown_now_starts_five_second_countdown():
    commands = []
    reply = system.shutdown_now(run=lambda cmd, check: commands.append(cmd))
    assert commands == [["shutdown", "/s", "/t", "5"]]
    assert "5 seconds" in reply


def test_cancel_shutdown():
    commands = []
    assert system.cancel_shutdown(run=lambda cmd, check: commands.append(cmd)) == "Shutdown cancelled."
    assert commands == [["shutdown", "/a"]]


def test_shutdown_declined():
    said, say, listen = make_io(["no thanks"])
    commands = []
    reply = system.shutdown(say, listen, run=lambda cmd, check: commands.append(cmd))
    assert commands == []
    assert reply == "Okay, I won't."

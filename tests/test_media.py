from types import SimpleNamespace

from nuero.media import other_sound_playing


def session(pid, peak):
    return SimpleNamespace(pid=pid, peak=lambda: peak)


def test_another_app_making_sound_counts():
    # Real log (27 Oct): a Korean/Hindi video woke Nuero and Gemini answered it.
    assert other_sound_playing(own_pid=100, sessions=lambda: [session(100, 0.0), session(200, 0.3)], gap=0)


def test_nuero_s_own_voice_and_silence_do_not_count():
    assert not other_sound_playing(own_pid=100, sessions=lambda: [session(100, 0.9), session(200, 0.0)], gap=0)
    assert not other_sound_playing(own_pid=100, sessions=lambda: [session(0, 0.5)], gap=0)  # Windows' own beeps


def test_meter_failure_means_no_sound():
    def broken():
        raise OSError("no audio device")

    assert not other_sound_playing(own_pid=100, sessions=broken, gap=0)

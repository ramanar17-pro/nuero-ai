"""Is another app (a video, a game, YouTube) making sound right now?

The mic hears the laptop's own speakers, and voices in a video can sound like "Hey Nuero" and even
score like the owner's voice (real log, 27 Oct: Nuero woke up and answered a Korean drama).
"""
import logging
import os
import time
from types import SimpleNamespace

log = logging.getLogger(__name__)

PLAYING_PEAK = 0.02  # louder than this (0..1) counts as sound


def _sessions():
    import comtypes
    from pycaw.pycaw import AudioUtilities, IAudioMeterInformation

    comtypes.CoInitialize()  # this may run on any thread
    found = []
    for s in AudioUtilities.GetAllSessions():
        meter = s._ctl.QueryInterface(IAudioMeterInformation)
        found.append(SimpleNamespace(pid=s.ProcessId, peak=meter.GetPeakValue))
    return found


def other_sound_playing(own_pid: int = os.getpid(), sessions=_sessions, samples: int = 3, gap: float = 0.05) -> bool:
    """True if an app other than Nuero (and other than Windows' own beeps) is making sound."""
    try:
        apps = [s for s in sessions() if s.pid not in (0, own_pid)]
        for i in range(samples):
            if any(s.peak() > PLAYING_PEAK for s in apps):
                return True
            if i + 1 < samples:
                time.sleep(gap)
    except Exception:
        log.debug("Couldn't read the sound meters", exc_info=True)
    return False

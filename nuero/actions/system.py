"""System controls: volume, brightness, and a confirmed shutdown."""
import logging
import subprocess

import comtypes
import screen_brightness_control as sbc

log = logging.getLogger(__name__)

STEP = 10
_YES_WORDS = {"yes", "yeah", "yep", "sure", "ok", "okay"}


def _clamp(value: float) -> int:
    return max(0, min(100, int(round(value))))


def _endpoint():
    from pycaw.pycaw import AudioUtilities, IAudioEndpointVolume

    comtypes.CoInitialize()
    speakers = AudioUtilities.GetSpeakers()
    endpoint = getattr(speakers, "EndpointVolume", None)
    if endpoint is not None:
        return endpoint
    from ctypes import POINTER, cast

    interface = speakers.Activate(IAudioEndpointVolume._iid_, comtypes.CLSCTX_ALL, None)
    return cast(interface, POINTER(IAudioEndpointVolume))


def set_volume(level=None, change=None, endpoint=None) -> str:
    if level is None and change not in ("up", "down", "mute", "unmute"):
        return "Tell me a volume level, or say up or down."
    endpoint = endpoint or _endpoint()
    if change == "mute":
        endpoint.SetMute(1, None)
        return "Muted."
    if change == "unmute":
        endpoint.SetMute(0, None)
        return "Unmuted."
    current = round(endpoint.GetMasterVolumeLevelScalar() * 100)
    if level is not None:
        target = _clamp(level)
    else:
        target = _clamp(current + STEP if change == "up" else current - STEP)
    endpoint.SetMute(0, None)
    endpoint.SetMasterVolumeLevelScalar(target / 100, None)
    return f"Volume {target}."


def set_brightness(level=None, change=None, sbc_module=sbc) -> str:
    if level is None and change not in ("up", "down"):
        return "Tell me a brightness level, or say up or down."
    try:
        current = int(sbc_module.get_brightness(display=0)[0])
        if level is not None:
            target = _clamp(level)
        else:
            target = _clamp(current + STEP if change == "up" else current - STEP)
        sbc_module.set_brightness(target, display=0)
    except Exception:
        log.warning("Brightness change failed", exc_info=True)
        return "I can't change brightness on this screen."
    return f"Brightness {target}."


def _is_yes(reply: str) -> bool:
    words = reply.lower().replace(",", " ").replace(".", " ").replace("!", " ").split()
    return bool(words) and words[0] in _YES_WORDS


def shutdown_now(run=subprocess.run) -> str:
    """For live conversations, where Gemini has already asked the owner to confirm."""
    run(["shutdown", "/s", "/t", "5"], check=False)
    return "Shutting down in 5 seconds. Say cancel to stop."


def cancel_shutdown(run=subprocess.run) -> str:
    run(["shutdown", "/a"], check=False)
    return "Shutdown cancelled."


def shutdown(say, listen, run=subprocess.run) -> str:
    say("Shut down now? Say yes or no.")
    if not _is_yes(listen()):
        return "Okay, I won't."
    say("Shutting down in 5 seconds. Say cancel to stop.")
    run(["shutdown", "/s", "/t", "5"], check=False)
    reply = listen().lower()
    if "cancel" in reply or "stop" in reply:
        run(["shutdown", "/a"], check=False)
        return "Cancelled."
    return "Goodbye."

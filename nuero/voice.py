"""Speaks replies with a natural Edge voice, falling back to the built-in Windows voice."""
import asyncio
import logging
import os
import tempfile
import time

os.environ.setdefault("PYGAME_HIDE_SUPPORT_PROMPT", "1")

log = logging.getLogger(__name__)


async def _edge_save(text: str, voice: str, path: str) -> None:
    import edge_tts

    await edge_tts.Communicate(text, voice).save(path)


def edge_tts_to_file(text: str, voice: str, path: str) -> None:
    asyncio.run(_edge_save(text, voice, path))


def play_mp3(path: str) -> None:
    import pygame

    if not pygame.mixer.get_init():
        pygame.mixer.init()
    pygame.mixer.music.load(path)
    pygame.mixer.music.play()
    while pygame.mixer.music.get_busy():
        time.sleep(0.05)
    pygame.mixer.music.unload()


def pick_male_voice(voices) -> str | None:
    """Windows' built-in male voice (David), so every Nuero voice is male."""
    for v in voices:
        if "david" in (v.name or "").lower():
            return v.id
    return None


def sapi_say(text: str) -> None:
    import comtypes
    import pyttsx3

    comtypes.CoInitialize()
    engine = pyttsx3.init()
    male = pick_male_voice(engine.getProperty("voices"))
    if male:
        engine.setProperty("voice", male)
    engine.say(text)
    engine.runAndWait()


class Speaker:
    def __init__(self, voice: str, synth=edge_tts_to_file, play=play_mp3, fallback=sapi_say):
        self._voice = voice
        self._synth = synth
        self._play = play
        self._fallback = fallback

    def say(self, text: str) -> None:
        if not text:
            return
        fd, path = tempfile.mkstemp(suffix=".mp3")
        os.close(fd)
        try:
            self._synth(text, self._voice, path)
            self._play(path)
        except Exception:
            log.warning("Edge voice failed, using Windows voice", exc_info=True)
            self._fallback(text)
        finally:
            try:
                os.remove(path)
            except OSError:
                pass

    def warm_up(self) -> None:
        """Make one throwaway clip so the first real reply starts ~1 s sooner."""
        fd, path = tempfile.mkstemp(suffix=".mp3")
        os.close(fd)
        try:
            self._synth("Ready.", self._voice, path)
        except Exception:
            log.info("Voice warm-up failed", exc_info=True)
        finally:
            try:
                os.remove(path)
            except OSError:
                pass

    def say_offline(self, text: str) -> None:
        self._fallback(text)

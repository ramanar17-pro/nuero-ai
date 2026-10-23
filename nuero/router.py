"""Handles simple commands on the laptop, without Gemini: instant, never "busy", works offline.

Anything it isn't sure about returns None and goes to Gemini as before.
Patterns use search(), not match(), so a misheard wake word in front ("Hey new arrow, ...") is ignored.
"""
import re

from nuero.actions import apps, files
from nuero.brain import Decision

SITES = {
    "youtube": "https://www.youtube.com",
    "gmail": "https://mail.google.com",
    "google": "https://www.google.com",
}

_SHUTDOWN = re.compile(r"(?:^| )shut ?down(?: the| my)?(?: laptop| computer| pc| system)?$")
_VOLUME_LEVEL = re.compile(r"(?:^| )(?:set )?(?:the )?volume (?:to )?(\d{1,3})(?: percent)?$")
_BRIGHTNESS_LEVEL = re.compile(r"(?:^| )(?:set )?(?:the )?(?:screen )?brightness (?:to )?(\d{1,3})(?: percent)?$")
_UNMUTE = re.compile(r"(?:^| )unmute(?: the)?(?: volume| sound)?$")
_MUTE = re.compile(r"(?:^| )mute(?: the)?(?: volume| sound)?$")
_VOLUME_UP = re.compile(r"(?:volume up|louder|(?:turn|increase|raise) (?:the )?volume(?: up)?|turn it up)$")
_VOLUME_DOWN = re.compile(
    r"(?:volume down|quieter|softer|(?:decrease|lower|reduce) (?:the )?volume|turn (?:the )?volume down|turn it down)$"
)
_BRIGHTNESS_UP = re.compile(r"(?:brightness up|brighter|(?:increase|raise) (?:the )?brightness)$")
_BRIGHTNESS_DOWN = re.compile(r"(?:brightness down|darker|dimmer|(?:decrease|lower|reduce) (?:the )?brightness)$")
_PLAY = re.compile(r"(?:^| )play (.+?)(?: on youtube)?$")
_FIND = re.compile(r"(?:^| )find (?:my |the )?(?:file )?(?:called |named )?(.+)$")
_OPEN = re.compile(r"(?:^| )(?:open|launch|start)(?: up)? (?:the |my )?(.+?)(?: app| application| folder)?$")
_CLOSE = re.compile(r"(?:^| )close (?:the |my )?(.+?)(?: app| application| tab| window| website)?$")
_SEARCH = re.compile(r"(?:^| )(?:search(?: google)?(?: for)?|google(?: search)?(?: for)?) (.+)$")


_TURN_OFF_MAX_WORDS = 6  # room for a misheard wake word, e.g. "Hey new arrow, turn off."


def is_turn_off_command(text: str) -> bool:
    """"turn off" at the very end hides the orb; "turn off the volume" is a normal command."""
    words = re.sub(r"[^a-z ]", " ", text.lower()).split()
    return 2 <= len(words) <= _TURN_OFF_MAX_WORDS and words[-2:] == ["turn", "off"]


def _normalize(text: str) -> str:
    text = re.sub(r"[^a-z0-9' ]", " ", text.lower())
    text = " ".join(text.split())
    text = re.sub(r"^please | please$", "", text)
    return text


def _installed(name: str) -> bool:
    # No spelling guesses here: "resume" must not count as the "README" shortcut.
    return apps.best_match(name, apps.list_shortcuts(apps.start_menu_dirs()), fuzzy=False) is not None


def _call(action: str, **args) -> Decision:
    return Decision("call", name=action, args=args)


def route(text: str, app_exists=_installed) -> Decision | None:
    t = _normalize(text)
    if not t:
        return None
    if _SHUTDOWN.search(t):
        return _call("shutdown")
    if m := _VOLUME_LEVEL.search(t):
        return _call("set_volume", level=int(m.group(1)))
    if m := _BRIGHTNESS_LEVEL.search(t):
        return _call("set_brightness", level=int(m.group(1)))
    if _UNMUTE.search(t):
        return _call("set_volume", change="unmute")
    if _MUTE.search(t):
        return _call("set_volume", change="mute")
    if _VOLUME_UP.search(t):
        return _call("set_volume", change="up")
    if _VOLUME_DOWN.search(t):
        return _call("set_volume", change="down")
    if _BRIGHTNESS_UP.search(t):
        return _call("set_brightness", change="up")
    if _BRIGHTNESS_DOWN.search(t):
        return _call("set_brightness", change="down")
    if m := _PLAY.search(t):
        return _call("play_youtube", query=m.group(1))
    if m := _CLOSE.search(t):
        target = m.group(1)
        return _call("close_website" if target in SITES else "close_app", name=target)
    if m := _FIND.search(t):
        return _call("find_file", name=m.group(1))
    if m := _OPEN.search(t):
        target = m.group(1)
        if folder := files.canonical_folder(target):
            return _call("open_folder", name=folder)
        if target in SITES:
            return _call("open_website", url=SITES[target])
        if app_exists(target):
            return _call("open_app", name=target)
        return None  # e.g. "open my resume": let Gemini decide
    if m := _SEARCH.search(t):
        return _call("google_search", query=m.group(1))
    return None

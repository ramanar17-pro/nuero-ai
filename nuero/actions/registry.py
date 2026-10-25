"""The fixed list of actions the AI may use, and the dispatcher that runs them."""
import logging
from dataclasses import dataclass
from datetime import datetime
from typing import Callable

from nuero.actions import apps, closing, files, gmail, system, weather, web, writing
from nuero.config import load_settings
from nuero.errors import MicrophoneError, OfflineError
from nuero.memory import when_text

log = logging.getLogger(__name__)

_memory = None  # Nuero's memory, set by main.py


def use_memory(memory) -> None:
    global _memory
    _memory = memory


def _remember(text: str) -> str:
    if _memory is None:
        return "My memory isn't set up."
    _memory.remember(text)
    return f"Okay, I'll remember that {text}."


def _set_reminder(text: str, when: str) -> str:
    if _memory is None:
        return "My memory isn't set up."
    try:
        moment = datetime.fromisoformat(when)
    except (TypeError, ValueError):
        return "Sorry, I couldn't understand that time."
    try:
        _memory.remind(text, moment)
    except ValueError as e:
        return f"That time, {e}"
    return f"Okay, I'll remind you on {when_text(moment)} to {text}."


def _recall() -> str:
    return _memory.summary() if _memory is not None else "My memory isn't set up."


@dataclass
class ActionContext:
    say: Callable[[str], None]
    listen: Callable[[], str]
    target_window: int | None
    answer: Callable[[str], str]


def _string(description: str) -> dict:
    return {"type": "STRING", "description": description}


DECLARATIONS = [
    {
        "name": "open_app",
        "description": "Open an installed Windows app by name.",
        "parameters": {
            "type": "OBJECT",
            "properties": {"name": _string("Full app name, e.g. 'Google Chrome', 'Visual Studio Code', 'Notepad'.")},
            "required": ["name"],
        },
    },
    {
        "name": "close_app",
        "description": "Close an open Windows app, like clicking its X (it may ask to save).",
        "parameters": {
            "type": "OBJECT",
            "properties": {"name": _string("App name, e.g. 'Notepad', 'Google Chrome', 'VS Code'.")},
            "required": ["name"],
        },
    },
    {
        "name": "close_website",
        "description": "Close the Chrome tab showing a website, e.g. YouTube or Gmail.",
        "parameters": {
            "type": "OBJECT",
            "properties": {"name": _string("Website name as it appears in the tab, e.g. 'YouTube', 'Gmail'.")},
            "required": ["name"],
        },
    },
    {
        "name": "remember_note",
        "description": "Remember something for the owner in Nuero's folder (a note, not tied to a time).",
        "parameters": {"type": "OBJECT", "properties": {"text": _string("What to remember.")}, "required": ["text"]},
    },
    {
        "name": "set_reminder",
        "description": "Remind the owner of something at a time. Nuero will say it out loud when the time comes.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "text": _string("What to remind them about, e.g. 'write the test'."),
                "when": _string("Local date and time, ISO format, e.g. 2026-10-26T07:00."),
            },
            "required": ["text", "when"],
        },
    },
    {
        "name": "recall_memory",
        "description": "Read back the notes and upcoming reminders Nuero is remembering.",
    },
    {
        "name": "get_weather",
        "description": "Get current weather and the 7-day forecast silently (no browser), to answer out loud.",
        "parameters": {
            "type": "OBJECT",
            "properties": {"place": _string("City or town; empty for the owner's home city.")},
        },
    },
    {
        "name": "google_search",
        "description": "Search Google in the browser and show the results.",
        "parameters": {"type": "OBJECT", "properties": {"query": _string("What to search for.")}, "required": ["query"]},
    },
    {
        "name": "open_website",
        "description": "Open a website in the browser.",
        "parameters": {
            "type": "OBJECT",
            "properties": {"url": _string("Full URL starting with https://, e.g. https://mail.google.com")},
            "required": ["url"],
        },
    },
    {
        "name": "play_youtube",
        "description": "Find a song or video on YouTube and play it.",
        "parameters": {"type": "OBJECT", "properties": {"query": _string("Song or video to play.")}, "required": ["query"]},
    },
    {
        "name": "set_volume",
        "description": "Change the system volume. Give either level or change.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "level": {"type": "INTEGER", "description": "Volume from 0 to 100."},
                "change": {"type": "STRING", "enum": ["up", "down", "mute", "unmute"]},
            },
        },
    },
    {
        "name": "set_brightness",
        "description": "Change the screen brightness. Give either level or change.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "level": {"type": "INTEGER", "description": "Brightness from 0 to 100."},
                "change": {"type": "STRING", "enum": ["up", "down"]},
            },
        },
    },
    {
        "name": "shutdown",
        "description": "Shut down the laptop. Nuero asks the owner to confirm first.",
    },
    {
        "name": "write_text",
        "description": "Write text (an email, message, note or paragraph) and type it into the window the owner is using.",
        "parameters": {
            "type": "OBJECT",
            "properties": {"text": _string("The complete finished text to type.")},
            "required": ["text"],
        },
    },
    {
        "name": "send_email",
        "description": "Send an email with Gmail. Only call after reading it back and the owner said yes.",
        "parameters": {
            "type": "OBJECT",
            "properties": {
                "to": _string("The recipient's name as the owner said it (e.g. 'Manikandan ST'), or an email address."),
                "subject": _string("The subject; empty if the owner wants none."),
                "body": _string("The message, as the owner asked for it."),
            },
            "required": ["to", "body"],
        },
    },
    {
        "name": "open_folder",
        "description": "Open a standard folder in File Explorer.",
        "parameters": {
            "type": "OBJECT",
            "properties": {"name": _string("One of Desktop, Documents, Downloads, Pictures, Music, Videos.")},
            "required": ["name"],
        },
    },
    {
        "name": "find_file",
        "description": "Find a file by name in Desktop, Documents and Downloads, and open it.",
        "parameters": {
            "type": "OBJECT",
            "properties": {"name": _string("Words from the file name, e.g. 'resume'.")},
            "required": ["name"],
        },
    },
    {
        "name": "answer_question",
        "description": "Answer a question out loud, looking up live facts (news, sports, weather, prices) on Google when needed.",
        "parameters": {"type": "OBJECT", "properties": {"question": _string("The owner's question.")}, "required": ["question"]},
    },
]

HANDLERS: dict[str, Callable[[dict, ActionContext], str]] = {
    "open_app": lambda a, ctx: apps.open_app(a["name"]),
    "close_app": lambda a, ctx: closing.close_app(a["name"]),
    "close_website": lambda a, ctx: closing.close_website(a["name"]),
    "remember_note": lambda a, ctx: _remember(a["text"]),
    "set_reminder": lambda a, ctx: _set_reminder(a["text"], a["when"]),
    "recall_memory": lambda a, ctx: _recall(),
    "get_weather": lambda a, ctx: weather.get_weather(a.get("place", ""), home=load_settings().home_city),
    "google_search": lambda a, ctx: web.google_search(a["query"]),
    "open_website": lambda a, ctx: web.open_website(a["url"]),
    "play_youtube": lambda a, ctx: web.play_youtube(a["query"]),
    "set_volume": lambda a, ctx: system.set_volume(a.get("level"), a.get("change")),
    "set_brightness": lambda a, ctx: system.set_brightness(a.get("level"), a.get("change")),
    "shutdown": lambda a, ctx: system.shutdown(ctx.say, ctx.listen),
    "write_text": lambda a, ctx: writing.write_text(a["text"], ctx.target_window),
    "send_email": lambda a, ctx: gmail.send_email(a["to"], a.get("subject", ""), a.get("body", "")),
    "open_folder": lambda a, ctx: files.open_folder(a["name"]),
    "find_file": lambda a, ctx: files.find_file(a["name"]),
    "answer_question": lambda a, ctx: ctx.answer(a["question"]),
}


def dispatch(name: str, args: dict | None, ctx: ActionContext) -> str:
    handler = HANDLERS.get(name)
    if handler is None:
        return "Sorry, I can't do that yet."
    try:
        return handler(args or {}, ctx)
    except (OfflineError, MicrophoneError):
        raise
    except Exception:
        log.exception("Action %s failed", name)
        return f"Sorry, something went wrong while trying to {name.replace('_', ' ')}."

"""Send an email through Gmail in the browser, typed visibly like a person would.

Opens an empty compose window, types the recipient (Gmail suggests the contact; Enter picks it),
Tab to Subject, Tab to the message, then Ctrl+Enter (Gmail's Send shortcut).
"""
import re
import time

import pyautogui
import pyperclip
import win32gui

from nuero.actions import web

COMPOSE_URL = "https://mail.google.com/mail/?view=cm&fs=1&tf=1"
TYPING_INTERVAL = 0.04  # seconds per letter: fast, but you can watch it type
_PLAIN = re.compile(r"[\x20-\x7e]+")  # characters the keyboard can type directly


def _title() -> str:
    return win32gui.GetWindowText(win32gui.GetForegroundWindow())


def _wait_for_compose(timeout: float) -> bool:
    """Wait until the compose window itself is in front (an inbox tab doesn't count)."""
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        if "Compose" in _title():
            return True
        time.sleep(0.3)
    return False


def _wait_for_sent(timeout: float) -> bool:
    """After sending, Gmail leaves the compose window."""
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        if "Compose" not in _title():
            return True
        time.sleep(0.3)
    return False


def _paste(text: str) -> None:
    pyperclip.copy(text)
    pyautogui.hotkey("ctrl", "v")


def type_like_a_person(text: str, write=pyautogui.write, paste=_paste) -> None:
    """Type letter by letter; characters the keyboard can't type (e.g. Tamil) are pasted."""
    pos = 0
    for match in _PLAIN.finditer(text):
        if match.start() > pos:
            paste(text[pos:match.start()])
        write(match.group(), interval=TYPING_INTERVAL)
        pos = match.end()
    if pos < len(text):
        paste(text[pos:])


def send_email(to: str, subject: str = "", body: str = "", open_url=web.open_url,
               wait_for_compose=_wait_for_compose, wait_for_sent=_wait_for_sent,
               type_text=type_like_a_person, press=pyautogui.hotkey, sleep=time.sleep) -> str:
    to = to.strip()
    if not to:
        return "Who should I send it to?"
    open_url(COMPOSE_URL)
    if not wait_for_compose(25):
        return "Gmail's compose window didn't open. Make sure you're signed in to Gmail in Edge."
    sleep(2.5)  # let the compose box finish loading; the cursor starts in "To"
    type_text(to)
    sleep(2.5)  # Gmail searches contacts and past emails
    press("enter")
    sleep(0.5)
    press("tab")
    if subject:
        type_text(subject)
    press("tab")
    sleep(0.3)
    type_text(body)
    sleep(0.5)
    press("ctrl", "enter")
    if not wait_for_sent(10):
        return f"I typed the email and pressed Send, but I couldn't confirm it went to {to}. Please check Gmail."
    return f"Sent the email to {to}."

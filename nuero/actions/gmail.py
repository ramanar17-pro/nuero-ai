"""Send an email through Gmail in Chrome, where the owner is already signed in.

Opens Gmail's compose window with subject and body filled in, types the recipient's name into
To (Gmail searches contacts and past emails), picks the top suggestion and presses Ctrl+Enter.
"""
import re
import time
import urllib.parse

import pyautogui
import pyperclip
import win32gui

from nuero.actions import web

COMPOSE = "https://mail.google.com/mail/"
_ADDRESS = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")


def compose_url(to: str, subject: str, body: str) -> str:
    params = {"view": "cm", "fs": "1", "tf": "1", "su": subject, "body": body}
    if _ADDRESS.match(to.strip()):
        params["to"] = to.strip()
    return COMPOSE + "?" + urllib.parse.urlencode({k: v for k, v in params.items() if v})


def _wait_for_gmail(timeout: float) -> bool:
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        title = win32gui.GetWindowText(win32gui.GetForegroundWindow())
        if "Gmail" in title or "Compose" in title:
            return True
        time.sleep(0.3)
    return False


def _type(text: str) -> None:
    pyperclip.copy(text)
    pyautogui.hotkey("ctrl", "v")


def _press(*keys: str) -> None:
    pyautogui.hotkey(*keys)


def send_email(to: str, subject: str = "", body: str = "", open_url=web.open_url,
               wait_for_gmail=_wait_for_gmail, type_text=_type, press=_press, sleep=time.sleep) -> str:
    to = to.strip()
    if not to:
        return "Who should I send it to?"
    open_url(compose_url(to, subject, body))
    if not wait_for_gmail(20):
        return "Gmail didn't open. Make sure Chrome is signed in to Gmail."
    sleep(2.5)  # let the compose box finish loading; the cursor starts in "To"
    if not _ADDRESS.match(to):
        type_text(to)
        sleep(2.0)  # Gmail searches contacts and past emails
        press("enter")
        sleep(0.5)
    press("ctrl", "enter")
    sleep(2.0)
    return f"I've sent the email to {to}."

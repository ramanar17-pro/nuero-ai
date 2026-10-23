"""Type AI-written text into the window the owner was using."""
import time

import pyautogui
import pyperclip
import win32gui

_NO_TARGET_CLASSES = {"Progman", "WorkerW", "Shell_TrayWnd", "Shell_SecondaryTrayWnd"}


def capture_foreground() -> int | None:
    return win32gui.GetForegroundWindow() or None


def is_text_target(hwnd, get_class=win32gui.GetClassName) -> bool:
    if not hwnd:
        return False
    try:
        return get_class(hwnd) not in _NO_TARGET_CLASSES
    except Exception:
        return False


def _focus(hwnd: int) -> None:
    try:
        win32gui.SetForegroundWindow(hwnd)
    except Exception:
        pass
    time.sleep(0.15)


def _paste() -> None:
    pyautogui.hotkey("ctrl", "v")


def write_text(
    text: str,
    target_window,
    copy=pyperclip.copy,
    focus=_focus,
    paste=_paste,
    get_class=win32gui.GetClassName,
) -> str:
    copy(text)
    if not is_text_target(target_window, get_class):
        return "I copied it, paste it where you want."
    focus(target_window)
    paste()
    return "Done, I wrote it."

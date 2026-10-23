"""Close apps (politely, like clicking X, so they can ask to save) and single Chrome tabs."""
import time
from dataclasses import dataclass
from pathlib import Path

import pyautogui
import win32api
import win32con
import win32gui
import win32process

# What people say -> the program's file name (without .exe)
ALIASES = {
    "google chrome": "chrome",
    "vs code": "code",
    "vscode": "code",
    "visual studio code": "code",
    "file explorer": "explorer",
    "files": "explorer",
    "word": "winword",
    "microsoft word": "winword",
    "powerpoint": "powerpnt",
    "calculator": "calculatorapp",
}
_NEVER_CLOSE = {"Progman", "WorkerW", "Shell_TrayWnd", "Shell_SecondaryTrayWnd"}  # desktop and taskbar
BROWSERS = {"msedge", "chrome"}
_MAX_TABS = 40


@dataclass
class Window:
    hwnd: int
    title: str
    exe: str
    cls: str


def _exe_name(hwnd: int) -> str:
    try:
        _, pid = win32process.GetWindowThreadProcessId(hwnd)
        handle = win32api.OpenProcess(0x1000, False, pid)  # PROCESS_QUERY_LIMITED_INFORMATION
        try:
            return Path(win32process.GetModuleFileNameEx(handle, 0)).stem.lower()
        finally:
            win32api.CloseHandle(handle)
    except Exception:
        return ""


def open_windows() -> list[Window]:
    found = []

    def visit(hwnd, _):
        title = win32gui.GetWindowText(hwnd)
        if win32gui.IsWindowVisible(hwnd) and title:
            found.append(Window(hwnd, title, _exe_name(hwnd), win32gui.GetClassName(hwnd)))

    win32gui.EnumWindows(visit, None)
    return found


def _post_close(hwnd: int) -> None:
    win32gui.PostMessage(hwnd, win32con.WM_CLOSE, 0, 0)


def _means_browser(spoken: str, target: str) -> bool:
    return target in BROWSERS or "browser" in spoken or "edge" in spoken


def close_app(name: str, windows=open_windows, post_close=_post_close) -> str:
    spoken = " ".join(name.lower().split())
    target = ALIASES.get(spoken, spoken).replace(" ", "")
    candidates = [w for w in windows() if w.cls not in _NEVER_CLOSE and w.exe != "pythonw"]
    matches = [w for w in candidates if w.exe == target] or [
        w for w in candidates if spoken in w.title.lower()
    ]
    if not matches and _means_browser(spoken, target):
        # "Close Chrome" while the tabs are actually in Edge (or the other way round): close the open browser.
        matches = [w for w in candidates if w.exe in BROWSERS]
    if not matches:
        return f"I couldn't find an open app called {name}."
    for w in matches:
        post_close(w.hwnd)
    return f"Closed {name}."


def _browser_windows() -> list[int]:
    return [w.hwnd for w in open_windows() if w.exe in BROWSERS]


def _focus(hwnd: int) -> None:
    try:
        win32gui.ShowWindow(hwnd, win32con.SW_RESTORE)
        win32gui.SetForegroundWindow(hwnd)
    except Exception:
        pass


def close_website(name: str, chrome_windows=_browser_windows, focus=_focus, title=win32gui.GetWindowText,
                  press=pyautogui.hotkey, sleep=time.sleep) -> str:
    """Look through the browser's tabs (Ctrl+Tab) for the site and close just that tab (Ctrl+W)."""
    windows = chrome_windows()
    if not windows:
        return "The browser isn't open."
    wanted = name.lower().strip()
    for hwnd in windows:
        focus(hwnd)
        sleep(0.3)
        first = title(hwnd)
        for _ in range(_MAX_TABS):
            if wanted in title(hwnd).lower():
                press("ctrl", "w")
                return f"Closed the {name} tab."
            press("ctrl", "tab")
            sleep(0.15)
            if title(hwnd) == first:  # back where we started: not in this window
                break
    return f"I couldn't find a {name} tab."

from types import SimpleNamespace

from nuero.actions import closing


def win(hwnd, title, exe, cls="AppWindow"):
    return SimpleNamespace(hwnd=hwnd, title=title, exe=exe, cls=cls)


WINDOWS = [
    win(1, "notes.txt - Notepad", "notepad"),
    win(2, "Believer - YouTube - Google Chrome", "chrome"),
    win(3, "Program Manager", "explorer", cls="Progman"),
    win(4, "Downloads", "explorer", cls="CabinetWClass"),
    win(5, "main.py - Nuero Ai - Visual Studio Code", "code"),
]


def close(name):
    closed = []
    reply = closing.close_app(name, windows=lambda: WINDOWS, post_close=closed.append)
    return reply, closed


def test_close_app_by_program_name():
    assert close("Notepad") == ("Closed Notepad.", [1])


def test_close_app_aliases():
    assert close("VS Code")[1] == [5]
    assert close("Google Chrome")[1] == [2]


def test_close_file_explorer_never_touches_the_desktop():
    assert close("file explorer")[1] == [4]


def test_closing_a_browser_closes_whichever_one_is_open():
    # Real log: the search tabs were in Edge, but Live kept asking to close "Google Chrome".
    windows = [win(9, "Weather - Microsoft Edge", "msedge"), win(1, "notes.txt - Notepad", "notepad")]
    for spoken in ("Google Chrome", "browser", "the browser window"):
        closed = []
        closing.close_app(spoken, windows=lambda: windows, post_close=closed.append)
        assert closed == [9], spoken


def test_close_unknown_app():
    reply, closed = close("photoshop")
    assert closed == []
    assert reply == "I couldn't find an open app called photoshop."


class FakeChrome:
    """Tabs in one Chrome window; Ctrl+Tab moves to the next, Ctrl+W closes the active one."""

    def __init__(self, tabs):
        self.tabs = list(tabs)
        self.active = 0
        self.keys = []

    def title(self):
        return f"{self.tabs[self.active]} - Google Chrome" if self.tabs else ""

    def press(self, *keys):
        self.keys.append(keys)
        if keys == ("ctrl", "tab"):
            self.active = (self.active + 1) % len(self.tabs)
        elif keys == ("ctrl", "w"):
            self.tabs.pop(self.active)
            self.active = min(self.active, len(self.tabs) - 1)


def close_site(name, chrome):
    return closing.close_website(
        name, chrome_windows=lambda: [7], focus=lambda hwnd: None, title=lambda hwnd: chrome.title(),
        press=chrome.press, sleep=lambda s: None,
    )


def test_close_website_finds_its_tab_and_closes_only_that():
    chrome = FakeChrome(["Inbox - Gmail", "Believer - YouTube", "Google"])
    assert close_site("YouTube", chrome) == "Closed the YouTube tab."
    assert chrome.tabs == ["Inbox - Gmail", "Google"]


def test_close_website_not_open():
    chrome = FakeChrome(["Inbox - Gmail", "Google"])
    assert close_site("YouTube", chrome) == "I couldn't find a YouTube tab."
    assert chrome.tabs == ["Inbox - Gmail", "Google"]
    assert ("ctrl", "w") not in chrome.keys


def test_close_website_without_a_browser():
    reply = closing.close_website("YouTube", chrome_windows=lambda: [], focus=None, title=None, press=None,
                                  sleep=lambda s: None)
    assert reply == "The browser isn't open."


def test_browser_windows_include_edge():
    assert {"msedge", "chrome"} <= closing.BROWSERS

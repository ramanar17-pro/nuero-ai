"""Browser actions: Google search, open a website, play a YouTube video."""
import os
import re
import subprocess
import urllib.parse
import urllib.request
import webbrowser
from pathlib import Path

# Edge first: it is the owner's default browser and where their Gmail is signed in.
BROWSER_CANDIDATES = [
    Path(os.environ.get("PROGRAMFILES(X86)", r"C:\Program Files (x86)")) / "Microsoft/Edge/Application/msedge.exe",
    Path(os.environ.get("PROGRAMFILES", r"C:\Program Files")) / "Microsoft/Edge/Application/msedge.exe",
    Path(os.environ.get("PROGRAMFILES", r"C:\Program Files")) / "Google/Chrome/Application/chrome.exe",
    Path(os.environ.get("PROGRAMFILES(X86)", r"C:\Program Files (x86)")) / "Google/Chrome/Application/chrome.exe",
    Path(os.environ.get("LOCALAPPDATA", "")) / "Google/Chrome/Application/chrome.exe",
]
_VIDEO_ID = re.compile(r'"videoId":"([\w-]{11})"')
_USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/130.0 Safari/537.36"
)


def find_browser(candidates: list[Path] | None = None) -> Path | None:
    for path in BROWSER_CANDIDATES if candidates is None else candidates:
        if path.is_file():
            return path
    return None


def open_url(url: str) -> None:
    browser = find_browser()
    if browser:
        subprocess.Popen([str(browser), url])
    else:
        webbrowser.open(url)


def fetch(url: str, timeout: float = 8) -> str:
    request = urllib.request.Request(
        url, headers={"User-Agent": _USER_AGENT, "Accept-Language": "en-US,en;q=0.9"}
    )
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return response.read().decode("utf-8", errors="replace")


def google_search(query: str) -> str:
    open_url("https://www.google.com/search?q=" + urllib.parse.quote_plus(query))
    return f"Here are the Google results for {query}."


def open_website(url: str) -> str:
    parsed = urllib.parse.urlparse(url)
    if parsed.scheme not in ("http", "https"):
        return "I can only open web addresses that start with http or https."
    open_url(url)
    return f"Opening {parsed.netloc.removeprefix('www.')}."


def extract_video_id(html: str) -> str | None:
    match = _VIDEO_ID.search(html)
    return match.group(1) if match else None


def play_youtube(query: str) -> str:
    results = "https://www.youtube.com/results?search_query=" + urllib.parse.quote_plus(query)
    try:
        video_id = extract_video_id(fetch(results))
    except OSError:
        video_id = None
    if video_id:
        open_url(f"https://www.youtube.com/watch?v={video_id}")
        return f"Playing {query} on YouTube."
    open_url(results)
    return f"I opened YouTube results for {query}."

# Nuero Voice Assistant Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build Nuero, a personal Siri-like voice assistant for Windows. It wakes on "Hey Nuero", shows an animated orb above the taskbar, checks the owner's voice, and performs one of 11 fixed actions or answers out loud.

**Architecture:** One Python 3.11 process. The Qt main thread runs the orb and the tray. A worker thread runs the voice pipeline: wake (Vosk) → ears (Google STT) → voice lock (Resemblyzer) → brain (Gemini function calling) → action → voice (edge-tts). Every part is a small module with injectable dependencies, so it can be unit-tested with fakes. `pipeline.py` is the only module that knows the order of steps.

**Tech Stack:** Python 3.11, PySide6, vosk, SpeechRecognition + PyAudio, resemblyzer (CPU torch), google-genai, edge-tts + pygame, pyttsx3, pycaw, screen-brightness-control, pywin32, pyperclip, pyautogui, pytest.

**Spec:** `docs/superpowers/specs/2026-10-22-nuero-assistant-design.md`

**Conventions for every task:**
- Shell is **PowerShell**, run from the project root `C:\Users\great\Nuero Ai`.
- Run tests with `.venv\Scripts\python -m pytest ...`.
- Commit messages end with the line `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`, passed as a second `-m`.

---

## File Structure

| File | Responsibility |
|---|---|
| `requirements.txt` | Pip dependencies (torch + resemblyzer are installed separately) |
| `pytest.ini` | Test discovery + `pythonpath = .` |
| `settings.json` | Owner preferences (spec §8) |
| `.env.example` | Template for the secret API key |
| `assets/nuero_logo.png` | Owner's logo (moved from repo root), used as the tray icon |
| `nuero/errors.py` | Shared exception types |
| `nuero/config.py` | Load `settings.json` and `.env` |
| `nuero/actions/web.py` | google_search, open_website, play_youtube |
| `nuero/actions/apps.py` | open_app |
| `nuero/actions/files.py` | open_folder, find_file |
| `nuero/actions/system.py` | set_volume, set_brightness, shutdown |
| `nuero/actions/writing.py` | write_text, capture_foreground |
| `nuero/actions/registry.py` | The 11 Gemini tool declarations + dispatch |
| `nuero/brain.py` | Gemini calls → `Decision` |
| `nuero/voicelock.py` | Voiceprint check, passkey hashing, lockout |
| `nuero/voice.py` | Speak text (edge-tts, pyttsx3 fallback) |
| `nuero/wake.py` | Wake-word detection + `strip_wake` |
| `nuero/ears.py` | Record a command, speech → text |
| `nuero/pipeline.py` | Worker loop wiring all parts |
| `nuero/orb/n_layer.py` | Glowing N, 3D coin spin |
| `nuero/orb/waves.py` | Ribbon waves, flat spin, pulse |
| `nuero/orb/window.py` | Frameless floating orb window + state handling |
| `nuero/tray.py` | Tray icon + menu |
| `main.py` | Entry point: Qt app, orb, tray, pipeline thread |
| `install.py` | One-time setup (model download, key, voice, passkey, startup shortcut) |
| `tests/…` | One test file per module |

---

### Task 1: Project setup

**Files:**
- Create: `requirements.txt`, `pytest.ini`, `settings.json`, `.env.example`, `nuero/__init__.py`, `nuero/actions/__init__.py`, `nuero/orb/__init__.py`, `tests/conftest.py`, `tests/test_imports.py`
- Move: `Nuero logo.png` → `assets/nuero_logo.png`

- [ ] **Step 1: Create the virtual environment**

```powershell
py -3.11 -m venv .venv
.venv\Scripts\python -m pip install --upgrade pip
```

Expected: `.venv\Scripts\python.exe` exists.

- [ ] **Step 2: Create `requirements.txt`**

```text
PySide6>=6.7
vosk>=0.3.45
SpeechRecognition>=3.10
PyAudio>=0.2.14
google-genai>=1.0
httpx>=0.27
edge-tts>=6.1
pygame>=2.5
pyttsx3>=2.90
pycaw>=20240210
comtypes>=1.4
screen-brightness-control>=0.23
pywin32>=306
pyperclip>=1.9
pyautogui>=0.9.54
python-dotenv>=1.0
numpy>=1.26,<2
librosa>=0.10
webrtcvad-wheels>=2.0.11
pytest>=8.0
```

(`numpy<2` keeps resemblyzer and torch compatible. `webrtcvad-wheels` provides the `webrtcvad` module that resemblyzer needs, with no C build tools required.)

- [ ] **Step 3: Create `pytest.ini`**

```ini
[pytest]
testpaths = tests
pythonpath = .
```

- [ ] **Step 4: Create the package folders and move the logo**

```powershell
New-Item -ItemType Directory -Force nuero\actions, nuero\orb, tests, assets | Out-Null
New-Item -ItemType File nuero\__init__.py, nuero\actions\__init__.py, nuero\orb\__init__.py | Out-Null
git mv "Nuero logo.png" assets/nuero_logo.png
```

- [ ] **Step 5: Create `settings.json`**

```json
{
  "voice": "en-US-AriaNeural",
  "gemini_model": "gemini-2.5-flash",
  "orb_size": 110,
  "orb_margin": 16,
  "voice_match_threshold": 0.80,
  "listen_start_timeout_s": 5,
  "listen_max_s": 15
}
```

- [ ] **Step 6: Create `.env.example`**

```text
GEMINI_API_KEY=paste-your-key-here
```

- [ ] **Step 7: Create `tests/conftest.py`**

This lets Qt tests run without showing real windows.

```python
import os

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")

import pytest


@pytest.fixture(scope="session")
def qapp():
    from PySide6.QtWidgets import QApplication

    return QApplication.instance() or QApplication([])
```

- [ ] **Step 8: Write the failing import test `tests/test_imports.py`**

```python
import importlib

import pytest

MODULES = [
    "PySide6.QtWidgets",
    "vosk",
    "speech_recognition",
    "pyaudio",
    "google.genai",
    "httpx",
    "edge_tts",
    "pygame",
    "pyttsx3",
    "pycaw.pycaw",
    "comtypes",
    "screen_brightness_control",
    "win32gui",
    "win32com.client",
    "pyperclip",
    "pyautogui",
    "dotenv",
    "numpy",
    "resemblyzer",
]


@pytest.mark.parametrize("module", MODULES)
def test_dependency_imports(module):
    importlib.import_module(module)
```

- [ ] **Step 9: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_imports.py -v`
Expected: FAIL. `pytest` itself may be missing (`No module named pytest`), or the tests fail with `ModuleNotFoundError`.

- [ ] **Step 10: Install dependencies**

```powershell
.venv\Scripts\python -m pip install -r requirements.txt
.venv\Scripts\python -m pip install torch --index-url https://download.pytorch.org/whl/cpu
.venv\Scripts\python -m pip install --no-deps resemblyzer
```

(`--no-deps` is needed because resemblyzer lists the obsolete `typing` and `webrtcvad` packages. Their replacements are already in `requirements.txt`.)

- [ ] **Step 11: Run the import test to verify it passes**

Run: `.venv\Scripts\python -m pytest tests\test_imports.py -v`
Expected: 19 passed.

- [ ] **Step 12: Commit**

```powershell
git add requirements.txt pytest.ini settings.json .env.example nuero tests assets
git commit -m "chore: project skeleton, dependencies, logo asset" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: Errors and config

**Files:**
- Create: `nuero/errors.py`, `nuero/config.py`
- Test: `tests/test_config.py`

- [ ] **Step 1: Write the failing test `tests/test_config.py`**

```python
import json

from nuero.config import Settings, load_api_key, load_settings, save_api_key


def test_missing_settings_file_gives_defaults(tmp_path):
    assert load_settings(tmp_path / "nope.json") == Settings()


def test_settings_file_overrides_and_ignores_unknown(tmp_path):
    path = tmp_path / "settings.json"
    path.write_text(
        json.dumps({"voice": "en-GB-SoniaNeural", "orb_size": 90, "bogus": 1}),
        encoding="utf-8",
    )
    settings = load_settings(path)
    assert settings.voice == "en-GB-SoniaNeural"
    assert settings.orb_size == 90
    assert settings.gemini_model == "gemini-2.5-flash"


def test_api_key_round_trip(tmp_path):
    env = tmp_path / ".env"
    save_api_key("  abc123 ", env)
    assert load_api_key(env) == "abc123"


def test_missing_or_blank_api_key_is_none(tmp_path):
    env = tmp_path / ".env"
    assert load_api_key(env) is None
    env.write_text("GEMINI_API_KEY=\n", encoding="utf-8")
    assert load_api_key(env) is None
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_config.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'nuero.config'`

- [ ] **Step 3: Create `nuero/errors.py`**

```python
"""Exceptions shared across Nuero's parts."""


class NueroError(Exception):
    """Base class for Nuero errors."""


class OfflineError(NueroError):
    """The internet (speech, Gemini or voice service) is unreachable."""


class QuotaError(NueroError):
    """Gemini free-tier limit reached."""


class ApiKeyError(NueroError):
    """Gemini API key is missing or rejected."""


class MicrophoneError(NueroError):
    """No usable microphone."""
```

- [ ] **Step 4: Create `nuero/config.py`**

```python
"""Loads owner settings (settings.json) and the secret API key (.env)."""
import json
from dataclasses import dataclass, fields
from pathlib import Path

from dotenv import dotenv_values

ROOT = Path(__file__).resolve().parent.parent


@dataclass
class Settings:
    voice: str = "en-US-AriaNeural"
    gemini_model: str = "gemini-2.5-flash"
    orb_size: int = 110
    orb_margin: int = 16
    voice_match_threshold: float = 0.80
    listen_start_timeout_s: float = 5
    listen_max_s: float = 15


def load_settings(path: Path = ROOT / "settings.json") -> Settings:
    if not path.exists():
        return Settings()
    data = json.loads(path.read_text(encoding="utf-8"))
    known = {f.name for f in fields(Settings)}
    return Settings(**{k: v for k, v in data.items() if k in known})


def load_api_key(path: Path = ROOT / ".env") -> str | None:
    if not path.exists():
        return None
    key = dotenv_values(path).get("GEMINI_API_KEY") or ""
    return key.strip() or None


def save_api_key(key: str, path: Path = ROOT / ".env") -> None:
    path.write_text(f"GEMINI_API_KEY={key.strip()}\n", encoding="utf-8")
```

- [ ] **Step 5: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_config.py -v`
Expected: 4 passed

- [ ] **Step 6: Commit**

```powershell
git add nuero/errors.py nuero/config.py tests/test_config.py
git commit -m "feat: settings and API key loading" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Web actions (Google search, website, YouTube)

**Files:**
- Create: `nuero/actions/web.py`
- Test: `tests/test_web.py`

- [ ] **Step 1: Write the failing test `tests/test_web.py`**

```python
import pytest

from nuero.actions import web


@pytest.fixture
def opened(monkeypatch):
    urls = []
    monkeypatch.setattr(web, "open_url", urls.append)
    return urls


def test_google_search_opens_encoded_url(opened):
    assert web.google_search("best laptops 2026") == "Here are the Google results for best laptops 2026."
    assert opened == ["https://www.google.com/search?q=best+laptops+2026"]


def test_open_website_accepts_https(opened):
    assert web.open_website("https://www.youtube.com") == "Opening youtube.com."
    assert opened == ["https://www.youtube.com"]


def test_open_website_rejects_other_schemes(opened):
    assert "http or https" in web.open_website("file:///C:/Windows")
    assert opened == []


def test_extract_video_id_finds_first():
    html = 'junk "videoId":"dQw4w9WgXcQ" more "videoId":"aaaaaaaaaaa"'
    assert web.extract_video_id(html) == "dQw4w9WgXcQ"


def test_extract_video_id_none_when_missing():
    assert web.extract_video_id("<html></html>") is None


def test_play_youtube_opens_watch_page(opened, monkeypatch):
    monkeypatch.setattr(web, "fetch", lambda url: '"videoId":"dQw4w9WgXcQ"')
    assert web.play_youtube("believer") == "Playing believer on YouTube."
    assert opened == ["https://www.youtube.com/watch?v=dQw4w9WgXcQ"]


def test_play_youtube_falls_back_to_results(opened, monkeypatch):
    def boom(url):
        raise OSError("no network")

    monkeypatch.setattr(web, "fetch", boom)
    assert web.play_youtube("believer") == "I opened YouTube results for believer."
    assert opened == ["https://www.youtube.com/results?search_query=believer"]


def test_find_chrome_returns_first_existing(tmp_path):
    chrome = tmp_path / "chrome.exe"
    chrome.write_text("")
    assert web.find_chrome([tmp_path / "missing.exe", chrome]) == chrome
    assert web.find_chrome([tmp_path / "missing.exe"]) is None
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_web.py -v`
Expected: FAIL with `ImportError: cannot import name 'web'`

- [ ] **Step 3: Create `nuero/actions/web.py`**

```python
"""Browser actions: Google search, open a website, play a YouTube video."""
import os
import re
import subprocess
import urllib.parse
import urllib.request
import webbrowser
from pathlib import Path

CHROME_CANDIDATES = [
    Path(os.environ.get("PROGRAMFILES", r"C:\Program Files")) / "Google/Chrome/Application/chrome.exe",
    Path(os.environ.get("PROGRAMFILES(X86)", r"C:\Program Files (x86)")) / "Google/Chrome/Application/chrome.exe",
    Path(os.environ.get("LOCALAPPDATA", "")) / "Google/Chrome/Application/chrome.exe",
]
_VIDEO_ID = re.compile(r'"videoId":"([\w-]{11})"')
_USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/130.0 Safari/537.36"
)


def find_chrome(candidates: list[Path] | None = None) -> Path | None:
    for path in CHROME_CANDIDATES if candidates is None else candidates:
        if path.is_file():
            return path
    return None


def open_url(url: str) -> None:
    chrome = find_chrome()
    if chrome:
        subprocess.Popen([str(chrome), url])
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
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_web.py -v`
Expected: 8 passed

- [ ] **Step 5: Commit**

```powershell
git add nuero/actions/web.py tests/test_web.py
git commit -m "feat: web actions (search, website, YouTube)" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Open app action

**Files:**
- Create: `nuero/actions/apps.py`
- Test: `tests/test_apps.py`

- [ ] **Step 1: Write the failing test `tests/test_apps.py`**

```python
import pytest

from nuero.actions import apps


@pytest.fixture
def menu(tmp_path):
    for rel in [
        "Google Chrome.lnk",
        "Visual Studio Code/Visual Studio Code.lnk",
        "Notepad.lnk",
        "Uninstall Foo.lnk",
        "Spotify.lnk",
    ]:
        path = tmp_path / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("")
    return [tmp_path]


@pytest.fixture
def started(monkeypatch):
    calls = []
    monkeypatch.setattr(apps.os, "startfile", calls.append)
    return calls


def test_list_shortcuts_skips_uninstallers(menu):
    names = apps.list_shortcuts(menu)
    assert "notepad" in names
    assert "uninstall foo" not in names


@pytest.mark.parametrize(
    "spoken, expected",
    [
        ("Notepad", "Notepad"),
        ("chrome", "Google Chrome"),
        ("vs code", "Visual Studio Code"),
        ("visual studio", "Visual Studio Code"),
        ("spotfy", "Spotify"),
    ],
)
def test_open_app_matches(menu, started, spoken, expected):
    assert apps.open_app(spoken, dirs=menu) == f"Opening {expected}."
    assert started[0].stem == expected


def test_open_app_unknown(menu, started):
    assert apps.open_app("photoshop", dirs=menu) == "I couldn't find an app called photoshop."
    assert started == []
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_apps.py -v`
Expected: FAIL with `ImportError: cannot import name 'apps'`

- [ ] **Step 3: Create `nuero/actions/apps.py`**

```python
"""Open installed apps by matching Start Menu shortcuts."""
import difflib
import os
from pathlib import Path

ALIASES = {
    "vs code": "visual studio code",
    "vscode": "visual studio code",
    "chrome": "google chrome",
}


def start_menu_dirs() -> list[Path]:
    return [
        Path(os.environ.get("PROGRAMDATA", r"C:\ProgramData")) / "Microsoft/Windows/Start Menu/Programs",
        Path(os.environ.get("APPDATA", "")) / "Microsoft/Windows/Start Menu/Programs",
    ]


def list_shortcuts(dirs: list[Path]) -> dict[str, Path]:
    found: dict[str, Path] = {}
    for folder in dirs:
        if not folder.is_dir():
            continue
        for shortcut in folder.rglob("*.lnk"):
            name = shortcut.stem.lower()
            if "uninstall" not in name:
                found.setdefault(name, shortcut)
    return found


def best_match(name: str, shortcuts: dict[str, Path]) -> Path | None:
    query = " ".join(name.lower().split())
    query = ALIASES.get(query, query)
    if query in shortcuts:
        return shortcuts[query]
    for matches in (lambda k: k.startswith(query), lambda k: query in k):
        hits = sorted((k for k in shortcuts if matches(k)), key=len)
        if hits:
            return shortcuts[hits[0]]
    close = difflib.get_close_matches(query, list(shortcuts), n=1, cutoff=0.6)
    return shortcuts[close[0]] if close else None


def open_app(name: str, dirs: list[Path] | None = None) -> str:
    shortcut = best_match(name, list_shortcuts(dirs or start_menu_dirs()))
    if shortcut is None:
        return f"I couldn't find an app called {name}."
    os.startfile(shortcut)
    return f"Opening {shortcut.stem}."
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_apps.py -v`
Expected: 7 passed

- [ ] **Step 5: Commit**

```powershell
git add nuero/actions/apps.py tests/test_apps.py
git commit -m "feat: open app action" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: Folder and file actions

**Files:**
- Create: `nuero/actions/files.py`
- Test: `tests/test_files.py`

- [ ] **Step 1: Write the failing test `tests/test_files.py`**

```python
import os
from pathlib import Path

import pytest

from nuero.actions import files


@pytest.fixture
def started(monkeypatch):
    calls = []
    monkeypatch.setattr(files.os, "startfile", calls.append)
    return calls


def make(root: Path, rel: str, mtime: float) -> Path:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("x")
    os.utime(path, (mtime, mtime))
    return path


def test_canonical_folder_handles_aliases():
    assert files.canonical_folder("Download") == "downloads"
    assert files.canonical_folder("  Documents ") == "documents"
    assert files.canonical_folder("banana") is None


def test_known_folder_returns_a_path():
    assert isinstance(files.known_folder("downloads"), Path)
    assert files.known_folder("banana") is None


def test_open_folder_known(started, monkeypatch, tmp_path):
    monkeypatch.setattr(files, "known_folder", lambda name: tmp_path)
    assert files.open_folder("music") == "Opening Music."
    assert started == [tmp_path]


def test_open_folder_unknown(started):
    assert files.open_folder("banana") == "I don't know a folder called banana."
    assert started == []


def test_find_file_opens_newest_full_match(tmp_path, started):
    make(tmp_path, "old/My Resume.pdf", 1000)
    newest = make(tmp_path, "Resume 2026.docx", 2000)
    make(tmp_path, "notes.txt", 3000)
    reply = files.find_file("resume", roots=[tmp_path])
    assert reply == "Opened Resume 2026.docx. I found 1 other match."
    assert started == [newest]


def test_find_file_single_match(tmp_path, started):
    make(tmp_path, "resume.pdf", 1000)
    assert files.find_file("resume", roots=[tmp_path]) == "Opened resume.pdf."


def test_find_file_requires_all_words(tmp_path, started):
    make(tmp_path, "resume.pdf", 1000)
    assert files.find_file("cover letter", roots=[tmp_path]) == "I couldn't find a file called cover letter."
    assert started == []


def test_find_file_skips_hidden_folders(tmp_path, started):
    make(tmp_path, ".git/resume.txt", 1000)
    assert files.find_file("resume", roots=[tmp_path]).startswith("I couldn't find")
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_files.py -v`
Expected: FAIL with `ImportError: cannot import name 'files'`

- [ ] **Step 3: Create `nuero/actions/files.py`**

```python
"""Open standard folders and find files by name. Never deletes or moves anything."""
import os
import winreg
from pathlib import Path
from typing import Iterator

MAX_SCAN = 20_000
_SHELL_FOLDERS_KEY = r"Software\Microsoft\Windows\CurrentVersion\Explorer\User Shell Folders"
_REGISTRY_NAMES = {
    "desktop": "Desktop",
    "documents": "Personal",
    "downloads": "{374DE290-123F-4565-9164-39C4925E467B}",
    "pictures": "My Pictures",
    "music": "My Music",
    "videos": "My Video",
}
_ALIASES = {
    "download": "downloads",
    "document": "documents",
    "my documents": "documents",
    "picture": "pictures",
    "photos": "pictures",
    "video": "videos",
}
_SKIP_DIRS = {"node_modules", "appdata", "__pycache__"}


def canonical_folder(name: str) -> str | None:
    key = " ".join(name.lower().split())
    key = _ALIASES.get(key, key)
    return key if key in _REGISTRY_NAMES else None


def known_folder(name: str) -> Path | None:
    key = canonical_folder(name)
    if key is None:
        return None
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, _SHELL_FOLDERS_KEY) as reg:
            raw, _ = winreg.QueryValueEx(reg, _REGISTRY_NAMES[key])
        return Path(os.path.expandvars(raw))
    except OSError:
        return Path.home() / key.capitalize()


def open_folder(name: str) -> str:
    key = canonical_folder(name)
    folder = known_folder(name) if key else None
    if folder is None:
        return f"I don't know a folder called {name}."
    os.startfile(folder)
    return f"Opening {key.capitalize()}."


def search_roots() -> list[Path]:
    roots = [known_folder(n) for n in ("desktop", "documents", "downloads")]
    return list(dict.fromkeys(r for r in roots if r and r.is_dir()))


def iter_files(roots: list[Path], limit: int = MAX_SCAN) -> Iterator[Path]:
    count = 0
    for root in roots:
        for dirpath, dirnames, filenames in os.walk(root):
            dirnames[:] = [
                d for d in dirnames if not d.startswith((".", "$")) and d.lower() not in _SKIP_DIRS
            ]
            for filename in filenames:
                if filename.startswith((".", "~$")):
                    continue
                yield Path(dirpath) / filename
                count += 1
                if count >= limit:
                    return


def rank_matches(name: str, candidates) -> list[Path]:
    words = name.lower().split()
    matches = [p for p in candidates if all(w in p.name.lower() for w in words)]
    matches.sort(key=lambda p: p.stat().st_mtime, reverse=True)
    return matches


def find_file(name: str, roots: list[Path] | None = None) -> str:
    matches = rank_matches(name, iter_files(roots if roots is not None else search_roots()))
    if not matches:
        return f"I couldn't find a file called {name}."
    os.startfile(matches[0])
    reply = f"Opened {matches[0].name}."
    others = len(matches) - 1
    if others:
        reply += f" I found {others} other match{'es' if others != 1 else ''}."
    return reply
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_files.py -v`
Expected: 8 passed

- [ ] **Step 5: Commit**

```powershell
git add nuero/actions/files.py tests/test_files.py
git commit -m "feat: open folder and find file actions" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: System actions (volume, brightness, shutdown)

**Files:**
- Create: `nuero/actions/system.py`
- Test: `tests/test_system.py`

- [ ] **Step 1: Write the failing test `tests/test_system.py`**

```python
import pytest

from nuero.actions import system


class FakeEndpoint:
    def __init__(self, level=0.5):
        self.level = level
        self.muted = 0

    def GetMasterVolumeLevelScalar(self):
        return self.level

    def SetMasterVolumeLevelScalar(self, value, context):
        self.level = value

    def SetMute(self, mute, context):
        self.muted = mute


@pytest.mark.parametrize(
    "level, change, start, expected, reply",
    [
        (30, None, 0.5, 0.30, "Volume 30."),
        (None, "up", 0.5, 0.60, "Volume 60."),
        (None, "down", 0.05, 0.0, "Volume 0."),
        (150, None, 0.5, 1.0, "Volume 100."),
        (40.0, None, 0.5, 0.40, "Volume 40."),
    ],
)
def test_set_volume(level, change, start, expected, reply):
    endpoint = FakeEndpoint(start)
    assert system.set_volume(level, change, endpoint=endpoint) == reply
    assert endpoint.level == pytest.approx(expected)


def test_mute_and_unmute():
    endpoint = FakeEndpoint()
    assert system.set_volume(change="mute", endpoint=endpoint) == "Muted."
    assert endpoint.muted == 1
    assert system.set_volume(change="unmute", endpoint=endpoint) == "Unmuted."
    assert endpoint.muted == 0


def test_volume_needs_level_or_change():
    assert "volume level" in system.set_volume(endpoint=FakeEndpoint())


class FakeSbc:
    def __init__(self, current=50, fail=False):
        self.current = current
        self.fail = fail

    def get_brightness(self, display=0):
        if self.fail:
            raise RuntimeError("unsupported")
        return [self.current]

    def set_brightness(self, value, display=0):
        self.current = value


def test_brightness_level():
    sbc = FakeSbc()
    assert system.set_brightness(70, sbc_module=sbc) == "Brightness 70."
    assert sbc.current == 70


def test_brightness_up_is_clamped():
    sbc = FakeSbc(current=95)
    assert system.set_brightness(change="up", sbc_module=sbc) == "Brightness 100."


def test_brightness_unsupported_screen():
    assert system.set_brightness(50, sbc_module=FakeSbc(fail=True)) == "I can't change brightness on this screen."


def make_io(replies):
    said = []
    answers = iter(replies)
    return said, said.append, lambda: next(answers)


def test_shutdown_yes_then_silence():
    said, say, listen = make_io(["Yes.", ""])
    commands = []
    reply = system.shutdown(say, listen, run=lambda cmd, check: commands.append(cmd))
    assert said == ["Shut down now? Say yes or no.", "Shutting down in 5 seconds. Say cancel to stop."]
    assert commands == [["shutdown", "/s", "/t", "5"]]
    assert reply == "Goodbye."


def test_shutdown_cancelled():
    said, say, listen = make_io(["yes", "cancel"])
    commands = []
    reply = system.shutdown(say, listen, run=lambda cmd, check: commands.append(cmd))
    assert commands == [["shutdown", "/s", "/t", "5"], ["shutdown", "/a"]]
    assert reply == "Cancelled."


def test_shutdown_declined():
    said, say, listen = make_io(["no thanks"])
    commands = []
    reply = system.shutdown(say, listen, run=lambda cmd, check: commands.append(cmd))
    assert commands == []
    assert reply == "Okay, I won't."
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_system.py -v`
Expected: FAIL with `ImportError: cannot import name 'system'`

- [ ] **Step 3: Create `nuero/actions/system.py`**

```python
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
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_system.py -v`
Expected: 13 passed

- [ ] **Step 5: Commit**

```powershell
git add nuero/actions/system.py tests/test_system.py
git commit -m "feat: volume, brightness, confirmed shutdown" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 7: Write text action

**Files:**
- Create: `nuero/actions/writing.py`
- Test: `tests/test_writing.py`

- [ ] **Step 1: Write the failing test `tests/test_writing.py`**

```python
from nuero.actions import writing


def run(target, window_class):
    copied, focused, pasted = [], [], []

    def get_class(hwnd):
        if isinstance(window_class, Exception):
            raise window_class
        return window_class

    reply = writing.write_text(
        "Hello teacher",
        target,
        copy=copied.append,
        focus=focused.append,
        paste=lambda: pasted.append(True),
        get_class=get_class,
    )
    return reply, copied, focused, pasted


def test_pastes_into_the_saved_window():
    reply, copied, focused, pasted = run(123, "Notepad")
    assert reply == "Done, I wrote it."
    assert copied == ["Hello teacher"]
    assert focused == [123]
    assert pasted == [True]


def test_desktop_target_only_copies():
    reply, copied, focused, pasted = run(123, "Progman")
    assert reply == "I copied it, paste it where you want."
    assert copied == ["Hello teacher"]
    assert focused == [] and pasted == []


def test_no_target_only_copies():
    reply, copied, focused, pasted = run(None, "Notepad")
    assert reply == "I copied it, paste it where you want."
    assert focused == []


def test_closed_window_only_copies():
    reply, _, focused, _ = run(123, OSError("invalid window handle"))
    assert reply == "I copied it, paste it where you want."
    assert focused == []
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_writing.py -v`
Expected: FAIL with `ImportError: cannot import name 'writing'`

- [ ] **Step 3: Create `nuero/actions/writing.py`**

```python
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
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_writing.py -v`
Expected: 4 passed

- [ ] **Step 5: Commit**

```powershell
git add nuero/actions/writing.py tests/test_writing.py
git commit -m "feat: write text action" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 8: Action registry (tool declarations + dispatch)

**Files:**
- Create: `nuero/actions/registry.py`
- Test: `tests/test_registry.py`

- [ ] **Step 1: Write the failing test `tests/test_registry.py`**

```python
import pytest

from nuero.actions import registry
from nuero.actions.registry import ActionContext
from nuero.errors import OfflineError


def ctx(**overrides):
    values = dict(say=lambda t: None, listen=lambda: "", target_window=None, answer=lambda q: "42")
    values.update(overrides)
    return ActionContext(**values)


def test_every_declaration_has_a_handler():
    names = [d["name"] for d in registry.DECLARATIONS]
    assert len(names) == 11
    assert sorted(names) == sorted(registry.HANDLERS)


def test_dispatch_routes_arguments(monkeypatch):
    seen = []

    def fake_set_volume(level=None, change=None):
        seen.append((level, change))
        return "Volume 40."

    monkeypatch.setattr(registry.system, "set_volume", fake_set_volume)
    assert registry.dispatch("set_volume", {"level": 40}, ctx()) == "Volume 40."
    assert seen == [(40, None)]


def test_write_text_gets_target_window(monkeypatch):
    seen = []
    monkeypatch.setattr(registry.writing, "write_text", lambda text, target: seen.append((text, target)) or "ok")
    registry.dispatch("write_text", {"text": "Hi"}, ctx(target_window=555))
    assert seen == [("Hi", 555)]


def test_answer_question_uses_context():
    assert registry.dispatch("answer_question", {"question": "q"}, ctx(answer=lambda q: f"A:{q}")) == "A:q"


def test_unknown_action():
    assert registry.dispatch("launch_rocket", {}, ctx()) == "Sorry, I can't do that yet."


def test_action_crash_is_reported(monkeypatch):
    def boom(name):
        raise RuntimeError("bad")

    monkeypatch.setattr(registry.apps, "open_app", boom)
    assert registry.dispatch("open_app", {"name": "x"}, ctx()) == "Sorry, something went wrong while trying to open app."


def test_offline_error_propagates(monkeypatch):
    def offline(name):
        raise OfflineError("down")

    monkeypatch.setattr(registry.apps, "open_app", offline)
    with pytest.raises(OfflineError):
        registry.dispatch("open_app", {"name": "x"}, ctx())
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_registry.py -v`
Expected: FAIL with `ImportError: cannot import name 'registry'`

- [ ] **Step 3: Create `nuero/actions/registry.py`**

```python
"""The fixed list of actions the AI may use, and the dispatcher that runs them."""
import logging
from dataclasses import dataclass
from typing import Callable

from nuero.actions import apps, files, system, web, writing
from nuero.errors import MicrophoneError, OfflineError

log = logging.getLogger(__name__)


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
        "name": "google_search",
        "description": "Search Google in Chrome and show the results.",
        "parameters": {"type": "OBJECT", "properties": {"query": _string("What to search for.")}, "required": ["query"]},
    },
    {
        "name": "open_website",
        "description": "Open a website in Chrome.",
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
    "google_search": lambda a, ctx: web.google_search(a["query"]),
    "open_website": lambda a, ctx: web.open_website(a["url"]),
    "play_youtube": lambda a, ctx: web.play_youtube(a["query"]),
    "set_volume": lambda a, ctx: system.set_volume(a.get("level"), a.get("change")),
    "set_brightness": lambda a, ctx: system.set_brightness(a.get("level"), a.get("change")),
    "shutdown": lambda a, ctx: system.shutdown(ctx.say, ctx.listen),
    "write_text": lambda a, ctx: writing.write_text(a["text"], ctx.target_window),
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
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_registry.py -v`
Expected: 7 passed

- [ ] **Step 5: Commit**

```powershell
git add nuero/actions/registry.py tests/test_registry.py
git commit -m "feat: action registry with Gemini tool declarations" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 9: Brain (Gemini)

**Files:**
- Create: `nuero/brain.py`
- Test: `tests/test_brain.py`

- [ ] **Step 1: Write the failing test `tests/test_brain.py`**

```python
from types import SimpleNamespace

import httpx
import pytest
from google.genai import errors

from nuero.brain import NOT_UNDERSTOOD, QUOTA_MESSAGE, Brain
from nuero.errors import ApiKeyError, OfflineError


class FakeModels:
    def __init__(self, result):
        self.result = result
        self.calls = []

    def generate_content(self, model, contents, config):
        self.calls.append((model, contents, config))
        if isinstance(self.result, Exception):
            raise self.result
        return self.result


def brain_with(result):
    models = FakeModels(result)
    return Brain(SimpleNamespace(models=models), "test-model"), models


def response(text=None, calls=None):
    return SimpleNamespace(text=text, function_calls=calls)


def test_function_call_becomes_call_decision():
    call = SimpleNamespace(name="open_app", args={"name": "Google Chrome"})
    brain, models = brain_with(response(calls=[call]))
    decision = brain.decide("open chrome")
    assert (decision.kind, decision.name, decision.args) == ("call", "open_app", {"name": "Google Chrome"})
    model, contents, config = models.calls[0]
    assert model == "test-model"
    assert contents == "open chrome"
    assert len(config.tools[0].function_declarations) == 11


def test_plain_text_becomes_reply():
    brain, _ = brain_with(response(text=" Hello there! "))
    decision = brain.decide("hi")
    assert (decision.kind, decision.text) == ("reply", "Hello there!")


def test_empty_reply_is_not_understood():
    brain, _ = brain_with(response(text=None))
    assert brain.decide("mumble").text == NOT_UNDERSTOOD


def test_quota_error_becomes_spoken_message():
    error = errors.APIError(429, {"error": {"code": 429, "message": "Resource exhausted", "status": "RESOURCE_EXHAUSTED"}})
    brain, _ = brain_with(error)
    assert brain.decide("hi").text == QUOTA_MESSAGE
    assert brain.answer_question("hi") == QUOTA_MESSAGE


def test_bad_key_raises_api_key_error():
    error = errors.APIError(
        400,
        {"error": {"code": 400, "message": "API key not valid. Please pass a valid API key.", "status": "INVALID_ARGUMENT"}},
    )
    brain, _ = brain_with(error)
    with pytest.raises(ApiKeyError):
        brain.decide("hi")


def test_network_failure_raises_offline():
    brain, _ = brain_with(httpx.ConnectError("down"))
    with pytest.raises(OfflineError):
        brain.decide("hi")


def test_answer_question_uses_google_search():
    brain, models = brain_with(response(text="India won by 5 wickets."))
    assert brain.answer_question("who won the match") == "India won by 5 wickets."
    config = models.calls[0][2]
    assert config.tools[0].google_search is not None
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_brain.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'nuero.brain'`

- [ ] **Step 3: Create `nuero/brain.py`**

```python
"""Sends the owner's words to Gemini and turns the reply into a Decision."""
from dataclasses import dataclass, field

import httpx
from google import genai
from google.genai import errors, types

from nuero.actions.registry import DECLARATIONS
from nuero.errors import ApiKeyError, OfflineError, QuotaError

SYSTEM_PROMPT = (
    "You are Nuero, the owner's personal voice assistant on their Windows laptop. "
    "When a request matches one of your tools, call exactly one tool. "
    "For questions about facts, news, sports, weather or anything you would need to look up, call answer_question. "
    "For open_app, use the app's full official name, for example 'Visual Studio Code' or 'Google Chrome'. "
    "For write_text, write the complete finished text the owner asked for. "
    "If no tool fits, reply in 1 to 3 short spoken sentences of plain English with no markdown."
)
ANSWER_PROMPT = (
    "You are Nuero, a voice assistant. Answer in 1 to 3 short spoken sentences "
    "of plain English with no markdown, lists or links."
)
QUOTA_MESSAGE = "I've hit my daily limit, try again later."
NOT_UNDERSTOOD = "Sorry, I didn't catch that."
NO_ANSWER = "I couldn't find an answer to that."


@dataclass
class Decision:
    kind: str  # "call" or "reply"
    text: str = ""
    name: str = ""
    args: dict = field(default_factory=dict)


class Brain:
    def __init__(self, client, model: str):
        self._client = client
        self._model = model
        self._action_config = types.GenerateContentConfig(
            system_instruction=SYSTEM_PROMPT,
            tools=[types.Tool(function_declarations=[types.FunctionDeclaration(**d) for d in DECLARATIONS])],
            automatic_function_calling=types.AutomaticFunctionCallingConfig(disable=True),
        )
        self._answer_config = types.GenerateContentConfig(
            system_instruction=ANSWER_PROMPT,
            tools=[types.Tool(google_search=types.GoogleSearch())],
        )

    @classmethod
    def from_key(cls, api_key: str, model: str) -> "Brain":
        return cls(genai.Client(api_key=api_key), model)

    def decide(self, text: str) -> Decision:
        try:
            response = self._generate(text, self._action_config)
        except QuotaError:
            return Decision("reply", QUOTA_MESSAGE)
        calls = response.function_calls
        if calls:
            return Decision("call", name=calls[0].name, args=dict(calls[0].args or {}))
        reply = (response.text or "").strip()
        return Decision("reply", reply or NOT_UNDERSTOOD)

    def answer_question(self, question: str) -> str:
        try:
            response = self._generate(question, self._answer_config)
        except QuotaError:
            return QUOTA_MESSAGE
        return (response.text or "").strip() or NO_ANSWER

    def _generate(self, contents: str, config):
        try:
            return self._client.models.generate_content(model=self._model, contents=contents, config=config)
        except httpx.TransportError as e:
            raise OfflineError(str(e)) from e
        except errors.APIError as e:
            if e.code == 429:
                raise QuotaError(str(e)) from e
            if e.code in (401, 403) or "api key" in str(e).lower():
                raise ApiKeyError(str(e)) from e
            raise
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_brain.py -v`
Expected: 7 passed

- [ ] **Step 5: Commit**

```powershell
git add nuero/brain.py tests/test_brain.py
git commit -m "feat: Gemini brain with function calling and grounded answers" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 10: Voice lock

**Files:**
- Create: `nuero/voicelock.py`
- Test: `tests/test_voicelock.py`

- [ ] **Step 1: Write the failing test `tests/test_voicelock.py`**

```python
import numpy as np
import pytest

from nuero.voicelock import (
    VoiceLock,
    build_voiceprint,
    check_passkey,
    normalize_passkey,
    save_passkey,
)


class Clock:
    def __init__(self):
        self.t = 0.0

    def __call__(self):
        return self.t


def test_normalize_passkey():
    assert normalize_passkey("  Blue-Tiger 7! ") == "blue tiger seven"


def test_save_and_check_passkey(tmp_path):
    path = tmp_path / "passkey.json"
    save_passkey("blue tiger seven", path)
    assert check_passkey("Blue tiger 7", path)
    assert not check_passkey("red tiger seven", path)
    assert "blue" not in path.read_text()


def test_check_passkey_missing_file(tmp_path):
    assert not check_passkey("anything", tmp_path / "none.json")


def test_build_voiceprint_is_unit_mean():
    voiceprint = build_voiceprint([[1, 0], [0, 1]], lambda clip: np.array(clip, dtype=float))
    np.testing.assert_allclose(voiceprint, [0.70710678, 0.70710678], atol=1e-6)


@pytest.fixture
def files(tmp_path):
    np.save(tmp_path / "vp.npy", np.array([1.0, 0.0]))
    save_passkey("blue tiger", tmp_path / "pk.json")
    return tmp_path


def make_lock(folder, vector=(1.0, 0.0), clock=None, embed=None):
    return VoiceLock(
        folder / "vp.npy",
        folder / "pk.json",
        threshold=0.8,
        embed=embed or (lambda audio: np.array(vector)),
        clock=clock or Clock(),
    )


def test_owner_voice_passes(files):
    assert make_lock(files, vector=(0.9, 0.436)).is_owner(b"audio")


def test_other_voice_fails(files):
    assert not make_lock(files, vector=(0.5, 0.866)).is_owner(b"audio")


def test_missing_voiceprint_fails(files):
    (files / "vp.npy").unlink()
    lock = make_lock(files)
    assert not lock.has_voiceprint()
    assert not lock.is_owner(b"audio")


def test_embedding_error_fails(files):
    def boom(audio):
        raise ValueError("too short")

    assert not make_lock(files, embed=boom).is_owner(b"")


def test_success_resets_wrong_count(files):
    lock = make_lock(files)
    assert lock.try_passkey("nope") == "wrong"
    assert lock.try_passkey("nope") == "wrong"
    assert lock.try_passkey("blue tiger") == "ok"
    assert lock.try_passkey("nope") == "wrong"


def test_three_wrong_locks_for_five_minutes(files):
    clock = Clock()
    lock = make_lock(files, clock=clock)
    assert lock.try_passkey("a") == "wrong"
    assert lock.try_passkey("b") == "wrong"
    assert lock.try_passkey("c") == "locked"
    assert lock.is_locked()
    assert lock.try_passkey("blue tiger") == "locked"
    clock.t = 301
    assert not lock.is_locked()
    assert lock.try_passkey("blue tiger") == "ok"
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_voicelock.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'nuero.voicelock'`

- [ ] **Step 3: Create `nuero/voicelock.py`**

```python
"""Owner voice check, spoken passkey, and lockout after repeated wrong passkeys."""
import hashlib
import hmac
import json
import logging
import os
import re
import time
from pathlib import Path

import numpy as np

log = logging.getLogger(__name__)

MAX_WRONG = 3
LOCK_SECONDS = 300
_DIGIT_WORDS = {
    "0": "zero", "1": "one", "2": "two", "3": "three", "4": "four",
    "5": "five", "6": "six", "7": "seven", "8": "eight", "9": "nine",
}


def normalize_passkey(text: str) -> str:
    text = re.sub(r"\d", lambda m: f" {_DIGIT_WORDS[m.group()]} ", text.lower())
    text = re.sub(r"[^a-z ]", " ", text)
    return " ".join(text.split())


def hash_passkey(text: str, salt: bytes) -> bytes:
    return hashlib.scrypt(normalize_passkey(text).encode(), salt=salt, n=2**14, r=8, p=1, dklen=32)


def save_passkey(text: str, path: Path) -> None:
    salt = os.urandom(16)
    data = {"salt": salt.hex(), "hash": hash_passkey(text, salt).hex()}
    Path(path).write_text(json.dumps(data), encoding="utf-8")


def check_passkey(spoken: str, path: Path) -> bool:
    path = Path(path)
    if not path.exists():
        return False
    data = json.loads(path.read_text(encoding="utf-8"))
    expected = bytes.fromhex(data["hash"])
    return hmac.compare_digest(hash_passkey(spoken, bytes.fromhex(data["salt"])), expected)


def build_voiceprint(clips, embed) -> np.ndarray:
    mean = np.array([embed(clip) for clip in clips]).mean(axis=0)
    return mean / np.linalg.norm(mean)


def resemblyzer_embedder(sample_rate: int = 16000):
    from resemblyzer import VoiceEncoder, preprocess_wav

    encoder = VoiceEncoder("cpu", verbose=False)

    def embed(audio: bytes) -> np.ndarray:
        wav = np.frombuffer(audio, dtype=np.int16).astype(np.float32) / 32768.0
        return encoder.embed_utterance(preprocess_wav(wav, source_sr=sample_rate))

    return embed


class VoiceLock:
    def __init__(self, voiceprint_path, passkey_path, threshold, embed, clock=time.monotonic):
        self._voiceprint_path = Path(voiceprint_path)
        self._passkey_path = Path(passkey_path)
        self._threshold = threshold
        self._embed = embed
        self._clock = clock
        self._wrong = 0
        self._locked_until = 0.0

    def has_voiceprint(self) -> bool:
        return self._voiceprint_path.exists()

    def is_locked(self) -> bool:
        return self._clock() < self._locked_until

    def is_owner(self, audio: bytes) -> bool:
        if not self.has_voiceprint():
            return False
        try:
            score = float(np.dot(self._embed(audio), np.load(self._voiceprint_path)))
        except Exception:
            log.warning("Voice check failed", exc_info=True)
            return False
        log.info("Voice match score %.2f", score)
        return score >= self._threshold

    def try_passkey(self, spoken: str) -> str:
        if self.is_locked():
            return "locked"
        if check_passkey(spoken, self._passkey_path):
            self._wrong = 0
            return "ok"
        self._wrong += 1
        if self._wrong >= MAX_WRONG:
            self._wrong = 0
            self._locked_until = self._clock() + LOCK_SECONDS
            return "locked"
        return "wrong"
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_voicelock.py -v`
Expected: 10 passed

- [ ] **Step 5: Commit**

```powershell
git add nuero/voicelock.py tests/test_voicelock.py
git commit -m "feat: voice lock with passkey and lockout" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 11: Voice (speaking)

**Files:**
- Create: `nuero/voice.py`
- Test: `tests/test_voice.py`

- [ ] **Step 1: Write the failing test `tests/test_voice.py`**

```python
from pathlib import Path

from nuero.voice import Speaker


def make_speaker(events, synth=None):
    def default_synth(text, voice, path):
        events.append(("synth", text, voice))
        Path(path).write_bytes(b"mp3")

    def play(path):
        events.append(("play", Path(path).read_bytes()))

    return Speaker(
        "en-US-AriaNeural",
        synth=synth or default_synth,
        play=play,
        fallback=lambda text: events.append(("fallback", text)),
    )


def test_say_synthesizes_then_plays():
    events = []
    make_speaker(events).say("Hello")
    assert events == [("synth", "Hello", "en-US-AriaNeural"), ("play", b"mp3")]


def test_say_falls_back_when_edge_fails():
    events = []

    def broken(text, voice, path):
        raise OSError("no internet")

    make_speaker(events, synth=broken).say("Hello")
    assert events == [("fallback", "Hello")]


def test_temp_file_is_removed():
    paths = []

    def synth(text, voice, path):
        paths.append(path)
        Path(path).write_bytes(b"mp3")

    make_speaker([], synth=synth).say("Hello")
    assert not Path(paths[0]).exists()


def test_empty_text_says_nothing():
    events = []
    make_speaker(events).say("")
    assert events == []


def test_say_offline_uses_fallback():
    events = []
    make_speaker(events).say_offline("I'm offline right now.")
    assert events == [("fallback", "I'm offline right now.")]
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_voice.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'nuero.voice'`

- [ ] **Step 3: Create `nuero/voice.py`**

```python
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


def sapi_say(text: str) -> None:
    import comtypes
    import pyttsx3

    comtypes.CoInitialize()
    engine = pyttsx3.init()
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

    def say_offline(self, text: str) -> None:
        self._fallback(text)
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_voice.py -v`
Expected: 5 passed

- [ ] **Step 5: Commit**

```powershell
git add nuero/voice.py tests/test_voice.py
git commit -m "feat: speaker with edge-tts and Windows voice fallback" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 12: Wake word

**Files:**
- Create: `nuero/wake.py`
- Test: `tests/test_wake.py`

- [ ] **Step 1: Write the failing test `tests/test_wake.py`**

```python
import json

import pytest

from nuero.wake import detect, is_wake, strip_wake


class FakeRecognizer:
    """Each AcceptWaveform call returns a final result if the next scripted entry is text."""

    def __init__(self, results):
        self.results = list(results)
        self.current = None

    def AcceptWaveform(self, chunk):
        self.current = self.results.pop(0)
        return self.current is not None

    def Result(self):
        return json.dumps({"text": self.current})


def test_detect_returns_audio_of_the_wake_utterance():
    chunks = [b"aaaa", b"bbbb", b"cccc", b"dddd"]
    recognizer = FakeRecognizer([None, "the", None, "hey neuro"])
    assert detect(chunks, recognizer, lambda: False) == b"ccccdddd"


def test_detect_stops_when_asked():
    recognizer = FakeRecognizer(["hey neuro"])
    assert detect([b"aaaa"], recognizer, lambda: True) is None


def test_detect_returns_none_when_audio_ends():
    recognizer = FakeRecognizer([None, "hello"])
    assert detect([b"aaaa", b"bbbb"], recognizer, lambda: False) is None


@pytest.mark.parametrize(
    "text, expected",
    [("hey neuro", True), ("[unk] hey nero", True), ("hey", False), ("", False), ("neuro", False)],
)
def test_is_wake(text, expected):
    assert is_wake(text) is expected


@pytest.mark.parametrize(
    "transcript, expected",
    [
        ("Hey Nero, open Downloads", "open Downloads"),
        ("hey neuro", ""),
        ("Hey Nuero play believer on YouTube", "play believer on YouTube"),
        ("hello", ""),
        ("open my downloads folder please", "open my downloads folder please"),
    ],
)
def test_strip_wake(transcript, expected):
    assert strip_wake(transcript) == expected
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_wake.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'nuero.wake'`

- [ ] **Step 3: Create `nuero/wake.py`**

```python
"""Listens offline for "Hey Nuero" and returns the audio of that utterance."""
import json
import re
from pathlib import Path
from typing import Callable, Iterable

from nuero.errors import MicrophoneError

SAMPLE_RATE = 16000
CHUNK_FRAMES = 4000
MAX_BUFFER_BYTES = SAMPLE_RATE * 2 * 20  # 20 seconds of 16-bit mono
# "nuero" is not in Vosk's vocabulary; these sound the same.
GRAMMAR = ["hey neuro", "hey nero", "[unk]"]

_WAKE_IN_RESULT = re.compile(r"\bhey (neuro|nero)\b")
_WAKE_PREFIX = re.compile(r"\b(hey|hi|hay|a)[\s,]+(nuero|neuro|nero|neero|niro|nearo|nehru)\b[\s,.!?]*", re.I)


def is_wake(result_text: str) -> bool:
    return bool(_WAKE_IN_RESULT.search(result_text.lower()))


def strip_wake(transcript: str) -> str:
    """Remove the wake phrase so only the command is left."""
    match = _WAKE_PREFIX.search(transcript)
    if match:
        return transcript[match.end():].strip()
    return "" if len(transcript.split()) <= 2 else transcript.strip()


def detect(chunks: Iterable[bytes], recognizer, should_stop: Callable[[], bool]) -> bytes | None:
    buffer = bytearray()
    for chunk in chunks:
        if should_stop():
            return None
        buffer += chunk
        if len(buffer) > MAX_BUFFER_BYTES:
            del buffer[: len(buffer) - MAX_BUFFER_BYTES]
        if recognizer.AcceptWaveform(chunk):
            text = json.loads(recognizer.Result()).get("text", "")
            if is_wake(text):
                return bytes(buffer)
            buffer.clear()
    return None


class WakeListener:
    def __init__(self, model_dir: Path):
        from vosk import Model, SetLogLevel

        SetLogLevel(-1)
        self._model = Model(str(model_dir))

    def wait(self, should_stop: Callable[[], bool] = lambda: False) -> bytes | None:
        """Block until the wake phrase is heard. The mic is released when this returns."""
        import pyaudio
        from vosk import KaldiRecognizer

        recognizer = KaldiRecognizer(self._model, SAMPLE_RATE, json.dumps(GRAMMAR))
        audio = pyaudio.PyAudio()
        try:
            try:
                stream = audio.open(
                    format=pyaudio.paInt16, channels=1, rate=SAMPLE_RATE,
                    input=True, frames_per_buffer=CHUNK_FRAMES,
                )
            except OSError as e:
                raise MicrophoneError(str(e)) from e
            try:
                chunks = iter(lambda: stream.read(CHUNK_FRAMES, exception_on_overflow=False), None)
                return detect(chunks, recognizer, should_stop)
            finally:
                stream.stop_stream()
                stream.close()
        finally:
            audio.terminate()
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_wake.py -v`
Expected: 13 passed

- [ ] **Step 5: Commit**

```powershell
git add nuero/wake.py tests/test_wake.py
git commit -m "feat: offline wake-word listener" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 13: Ears (speech to text)

**Files:**
- Create: `nuero/ears.py`
- Test: `tests/test_ears.py`

- [ ] **Step 1: Write the failing test `tests/test_ears.py`**

```python
import pytest
import speech_recognition as sr

from nuero.ears import Ears, Heard
from nuero.errors import OfflineError


class FakeAudio:
    def get_raw_data(self, convert_rate=None, convert_width=None):
        return b"\x01\x02"


class FakeMic:
    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class FakeRecognizer:
    def __init__(self, text="open downloads", listen_error=None, recognize_error=None):
        self.text = text
        self.listen_error = listen_error
        self.recognize_error = recognize_error
        self.pause_threshold = 0.8
        self.recognized = []

    def listen(self, source, timeout, phrase_time_limit):
        self.listen_args = (timeout, phrase_time_limit)
        if self.listen_error:
            raise self.listen_error
        return FakeAudio()

    def recognize_google(self, audio, language):
        self.recognized.append((audio, language))
        if self.recognize_error:
            raise self.recognize_error
        return self.text


def make_ears(recognizer):
    return Ears(start_timeout=5, max_seconds=15, recognizer=recognizer, microphone_factory=FakeMic)


def test_listen_returns_text_and_audio():
    recognizer = FakeRecognizer()
    assert make_ears(recognizer).listen() == Heard("open downloads", b"\x01\x02")
    assert recognizer.listen_args == (5, 15)
    assert recognizer.recognized[0][1] == "en-US"
    assert recognizer.pause_threshold == 1.0


def test_listen_timeout_returns_none():
    assert make_ears(FakeRecognizer(listen_error=sr.WaitTimeoutError())).listen() is None


def test_unintelligible_speech_returns_none():
    assert make_ears(FakeRecognizer(recognize_error=sr.UnknownValueError())).listen() is None


def test_network_failure_raises_offline():
    with pytest.raises(OfflineError):
        make_ears(FakeRecognizer(recognize_error=sr.RequestError("down"))).listen()


def test_transcribe_raw_audio():
    recognizer = FakeRecognizer(text="hey neuro open downloads")
    assert make_ears(recognizer).transcribe(b"\x00\x00" * 100) == "hey neuro open downloads"
    audio, _ = recognizer.recognized[0]
    assert isinstance(audio, sr.AudioData)
    assert audio.sample_rate == 16000
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_ears.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'nuero.ears'`

- [ ] **Step 3: Create `nuero/ears.py`**

```python
"""Records a spoken command and turns it into text with Google's free speech recognition."""
from dataclasses import dataclass

import speech_recognition as sr

from nuero.errors import MicrophoneError, OfflineError

SAMPLE_RATE = 16000


@dataclass
class Heard:
    text: str
    audio: bytes  # 16 kHz, 16-bit mono PCM (used by the voice lock)


class Ears:
    def __init__(self, start_timeout=5, max_seconds=15, recognizer=None, microphone_factory=None):
        self._start_timeout = start_timeout
        self._max_seconds = max_seconds
        self._recognizer = recognizer or sr.Recognizer()
        self._recognizer.pause_threshold = 1.0
        self._microphone_factory = microphone_factory or (lambda: sr.Microphone(sample_rate=SAMPLE_RATE))

    def listen(self) -> Heard | None:
        try:
            with self._microphone_factory() as source:
                audio = self._recognizer.listen(
                    source, timeout=self._start_timeout, phrase_time_limit=self._max_seconds
                )
        except sr.WaitTimeoutError:
            return None
        except OSError as e:
            raise MicrophoneError(str(e)) from e
        text = self._recognize(audio)
        if not text:
            return None
        return Heard(text, audio.get_raw_data(convert_rate=SAMPLE_RATE, convert_width=2))

    def transcribe(self, raw: bytes) -> str:
        return self._recognize(sr.AudioData(raw, SAMPLE_RATE, 2))

    def _recognize(self, audio) -> str:
        try:
            return self._recognizer.recognize_google(audio, language="en-US").strip()
        except sr.UnknownValueError:
            return ""
        except sr.RequestError as e:
            raise OfflineError(str(e)) from e
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_ears.py -v`
Expected: 5 passed

- [ ] **Step 5: Commit**

```powershell
git add nuero/ears.py tests/test_ears.py
git commit -m "feat: ears - command recording and speech to text" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 14: Pipeline (wires everything together)

**Files:**
- Create: `nuero/pipeline.py`
- Test: `tests/test_pipeline.py`

- [ ] **Step 1: Write the failing test `tests/test_pipeline.py`**

```python
from types import SimpleNamespace

from nuero.brain import Decision
from nuero.ears import Heard
from nuero.errors import ApiKeyError, MicrophoneError, OfflineError
from nuero.pipeline import (
    ERROR_MESSAGE, KEY_PROBLEM, LOCKED, MIC_PROBLEM, NOT_YOU, OFFLINE_MESSAGE, WRONG, Pipeline,
)


class FakeWake:
    def __init__(self, error=None):
        self.calls = 0
        self.error = error

    def wait(self, should_stop):
        self.calls += 1
        if self.error:
            raise self.error
        return b"wake-audio"


class FakeEars:
    def __init__(self, transcript="hey neuro open downloads", heard=(), transcribe_error=None):
        self.transcript = transcript
        self.heard = list(heard)
        self.transcribe_error = transcribe_error

    def transcribe(self, raw):
        if self.transcribe_error:
            raise self.transcribe_error
        return self.transcript

    def listen(self):
        return self.heard.pop(0) if self.heard else None


class FakeLock:
    def __init__(self, owner=True, passkey=(), locked=False):
        self.owner = owner
        self.passkey = list(passkey)
        self.locked = locked
        self.checked = []

    def is_locked(self):
        return self.locked

    def is_owner(self, audio):
        self.checked.append(audio)
        return self.owner

    def try_passkey(self, spoken):
        return self.passkey.pop(0)


class FakeBrain:
    def __init__(self, decision=None, error=None):
        self.decision = decision or Decision("call", name="open_folder", args={"name": "downloads"})
        self.error = error
        self.texts = []

    def decide(self, text):
        self.texts.append(text)
        if self.error:
            raise self.error
        return self.decision

    def answer_question(self, question):
        return "answer"


class FakeSpeaker:
    def __init__(self):
        self.said = []
        self.offline = []

    def say(self, text):
        self.said.append(text)

    def say_offline(self, text):
        self.offline.append(text)


def build(wake=None, ears=None, lock=None, brain=None):
    parts = SimpleNamespace(
        wake=wake or FakeWake(), ears=ears or FakeEars(), lock=lock or FakeLock(),
        brain=brain or FakeBrain(), speaker=FakeSpeaker(),
        states=[], notices=[], dispatched=[], sleeps=[],
    )

    def fake_dispatch(name, args, ctx):
        parts.dispatched.append((name, args, ctx))
        return "Opening Downloads."

    pipeline = Pipeline(
        wake=parts.wake, ears=parts.ears, lock=parts.lock, brain=parts.brain, speaker=parts.speaker,
        emit=parts.states.append, notify=parts.notices.append, capture_window=lambda: 777,
        dispatch_fn=fake_dispatch, sleep=parts.sleeps.append,
    )
    return pipeline, parts


def test_command_in_wake_utterance_runs_action():
    pipeline, parts = build()
    pipeline.run_once()
    assert parts.brain.texts == ["open downloads"]
    assert parts.lock.checked == [b"wake-audio"]
    name, args, ctx = parts.dispatched[0]
    assert (name, args, ctx.target_window) == ("open_folder", {"name": "downloads"}, 777)
    assert parts.speaker.said == ["Opening Downloads."]
    assert parts.states == ["listening", "thinking", "speaking", "hide"]


def test_wake_only_then_listens_for_command():
    ears = FakeEars(transcript="hey neuro", heard=[Heard("open downloads", b"cmd-audio")])
    pipeline, parts = build(ears=ears)
    pipeline.run_once()
    assert parts.brain.texts == ["open downloads"]
    assert parts.lock.checked == [b"cmd-audio"]


def test_nothing_heard_hides_silently():
    pipeline, parts = build(ears=FakeEars(transcript="hey neuro"))
    pipeline.run_once()
    assert parts.brain.texts == []
    assert parts.speaker.said == []
    assert parts.states == ["listening", "hide"]


def test_stranger_with_correct_passkey():
    ears = FakeEars(heard=[Heard("blue tiger", b"pk")])
    pipeline, parts = build(ears=ears, lock=FakeLock(owner=False, passkey=["ok"]))
    pipeline.run_once()
    assert parts.speaker.said == [NOT_YOU, "Opening Downloads."]
    assert parts.brain.texts == ["open downloads"]


def test_stranger_with_wrong_passkey():
    ears = FakeEars(heard=[Heard("red tiger", b"pk")])
    pipeline, parts = build(ears=ears, lock=FakeLock(owner=False, passkey=["wrong"]))
    pipeline.run_once()
    assert parts.speaker.said == [NOT_YOU, WRONG]
    assert parts.brain.texts == []


def test_stranger_gets_locked_out():
    ears = FakeEars(heard=[Heard("red tiger", b"pk")])
    pipeline, parts = build(ears=ears, lock=FakeLock(owner=False, passkey=["locked"]))
    pipeline.run_once()
    assert parts.speaker.said == [NOT_YOU, LOCKED]


def test_offline_speaks_offline_message():
    pipeline, parts = build(ears=FakeEars(transcribe_error=OfflineError("down")))
    pipeline.run_once()
    assert parts.speaker.offline == [OFFLINE_MESSAGE]
    assert parts.states == ["listening", "offline", "hide"]


def test_bad_api_key_notifies():
    pipeline, parts = build(brain=FakeBrain(error=ApiKeyError("bad key")))
    pipeline.run_once()
    assert parts.notices == [KEY_PROBLEM]
    assert parts.states[-1] == "hide"


def test_unexpected_error_is_spoken():
    pipeline, parts = build(brain=FakeBrain(error=RuntimeError("boom")))
    pipeline.run_once()
    assert parts.speaker.said == [ERROR_MESSAGE]


def test_plain_reply_is_spoken():
    pipeline, parts = build(brain=FakeBrain(decision=Decision("reply", "Hello!")))
    pipeline.run_once()
    assert parts.dispatched == []
    assert parts.speaker.said == ["Hello!"]


def test_paused_does_not_listen():
    pipeline, parts = build()
    pipeline.paused = True
    pipeline.run_once()
    assert parts.wake.calls == 0
    assert parts.sleeps == [0.5]


def test_locked_does_not_listen():
    pipeline, parts = build(lock=FakeLock(locked=True))
    pipeline.run_once()
    assert parts.wake.calls == 0


def test_missing_microphone_notifies_and_waits(monkeypatch):
    pipeline, parts = build(wake=FakeWake(error=MicrophoneError("no mic")))
    parts.sleeps.clear()

    def stop_after_sleep(seconds):
        parts.sleeps.append(seconds)
        pipeline.stop()

    pipeline._sleep = stop_after_sleep
    pipeline.run_forever()
    assert parts.notices == [MIC_PROBLEM]
    assert parts.sleeps == [30]
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_pipeline.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'nuero.pipeline'`

- [ ] **Step 3: Create `nuero/pipeline.py`**

```python
"""The worker loop: wake → ears → voice lock → brain → action → voice."""
import logging
import time

from nuero.actions.registry import ActionContext, dispatch
from nuero.errors import ApiKeyError, MicrophoneError, OfflineError
from nuero.wake import strip_wake

log = logging.getLogger(__name__)

OFFLINE_MESSAGE = "I'm offline right now."
ERROR_MESSAGE = "Sorry, something went wrong."
NOT_YOU = "I'm not sure it's you. Say your passkey."
WRONG = "That's not right."
LOCKED = "Locked for 5 minutes."
KEY_PROBLEM = "Gemini API key is missing or wrong — run install.py"
MIC_PROBLEM = "Nuero can't find a microphone"
MIC_RETRY_SECONDS = 30


class Pipeline:
    def __init__(self, wake, ears, lock, brain, speaker, emit, notify, capture_window,
                 dispatch_fn=dispatch, sleep=time.sleep):
        self._wake = wake
        self._ears = ears
        self._lock = lock
        self._brain = brain
        self._speaker = speaker
        self._emit = emit
        self._notify = notify
        self._capture_window = capture_window
        self._dispatch = dispatch_fn
        self._sleep = sleep
        self.paused = False
        self._stopped = False

    def stop(self) -> None:
        self._stopped = True

    def run_forever(self) -> None:
        while not self._stopped:
            try:
                self.run_once()
            except MicrophoneError:
                log.exception("Microphone problem")
                self._emit("hide")
                self._notify(MIC_PROBLEM)
                self._sleep(MIC_RETRY_SECONDS)
            except Exception:
                log.exception("Unexpected error in pipeline")
                self._emit("hide")

    def _should_stop(self) -> bool:
        return self.paused or self._stopped or self._lock.is_locked()

    def run_once(self) -> None:
        if self._should_stop():
            self._sleep(0.5)
            return
        wake_audio = self._wake.wait(self._should_stop)
        if wake_audio is None:
            return
        target = self._capture_window()
        self._emit("listening")
        try:
            self._handle(wake_audio, target)
        except OfflineError:
            log.warning("Offline", exc_info=True)
            self._emit("offline")
            self._speaker.say_offline(OFFLINE_MESSAGE)
        except ApiKeyError:
            log.exception("Gemini rejected the API key")
            self._notify(KEY_PROBLEM)
        except MicrophoneError:
            raise
        except Exception:
            log.exception("Command failed")
            self._say(ERROR_MESSAGE)
        finally:
            self._emit("hide")

    def _handle(self, wake_audio: bytes, target) -> None:
        text = strip_wake(self._ears.transcribe(wake_audio))
        audio = wake_audio
        if not text:
            heard = self._ears.listen()
            if heard is None:
                return
            text, audio = heard.text, heard.audio
        if not self._lock.is_owner(audio) and not self._passkey_ok():
            return
        self._emit("thinking")
        decision = self._brain.decide(text)
        if decision.kind == "call":
            ctx = ActionContext(
                say=self._say, listen=self._listen_text,
                target_window=target, answer=self._brain.answer_question,
            )
            reply = self._dispatch(decision.name, decision.args, ctx)
        else:
            reply = decision.text
        self._say(reply)

    def _passkey_ok(self) -> bool:
        self._say(NOT_YOU)
        result = self._lock.try_passkey(self._listen_text())
        if result == "ok":
            return True
        self._say(LOCKED if result == "locked" else WRONG)
        return False

    def _say(self, text: str) -> None:
        self._emit("speaking")
        self._speaker.say(text)

    def _listen_text(self) -> str:
        self._emit("listening")
        heard = self._ears.listen()
        return heard.text if heard else ""
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_pipeline.py -v`
Expected: 13 passed

- [ ] **Step 5: Run the whole suite**

Run: `.venv\Scripts\python -m pytest -q`
Expected: all tests pass

- [ ] **Step 6: Commit**

```powershell
git add nuero/pipeline.py tests/test_pipeline.py
git commit -m "feat: pipeline wiring wake, ears, lock, brain, actions, voice" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 15: Orb layers (N and waves)

**Files:**
- Create: `nuero/orb/n_layer.py`, `nuero/orb/waves.py`
- Test: `tests/test_orb_layers.py`

- [ ] **Step 1: Write the failing test `tests/test_orb_layers.py`**

```python
import pytest
from PySide6.QtCore import QPointF, Qt
from PySide6.QtGui import QImage, QPainter

from nuero.orb.n_layer import coin_scale, draw_n
from nuero.orb.waves import draw_waves, pulse


def blank(size=110):
    image = QImage(size, size, QImage.Format.Format_ARGB32)
    image.fill(Qt.GlobalColor.transparent)
    return image


def painted_pixels(image):
    return sum(
        1 for x in range(image.width()) for y in range(image.height()) if image.pixelColor(x, y).alpha() > 0
    )


def render(draw):
    image = blank()
    painter = QPainter(image)
    painter.setRenderHint(QPainter.RenderHint.Antialiasing)
    draw(painter)
    painter.end()
    return image


@pytest.mark.parametrize("angle, expected", [(0, 1.0), (90, 0.0), (180, -1.0), (360, 1.0)])
def test_coin_scale(angle, expected):
    assert coin_scale(angle) == pytest.approx(expected, abs=1e-9)


def test_n_is_thin_when_edge_on(qapp):
    face = render(lambda p: draw_n(p, QPointF(55, 55), 40, 0))
    edge = render(lambda p: draw_n(p, QPointF(55, 55), 40, 90))
    assert painted_pixels(edge) < 0.3 * painted_pixels(face)


def test_n_center_is_bright_blue_white(qapp):
    image = render(lambda p: draw_n(p, QPointF(55, 55), 40, 0))
    color = image.pixelColor(55, 55)
    assert color.alpha() > 200
    assert color.blue() >= color.red()


def test_pulse_stays_between_zero_and_one():
    values = [pulse(t / 100) for t in range(200)]
    assert min(values) >= 0.0
    assert max(values) <= 1.0
    assert max(values) - min(values) > 0.9


def test_waves_reach_the_outer_edge(qapp):
    image = render(lambda p: draw_waves(p, QPointF(55, 55), 40, 0))
    assert image.pixelColor(55 + 36, 55).alpha() > 0  # rightmost point of the flat ellipse
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_orb_layers.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'nuero.orb.n_layer'`

- [ ] **Step 3: Create `nuero/orb/n_layer.py`**

```python
"""The glowing ribbon-style N, spinning like a coin around its vertical axis."""
import math

from PySide6.QtCore import QPointF, Qt
from PySide6.QtGui import QColor, QPainterPath, QPen

GLOW_LAYERS = ((0.30, 0.16), (0.20, 0.32), (0.13, 1.0))  # (stroke width / size, opacity)
MIN_SCALE = 0.04


def coin_scale(angle_deg: float) -> float:
    return math.cos(math.radians(angle_deg))


def n_path(size: float) -> QPainterPath:
    half_h = size / 2
    half_w = size * 0.36
    path = QPainterPath(QPointF(-half_w, half_h))
    path.lineTo(-half_w, -half_h)
    path.lineTo(half_w, half_h)
    path.lineTo(half_w, -half_h)
    return path


def _pen(color: QColor, width: float) -> QPen:
    pen = QPen(color, width)
    pen.setJoinStyle(Qt.PenJoinStyle.BevelJoin)
    pen.setCapStyle(Qt.PenCapStyle.FlatCap)
    return pen


def draw_n(painter, center: QPointF, size: float, angle_deg: float) -> None:
    scale = coin_scale(angle_deg)
    if abs(scale) < MIN_SCALE:
        scale = math.copysign(MIN_SCALE, scale)
    light = 0.55 + 0.45 * abs(scale)  # dimmer when edge-on
    path = n_path(size)
    painter.save()
    painter.translate(center)
    painter.scale(scale, 1.0)
    painter.setBrush(Qt.BrushStyle.NoBrush)
    for width, opacity in GLOW_LAYERS:
        painter.setPen(_pen(QColor.fromRgbF(0.35 * light, 0.75 * light, 1.0 * light, opacity), size * width))
        painter.drawPath(path)
    painter.setPen(_pen(QColor.fromRgbF(0.92 * light, 0.98 * light, 1.0 * light, 1.0), size * 0.05))
    painter.drawPath(path)
    painter.restore()
```

- [ ] **Step 4: Create `nuero/orb/waves.py`**

```python
"""Glowing ribbon waves that swirl around the N."""
import math

from PySide6.QtCore import QPointF, QRectF, Qt
from PySide6.QtGui import QColor, QPen

WAVE_TILTS = (0, 36, 72, 108, 144)


def pulse(t_seconds: float, period: float = 0.6) -> float:
    return 0.5 + 0.5 * math.sin(2 * math.pi * t_seconds / period)


def draw_waves(painter, center: QPointF, radius: float, angle_deg: float, glow: float = 0.0) -> None:
    painter.save()
    painter.translate(center)
    painter.rotate(angle_deg)
    painter.setBrush(Qt.BrushStyle.NoBrush)
    for i, tilt in enumerate(WAVE_TILTS):
        painter.save()
        painter.rotate(tilt)
        rx = radius * 0.9
        ry = radius * (0.30 + 0.08 * (i % 2))
        rect = QRectF(-rx, -ry, 2 * rx, 2 * ry)
        for width, opacity in ((0.16, 0.10 + 0.15 * glow), (0.07, 0.25 + 0.25 * glow), (0.025, 0.85)):
            painter.setPen(QPen(QColor.fromRgbF(0.15, 0.55, 1.0, min(opacity, 1.0)), radius * width))
            painter.drawEllipse(rect)
        painter.restore()
    painter.restore()
```

- [ ] **Step 5: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_orb_layers.py -v`
Expected: 8 passed

- [ ] **Step 6: Commit**

```powershell
git add nuero/orb/n_layer.py nuero/orb/waves.py tests/test_orb_layers.py
git commit -m "feat: orb N coin-spin and wave layers" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 16: Orb window

**Files:**
- Create: `nuero/orb/window.py`
- Test: `tests/test_orb_window.py`

- [ ] **Step 1: Write the failing test `tests/test_orb_window.py`**

```python
import pytest
from PySide6.QtCore import Qt
from PySide6.QtGui import QImage, QPainter

from nuero.orb.window import OrbWindow, advance, orb_position, render_orb


def test_orb_position_bottom_right_above_taskbar():
    assert orb_position((0, 0, 1920, 1032), 110, 16) == (1794, 906)


def test_advance_wraps_and_reverses():
    assert advance(350, 2.5, 0.25) == pytest.approx(26)
    assert advance(10, -6.0, 0.5) == pytest.approx(340)


def render(grey):
    image = QImage(110, 110, QImage.Format.Format_ARGB32)
    image.fill(Qt.GlobalColor.transparent)
    painter = QPainter(image)
    render_orb(painter, 110, n_angle=0, wave_angle=0, glow=0, grey=grey)
    painter.end()
    return image


def test_render_orb_draws_round_blue_orb(qapp):
    image = render(grey=False)
    center = image.pixelColor(55, 55)
    assert center.alpha() > 200
    assert center.blue() >= center.red()
    assert image.pixelColor(0, 0).alpha() == 0


def test_offline_orb_is_grey(qapp):
    normal = render(grey=False).pixelColor(30, 55)
    grey = render(grey=True).pixelColor(30, 55)
    assert abs(grey.blue() - grey.red()) < abs(normal.blue() - normal.red())


def test_window_shows_on_listening_and_spins_faster_when_thinking(qapp):
    orb = OrbWindow(110, 16)
    orb.set_state("listening")
    assert orb.isVisible()
    orb.advance_frame(0.1)
    listening_step = orb.n_angle
    orb.n_angle = 0.0
    orb.set_state("thinking")
    orb.advance_frame(0.1)
    assert orb.n_angle > listening_step
    orb._finish_hide()


def test_hide_waits_then_hides(qapp):
    orb = OrbWindow(110, 16)
    orb.set_state("speaking")
    orb.set_state("hide")
    assert orb.isVisible()
    assert orb._hide_timer.isActive()
    orb._finish_hide()
    assert not orb.isVisible()
    assert orb.state == "idle"


def test_window_is_click_through_tool_window(qapp):
    flags = OrbWindow(110, 16).windowFlags()
    assert flags & Qt.WindowType.WindowTransparentForInput
    assert flags & Qt.WindowType.WindowStaysOnTopHint
    assert flags & Qt.WindowType.FramelessWindowHint
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_orb_window.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'nuero.orb.window'`

- [ ] **Step 3: Create `nuero/orb/window.py`**

```python
"""Frameless, click-through orb that floats just above the taskbar."""
from PySide6.QtCore import QAbstractAnimation, QElapsedTimer, QPointF, QPropertyAnimation, Qt, QTimer
from PySide6.QtGui import QColor, QGuiApplication, QPainter, QPainterPath, QPen, QRadialGradient
from PySide6.QtWidgets import QWidget

from nuero.orb.n_layer import draw_n
from nuero.orb.waves import draw_waves, pulse

# Seconds per full turn: (N coin spin, waves). Waves turn counter-clockwise.
SPEEDS = {
    "listening": (2.5, 6.0),
    "thinking": (1.0, 3.0),
    "speaking": (2.5, 6.0),
    "offline": (2.5, 6.0),
}
HIDE_DELAY_MS = 2000
FADE_IN_MS = 200
FADE_OUT_MS = 300
FRAME_MS = 16


def orb_position(available: tuple[int, int, int, int], size: int, margin: int) -> tuple[int, int]:
    x, y, width, height = available
    return x + width - size - margin, y + height - size - margin


def advance(angle: float, period_s: float, dt_s: float) -> float:
    return (angle + 360.0 * dt_s / period_s) % 360.0


def draw_base(painter, center: QPointF, radius: float) -> None:
    gradient = QRadialGradient(center, radius)
    gradient.setColorAt(0.0, QColor(10, 60, 170))
    gradient.setColorAt(0.7, QColor(4, 25, 90))
    gradient.setColorAt(1.0, QColor(2, 8, 35))
    painter.setPen(QPen(QColor(215, 218, 225), radius * 0.07))
    painter.setBrush(gradient)
    painter.drawEllipse(center, radius, radius)


def render_orb(painter, size: int, n_angle: float, wave_angle: float, glow: float, grey: bool) -> None:
    painter.setRenderHint(QPainter.RenderHint.Antialiasing)
    center = QPointF(size / 2, size / 2)
    radius = size * 0.46
    draw_base(painter, center, radius)
    painter.save()
    clip = QPainterPath()
    clip.addEllipse(center, radius * 0.95, radius * 0.95)
    painter.setClipPath(clip)
    draw_waves(painter, center, radius * 0.95, wave_angle, glow)
    draw_n(painter, center, size * 0.36, n_angle)
    painter.restore()
    if grey:
        painter.setPen(Qt.PenStyle.NoPen)
        painter.setBrush(QColor(110, 110, 110, 170))
        painter.drawEllipse(center, radius, radius)


class OrbWindow(QWidget):
    def __init__(self, size: int = 110, margin: int = 16):
        flags = (
            Qt.WindowType.FramelessWindowHint
            | Qt.WindowType.WindowStaysOnTopHint
            | Qt.WindowType.Tool
            | Qt.WindowType.WindowTransparentForInput
            | Qt.WindowType.WindowDoesNotAcceptFocus
        )
        super().__init__(None, flags)
        self.setAttribute(Qt.WidgetAttribute.WA_TranslucentBackground)
        self.setAttribute(Qt.WidgetAttribute.WA_ShowWithoutActivating)
        self.setFixedSize(size, size)
        self._margin = margin
        self.state = "idle"
        self.n_angle = 0.0
        self.wave_angle = 0.0
        self._elapsed = 0.0
        self._clock = QElapsedTimer()
        self._frame_timer = QTimer(self)
        self._frame_timer.setInterval(FRAME_MS)
        self._frame_timer.timeout.connect(self._tick)
        self._hide_timer = QTimer(self)
        self._hide_timer.setSingleShot(True)
        self._hide_timer.timeout.connect(self._fade_out)
        self._fade = QPropertyAnimation(self, b"windowOpacity", self)
        self._fade.finished.connect(self._on_fade_finished)

    def set_state(self, state: str) -> None:
        if state == "hide":
            self._hide_timer.start(HIDE_DELAY_MS)
            return
        self._hide_timer.stop()
        self.state = state
        fading_out = self._fade.state() == QAbstractAnimation.State.Running and self._fade.endValue() == 0.0
        if not self.isVisible() or fading_out:
            self._fade_in()
        self.update()

    def advance_frame(self, dt: float) -> None:
        n_period, wave_period = SPEEDS.get(self.state, SPEEDS["listening"])
        self.n_angle = advance(self.n_angle, n_period, dt)
        self.wave_angle = advance(self.wave_angle, -wave_period, dt)
        self._elapsed += dt

    def paintEvent(self, event) -> None:
        painter = QPainter(self)
        glow = pulse(self._elapsed) if self.state == "speaking" else 0.0
        render_orb(painter, self.width(), self.n_angle, self.wave_angle, glow, self.state == "offline")
        painter.end()

    def _place(self) -> None:
        screen = QGuiApplication.primaryScreen().availableGeometry()
        x, y = orb_position((screen.x(), screen.y(), screen.width(), screen.height()), self.width(), self._margin)
        self.move(x, y)

    def _fade_in(self) -> None:
        if not self.isVisible():
            self._place()
            self.setWindowOpacity(0.0)
            self.show()
            self._clock.start()
            self._frame_timer.start()
        self._animate_to(1.0, FADE_IN_MS)

    def _fade_out(self) -> None:
        self._animate_to(0.0, FADE_OUT_MS)

    def _animate_to(self, value: float, duration_ms: int) -> None:
        self._fade.stop()
        self._fade.setDuration(duration_ms)
        self._fade.setStartValue(self.windowOpacity())
        self._fade.setEndValue(value)
        self._fade.start()

    def _on_fade_finished(self) -> None:
        if self._fade.endValue() == 0.0:
            self._finish_hide()

    def _finish_hide(self) -> None:
        self._frame_timer.stop()
        self.hide()
        self.state = "idle"

    def _tick(self) -> None:
        self.advance_frame(self._clock.restart() / 1000.0)
        self.update()
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_orb_window.py -v`
Expected: 7 passed

- [ ] **Step 5: Look at it for real (manual)**

Create a scratch script (do not commit it) at `C:\Users\great\AppData\Local\Temp\orb_preview.py`:

```python
import sys

sys.path.insert(0, r"C:\Users\great\Nuero Ai")
from PySide6.QtCore import QTimer
from PySide6.QtWidgets import QApplication

from nuero.orb.window import OrbWindow

app = QApplication(sys.argv)
orb = OrbWindow()
orb.set_state("listening")
QTimer.singleShot(3000, lambda: orb.set_state("thinking"))
QTimer.singleShot(6000, lambda: orb.set_state("speaking"))
QTimer.singleShot(9000, lambda: orb.set_state("offline"))
QTimer.singleShot(11000, lambda: orb.set_state("hide"))
QTimer.singleShot(14000, app.quit)
app.exec()
```

Run: `.venv\Scripts\python C:\Users\great\AppData\Local\Temp\orb_preview.py`
Expected: the orb appears bottom-right just above the taskbar (not in it), with no taskbar button. The N spins like a coin and the waves swirl. Spinning speeds up at 3 s, pulses at 6 s, turns grey at 9 s, and fades out about 2 s after 11 s. Clicking on the orb clicks whatever is behind it. Compare with `assets/nuero_logo.png`. If you tweak colours or sizes in `n_layer.py`, `waves.py` or `draw_base`, re-run the tests.

- [ ] **Step 6: Commit**

```powershell
git add nuero/orb/window.py tests/test_orb_window.py
git commit -m "feat: floating orb window with state animations" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 17: Tray icon

**Files:**
- Create: `nuero/tray.py`
- Test: `tests/test_tray.py`

- [ ] **Step 1: Write the failing test `tests/test_tray.py`**

```python
from nuero.config import ROOT
from nuero.tray import Tray

LOGO = ROOT / "assets" / "nuero_logo.png"


def make_tray(events, has_voiceprint):
    return Tray(
        LOGO,
        on_pause_toggled=lambda paused: events.append(("pause", paused)),
        on_voice=lambda: events.append("voice"),
        on_passkey=lambda: events.append("passkey"),
        on_quit=lambda: events.append("quit"),
        has_voiceprint=has_voiceprint,
    )


def labels(tray):
    return [a.text() for a in tray.menu.actions() if not a.isSeparator()]


def test_menu_labels_without_voiceprint(qapp):
    assert labels(make_tray([], has_voiceprint=False)) == [
        "Pause listening", "Set up my voice", "Change passkey", "Quit",
    ]


def test_menu_labels_with_voiceprint(qapp):
    assert "Re-train my voice" in labels(make_tray([], has_voiceprint=True))


def test_pause_toggles_and_relabels(qapp):
    events = []
    tray = make_tray(events, has_voiceprint=True)
    tray.pause_action.trigger()
    assert events == [("pause", True)]
    assert tray.pause_action.text() == "Resume listening"
    tray.pause_action.trigger()
    assert events[-1] == ("pause", False)
    assert tray.pause_action.text() == "Pause listening"


def test_other_actions_call_back(qapp):
    events = []
    tray = make_tray(events, has_voiceprint=True)
    for action in tray.menu.actions():
        if action.text() in ("Re-train my voice", "Change passkey", "Quit"):
            action.trigger()
    assert events == ["voice", "passkey", "quit"]
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_tray.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'nuero.tray'`

- [ ] **Step 3: Create `nuero/tray.py`**

```python
"""Tray icon with Pause / voice setup / passkey / Quit, plus warning notifications."""
from pathlib import Path

from PySide6.QtGui import QIcon
from PySide6.QtWidgets import QMenu, QSystemTrayIcon


class Tray:
    def __init__(self, icon_path: Path, on_pause_toggled, on_voice, on_passkey, on_quit, has_voiceprint: bool):
        self.menu = QMenu()
        self.pause_action = self.menu.addAction("Pause listening")
        self.pause_action.setCheckable(True)
        self.pause_action.toggled.connect(lambda paused: self._on_pause(paused, on_pause_toggled))
        voice_label = "Re-train my voice" if has_voiceprint else "Set up my voice"
        self.menu.addAction(voice_label).triggered.connect(lambda: on_voice())
        self.menu.addAction("Change passkey").triggered.connect(lambda: on_passkey())
        self.menu.addSeparator()
        self.menu.addAction("Quit").triggered.connect(lambda: on_quit())

        self.icon = QSystemTrayIcon(QIcon(str(icon_path)))
        self.icon.setToolTip("Nuero")
        self.icon.setContextMenu(self.menu)
        self.icon.show()

    def _on_pause(self, paused: bool, callback) -> None:
        self.pause_action.setText("Resume listening" if paused else "Pause listening")
        callback(paused)

    def notify(self, message: str) -> None:
        self.icon.showMessage("Nuero", message, QSystemTrayIcon.MessageIcon.Warning, 8000)
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_tray.py -v`
Expected: 4 passed

- [ ] **Step 5: Commit**

```powershell
git add nuero/tray.py tests/test_tray.py
git commit -m "feat: tray icon and menu" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 18: Entry point (`main.py`)

**Files:**
- Create: `main.py`
- Test: `tests/test_main.py`

- [ ] **Step 1: Write the failing test `tests/test_main.py`**

```python
import logging

import main


def test_installer_command_uses_console_python(tmp_path):
    (tmp_path / "python.exe").write_text("")
    (tmp_path / "pythonw.exe").write_text("")
    command = main.installer_command("--voice", executable=str(tmp_path / "pythonw.exe"))
    assert command == [str(tmp_path / "python.exe"), str(main.ROOT / "install.py"), "--voice"]


def test_installer_command_falls_back_to_current_python(tmp_path):
    (tmp_path / "pythonw.exe").write_text("")
    command = main.installer_command("--passkey", executable=str(tmp_path / "pythonw.exe"))
    assert command[0] == str(tmp_path / "pythonw.exe")


def test_setup_logging_writes_to_file(tmp_path):
    log_file = tmp_path / "nuero.log"
    main.setup_logging(log_file)
    logging.getLogger("nuero.test").warning("hello log")
    for handler in logging.getLogger().handlers:
        handler.flush()
    assert "hello log" in log_file.read_text(encoding="utf-8")
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_main.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'main'`

- [ ] **Step 3: Create `main.py`**

```python
"""Start Nuero. Use `pythonw main.py` to run without a console window."""
import logging
import subprocess
import sys
import threading
from logging.handlers import RotatingFileHandler
from pathlib import Path

from PySide6.QtCore import QObject, Signal
from PySide6.QtWidgets import QApplication

from nuero.config import ROOT, load_api_key, load_settings

LOGO = ROOT / "assets" / "nuero_logo.png"
VOSK_DIR = ROOT / "assets" / "models" / "vosk-small"
SETUP_NEEDED = "Nuero isn't set up yet — run install.py"


class Bridge(QObject):
    """Carries messages from the pipeline thread to the Qt thread."""

    state = Signal(str)
    notice = Signal(str)


def setup_logging(path: Path = ROOT / "nuero.log") -> None:
    handler = RotatingFileHandler(path, maxBytes=1_000_000, backupCount=3, encoding="utf-8")
    handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(name)s: %(message)s"))
    root = logging.getLogger()
    root.handlers = [handler]
    root.setLevel(logging.INFO)


def installer_command(flag: str, executable: str = sys.executable) -> list[str]:
    python = Path(executable).with_name("python.exe")
    if not python.exists():
        python = Path(executable)
    return [str(python), str(ROOT / "install.py"), flag]


def open_installer(flag: str) -> None:
    subprocess.Popen(installer_command(flag), cwd=ROOT, creationflags=subprocess.CREATE_NEW_CONSOLE)


def build_pipeline(settings, api_key: str, lock, bridge: Bridge):
    from nuero.actions.writing import capture_foreground
    from nuero.brain import Brain
    from nuero.ears import Ears
    from nuero.pipeline import Pipeline
    from nuero.voice import Speaker
    from nuero.wake import WakeListener

    return Pipeline(
        wake=WakeListener(VOSK_DIR),
        ears=Ears(settings.listen_start_timeout_s, settings.listen_max_s),
        lock=lock,
        brain=Brain.from_key(api_key, settings.gemini_model),
        speaker=Speaker(settings.voice),
        emit=bridge.state.emit,
        notify=bridge.notice.emit,
        capture_window=capture_foreground,
    )


def main() -> int:
    setup_logging()
    log = logging.getLogger("nuero")
    settings = load_settings()

    app = QApplication(sys.argv)
    app.setQuitOnLastWindowClosed(False)

    from nuero.orb.window import OrbWindow
    from nuero.tray import Tray
    from nuero.voicelock import VoiceLock, resemblyzer_embedder

    orb = OrbWindow(settings.orb_size, settings.orb_margin)
    bridge = Bridge()
    bridge.state.connect(orb.set_state)
    lock = VoiceLock(
        ROOT / "voiceprint.npy", ROOT / "passkey.json",
        settings.voice_match_threshold, resemblyzer_embedder(),
    )

    api_key = load_api_key()
    pipeline = build_pipeline(settings, api_key, lock, bridge) if api_key and VOSK_DIR.is_dir() else None

    def set_paused(paused: bool) -> None:
        if pipeline:
            pipeline.paused = paused

    tray = Tray(
        LOGO,
        on_pause_toggled=set_paused,
        on_voice=lambda: open_installer("--voice"),
        on_passkey=lambda: open_installer("--passkey"),
        on_quit=app.quit,
        has_voiceprint=lock.has_voiceprint(),
    )
    bridge.notice.connect(tray.notify)

    if pipeline is None:
        log.error(SETUP_NEEDED)
        tray.notify(SETUP_NEEDED)
    else:
        threading.Thread(target=pipeline.run_forever, name="nuero-pipeline", daemon=True).start()
        app.aboutToQuit.connect(pipeline.stop)
        log.info("Nuero started")
    return app.exec()


if __name__ == "__main__":
    sys.exit(main())
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_main.py -v`
Expected: 3 passed

- [ ] **Step 5: Commit**

```powershell
git add main.py tests/test_main.py
git commit -m "feat: main entry point wiring orb, tray and pipeline" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 19: Installer (`install.py`)

**Files:**
- Create: `install.py`
- Test: `tests/test_install.py`

- [ ] **Step 1: Write the failing test `tests/test_install.py`**

```python
import zipfile

import pytest

import install


def test_extract_model_renames_top_folder(tmp_path):
    zip_path = tmp_path / "model.zip"
    with zipfile.ZipFile(zip_path, "w") as zf:
        zf.writestr("vosk-model-small-en-us-0.15/am/final.mdl", "x")
        zf.writestr("vosk-model-small-en-us-0.15/README", "r")
    target = tmp_path / "models" / "vosk-small"
    target.parent.mkdir()
    install.extract_model(zip_path, target)
    assert (target / "am" / "final.mdl").read_text() == "x"
    assert not (target.parent / "vosk-model-small-en-us-0.15").exists()


def test_pythonw_path_prefers_pythonw(tmp_path):
    (tmp_path / "python.exe").write_text("")
    (tmp_path / "pythonw.exe").write_text("")
    assert install.pythonw_path(str(tmp_path / "python.exe")) == tmp_path / "pythonw.exe"


def test_pythonw_path_falls_back(tmp_path):
    (tmp_path / "python.exe").write_text("")
    assert install.pythonw_path(str(tmp_path / "python.exe")) == tmp_path / "python.exe"


def test_check_python_rejects_old_versions():
    with pytest.raises(SystemExit):
        install.check_python((3, 10))
    install.check_python((3, 11))


def test_ten_enrollment_sentences():
    assert len(install.ENROLL_SENTENCES) == 10
```

- [ ] **Step 2: Run it to verify it fails**

Run: `.venv\Scripts\python -m pytest tests\test_install.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'install'`

- [ ] **Step 3: Create `install.py`**

```python
"""One-time Nuero setup.

    .venv\\Scripts\\python install.py            full setup
    .venv\\Scripts\\python install.py --voice    re-train the voiceprint
    .venv\\Scripts\\python install.py --passkey  change the passkey
"""
import argparse
import getpass
import os
import shutil
import subprocess
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
VOSK_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
VOSK_DIR = ROOT / "assets" / "models" / "vosk-small"
VOICEPRINT = ROOT / "voiceprint.npy"
PASSKEY = ROOT / "passkey.json"
ENROLL_SENTENCES = [
    "Hey Nuero, open my downloads folder.",
    "The quick brown fox jumps over the lazy dog.",
    "Please play some relaxing music on YouTube.",
    "What is the weather going to be like tomorrow?",
    "Turn the volume up a little bit.",
    "I need to write an email to my teacher.",
    "Search Google for the best laptops this year.",
    "Open Visual Studio Code and Google Chrome.",
    "My voice is my password, so listen carefully.",
    "Thank you Nuero, that is all for now.",
]


def check_python(version=sys.version_info) -> None:
    if tuple(version[:2]) < (3, 11):
        raise SystemExit("Nuero needs Python 3.11 or newer.")


def pip(*args: str) -> None:
    subprocess.check_call([sys.executable, "-m", "pip", "install", *args])


def install_requirements() -> None:
    print("Installing Python packages (this can take a few minutes)...")
    pip("-r", str(ROOT / "requirements.txt"))
    pip("torch", "--index-url", "https://download.pytorch.org/whl/cpu")
    pip("--no-deps", "resemblyzer")


def extract_model(zip_path, target: Path) -> None:
    target = Path(target)
    with zipfile.ZipFile(zip_path) as zf:
        top = zf.namelist()[0].split("/")[0]
        zf.extractall(target.parent)
    if target.exists():
        shutil.rmtree(target)
    (target.parent / top).rename(target)


def download_vosk(url: str = VOSK_URL, target: Path = VOSK_DIR) -> None:
    if (target / "am").is_dir():
        print("Wake-word model already downloaded.")
        return
    target.parent.mkdir(parents=True, exist_ok=True)
    print("Downloading the wake-word model (about 40 MB)...")
    fd, tmp = tempfile.mkstemp(suffix=".zip")
    os.close(fd)
    try:
        urllib.request.urlretrieve(url, tmp)
        extract_model(tmp, target)
    finally:
        os.remove(tmp)
    print("Wake-word model ready.")


def ask_api_key() -> None:
    from nuero.config import load_api_key, save_api_key

    if load_api_key():
        if input("A Gemini API key is already saved. Replace it? (y/N) ").strip().lower() != "y":
            return
    print("\nGet a free Gemini API key at https://aistudio.google.com/apikey")
    print("(sign in with Google, click 'Create API key', copy it).")
    key = ""
    while not key:
        key = getpass.getpass("Paste your Gemini API key (hidden): ").strip()
    save_api_key(key)
    print("API key saved to .env")


def _record(ears, prompt: str):
    while True:
        print(prompt)
        heard = ears.listen()
        if heard:
            return heard
        print("I didn't hear that clearly. Let's try again.")


def enroll_voice() -> None:
    import numpy as np

    from nuero.ears import Ears
    from nuero.voicelock import build_voiceprint, resemblyzer_embedder

    ears = Ears(start_timeout=8, max_seconds=10)
    print("\nVoice setup: read each sentence aloud in your normal voice.")
    clips = []
    for number, sentence in enumerate(ENROLL_SENTENCES, 1):
        clips.append(_record(ears, f'\n[{number}/{len(ENROLL_SENTENCES)}] Say: "{sentence}"').audio)
    print("Building your voiceprint...")
    np.save(VOICEPRINT, build_voiceprint(clips, resemblyzer_embedder()))
    print("Voiceprint saved.")


def choose_passkey() -> None:
    from nuero.ears import Ears
    from nuero.voicelock import check_passkey, normalize_passkey, save_passkey

    ears = Ears(start_timeout=8, max_seconds=10)
    if PASSKEY.exists():
        heard = _record(ears, "\nSay your CURRENT passkey:")
        if not check_passkey(heard.text, PASSKEY):
            raise SystemExit("That's not the current passkey. Nothing was changed.")
    while True:
        first = getpass.getpass("\nType your new passkey phrase, e.g. 'blue tiger seven' (hidden): ")
        if len(normalize_passkey(first).split()) < 2:
            print("Use at least two words.")
            continue
        if normalize_passkey(getpass.getpass("Type it again: ")) != normalize_passkey(first):
            print("Those don't match. Try again.")
            continue
        heard = _record(ears, "Now SAY your passkey out loud:")
        if normalize_passkey(heard.text) == normalize_passkey(first):
            break
        print(f'I heard "{heard.text}". Pick words that are easy to recognise and try again.')
    save_passkey(first, PASSKEY)
    print("Passkey saved.")


def pythonw_path(executable: str = sys.executable) -> Path:
    windowless = Path(executable).with_name("pythonw.exe")
    return windowless if windowless.exists() else Path(executable)


def create_startup_shortcut() -> None:
    import win32com.client

    startup = Path(os.environ["APPDATA"]) / "Microsoft/Windows/Start Menu/Programs/Startup"
    shortcut = win32com.client.Dispatch("WScript.Shell").CreateShortCut(str(startup / "Nuero.lnk"))
    shortcut.TargetPath = str(pythonw_path())
    shortcut.Arguments = f'"{ROOT / "main.py"}"'
    shortcut.WorkingDirectory = str(ROOT)
    shortcut.Description = "Nuero voice assistant"
    shortcut.save()
    print(f"Nuero will start automatically when you log in ({startup / 'Nuero.lnk'}).")


def main(argv=None) -> None:
    parser = argparse.ArgumentParser(description="Set up Nuero.")
    parser.add_argument("--voice", action="store_true", help="re-train the voiceprint only")
    parser.add_argument("--passkey", action="store_true", help="change the passkey only")
    args = parser.parse_args(argv)
    check_python()
    if args.voice or args.passkey:
        enroll_voice() if args.voice else choose_passkey()
        input("\nDone. Press Enter to close this window.")
        return
    install_requirements()
    download_vosk()
    ask_api_key()
    enroll_voice()
    choose_passkey()
    create_startup_shortcut()
    print("\nAll set! Start Nuero now with:  .venv\\Scripts\\pythonw main.py")


if __name__ == "__main__":
    main()
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `.venv\Scripts\python -m pytest tests\test_install.py -v`
Expected: 5 passed

- [ ] **Step 5: Run the whole suite**

Run: `.venv\Scripts\python -m pytest -q`
Expected: all tests pass

- [ ] **Step 6: Commit**

```powershell
git add install.py tests/test_install.py
git commit -m "feat: installer for model, API key, voiceprint, passkey, startup" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 20: First real run + manual checklist (owner does this)

**Files:**
- Possibly modify: `settings.json` (tuning only)

- [ ] **Step 1: Run the installer**

Run: `.venv\Scripts\python install.py`
Expected: packages install, the wake-word model downloads, you paste the Gemini key, read 10 sentences, choose and say a passkey, and see "All set!".
Check: `.env`, `voiceprint.npy`, `passkey.json`, `assets\models\vosk-small\am` exist, and `git status` does **not** list any of them.

- [ ] **Step 2: Start Nuero with a console (for the first run, so errors are visible)**

Run: `.venv\Scripts\python main.py`
Expected: the Nuero logo appears in the tray. Nothing else appears on screen.

- [ ] **Step 3: Go through the manual checklist** (spec §11). Tick each one:

1. Say "Hey Nuero" from your seat. The orb fades in bottom-right, above the taskbar, not in it.
2. Orb looks like the logo. The N coin-spins and the waves swirl smoothly.
3. "Hey Nuero, open Notepad" → Notepad opens, and Nuero says "Opening Notepad."
4. In Notepad: "Hey Nuero, write a short note saying I'll be late" → the text is typed into Notepad.
5. "Hey Nuero, search best laptops under 50000" → Chrome opens Google results.
6. "Hey Nuero, open Gmail" → mail.google.com opens.
7. "Hey Nuero, play Believer on YouTube" → the video opens and plays.
8. "Hey Nuero, volume 30", then "volume up" → 30, then 40.
9. "Hey Nuero, brightness 70" → the screen changes (or the polite "can't" message on an external monitor).
10. "Hey Nuero, open Downloads" → Explorer opens Downloads.
11. "Hey Nuero, find my resume" (create `resume.txt` on the Desktop first) → it opens.
12. "Hey Nuero, what is quantum physics?" and "who won the last India cricket match?" → spoken 1–3 sentence answers.
13. "Hey Nuero, shut down" → say "no" → "Okay, I won't." (Only test "yes" + "cancel" when you have saved your work.)
14. Ask someone else to say "Hey Nuero, open Notepad" → Nuero asks for the passkey. Wrong passkey 3 times → "Locked for 5 minutes."
15. Turn Wi-Fi off → "Hey Nuero, open Notepad" → grey orb + "I'm offline right now."
16. Tray → Pause listening → "Hey Nuero" does nothing. Resume → it works again.
17. Check `nuero.log` for errors.

- [ ] **Step 4: Tune if needed**

- Your own voice keeps getting asked for the passkey → lower `voice_match_threshold` in `settings.json` to `0.75`. The log line `Voice match score` shows your real scores.
- Others pass without a passkey → raise it to `0.85`.
- It cuts you off mid-sentence → raise `listen_max_s`.

Restart `main.py` after each change.

- [ ] **Step 5: Confirm auto-start**

Sign out and back in. Expected: the Nuero tray icon appears with no console window, and "Hey Nuero" works.

- [ ] **Step 6: Commit any tuning**

```powershell
git add settings.json
git commit -m "chore: tune settings after first real run" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

(Skip this commit if nothing changed.)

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

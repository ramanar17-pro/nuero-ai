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


def best_match(name: str, shortcuts: dict[str, Path], fuzzy: bool = True) -> Path | None:
    query = " ".join(name.lower().split())
    query = ALIASES.get(query, query)
    if query in shortcuts:
        return shortcuts[query]
    for matches in (lambda k: k.startswith(query), lambda k: query in k):
        hits = sorted((k for k in shortcuts if matches(k)), key=len)
        if hits:
            return shortcuts[hits[0]]
    if not fuzzy:
        return None
    close = difflib.get_close_matches(query, list(shortcuts), n=1, cutoff=0.6)
    return shortcuts[close[0]] if close else None


def open_app(name: str, dirs: list[Path] | None = None) -> str:
    shortcut = best_match(name, list_shortcuts(dirs or start_menu_dirs()))
    if shortcut is None:
        return f"I couldn't find an app called {name}."
    os.startfile(shortcut)
    return f"Opening {shortcut.stem}."

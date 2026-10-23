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

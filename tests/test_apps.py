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


def test_strict_match_skips_spelling_guesses(tmp_path):
    # Real case: "resume" fuzzy-matched a "README" shortcut.
    shortcuts = {"readme": tmp_path / "README.lnk", "notepad": tmp_path / "Notepad.lnk"}
    assert apps.best_match("resume", shortcuts) is not None
    assert apps.best_match("resume", shortcuts, fuzzy=False) is None
    assert apps.best_match("notepad", shortcuts, fuzzy=False) is not None


def test_open_app_unknown(menu, started):
    assert apps.open_app("photoshop", dirs=menu) == "I couldn't find an app called photoshop."
    assert started == []

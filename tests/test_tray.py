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

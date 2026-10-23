from nuero.config import ROOT
from nuero.tray import Tray

LOGO = ROOT / "assets" / "nuero_logo.png"


def make_tray(events, has_voiceprint, password="testpass#"):
    return Tray(
        LOGO,
        on_pause_toggled=lambda paused: events.append(("pause", paused)),
        on_voice=lambda: events.append("voice"),
        on_passkey=lambda: events.append("passkey"),
        on_quit=lambda: events.append("quit"),
        has_voiceprint=has_voiceprint,
        ask_password=lambda: password,
        check_password=lambda text: text == "testpass#",
    )


def labels(tray):
    return [a.text() for a in tray.menu.actions() if not a.isSeparator()]


def trigger(tray, label):
    next(a for a in tray.menu.actions() if a.text() == label).trigger()


def test_menu_labels_without_voiceprint(qapp):
    assert labels(make_tray([], has_voiceprint=False)) == [
        "Pause listening", "Set up my voice", "Change passkey", "Quit",
    ]


def test_menu_labels_with_voiceprint(qapp):
    assert "Re-train my voice" in labels(make_tray([], has_voiceprint=True))


def test_pause_toggles_and_relabels(qapp):
    events = []
    tray = make_tray(events, has_voiceprint=True)
    trigger(tray, "Pause listening")
    assert events == [("pause", True)]
    assert tray.pause_action.text() == "Resume listening"
    trigger(tray, "Resume listening")
    assert events[-1] == ("pause", False)
    assert tray.pause_action.text() == "Pause listening"


def test_other_actions_call_back_with_right_password(qapp):
    events = []
    tray = make_tray(events, has_voiceprint=True)
    for label in ("Re-train my voice", "Change passkey", "Quit"):
        trigger(tray, label)
    assert events == ["voice", "passkey", "quit"]


def test_wrong_password_blocks_every_option(qapp):
    events = []
    tray = make_tray(events, has_voiceprint=True, password="guess")
    notices = []
    tray.notify = notices.append
    for label in ("Pause listening", "Re-train my voice", "Change passkey", "Quit"):
        trigger(tray, label)
    assert events == []
    assert tray.pause_action.text() == "Pause listening"
    assert notices == ["Wrong password"] * 4


def test_cancelled_password_does_nothing_quietly(qapp):
    events = []
    tray = make_tray(events, has_voiceprint=True, password=None)
    notices = []
    tray.notify = notices.append
    trigger(tray, "Quit")
    assert events == [] and notices == []

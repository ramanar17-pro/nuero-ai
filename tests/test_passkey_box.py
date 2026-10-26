import threading

from PySide6.QtCore import Qt
from PySide6.QtWidgets import QLineEdit

from nuero.orb.passkey_box import PasskeyAsker, PasskeyBox, box_position


def test_box_sits_just_under_the_drop():
    # orb window at (850, 804), 220 px; the drop is in its middle, so the bar fits under it
    x, y = box_position((0, 0, 1920, 1032), orb_size=220, margin=8, width=260, height=34)
    assert x == 830
    assert 804 + 160 <= y and y + 34 <= 804 + 220


def test_typing_shows_dots_only(qapp):
    box = PasskeyBox(220, 8)
    field = box.findChild(QLineEdit)
    assert field.echoMode() == QLineEdit.EchoMode.Password


def test_enter_hands_over_the_text_and_clears_it(qapp):
    box = PasskeyBox(220, 8)
    got = []
    box.submitted.connect(got.append)
    box.open()
    field = box.findChild(QLineEdit)
    field.setText("blue tigers singing")
    field.returnPressed.emit()
    assert got == ["blue tigers singing"]
    assert field.text() == ""  # nothing stays behind


def test_escape_closes_it(qapp):
    from PySide6.QtGui import QKeyEvent
    from PySide6.QtCore import QEvent

    box = PasskeyBox(220, 8)
    closed = []
    box.closed.connect(lambda: closed.append(True))
    box.open()
    box.keyPressEvent(QKeyEvent(QEvent.Type.KeyPress, Qt.Key.Key_Escape, Qt.KeyboardModifier.NoModifier))
    assert closed == [True]
    assert not box.isVisible()


def test_asker_waits_for_the_typed_passkey(qapp):
    box = PasskeyBox(220, 8)
    asker = PasskeyAsker(box, timeout_s=5)
    result = []
    worker = threading.Thread(target=lambda: result.append(asker.ask()))
    worker.start()
    for _ in range(200):  # let the Qt thread show the box
        qapp.processEvents()
        if box.isVisible():
            break
    box.submitted.emit("blue tigers singing")
    worker.join(2)
    assert result == ["blue tigers singing"]


def test_asker_gives_none_when_nothing_is_typed(qapp):
    asker = PasskeyAsker(PasskeyBox(220, 8), timeout_s=0.05)
    assert asker.ask() is None

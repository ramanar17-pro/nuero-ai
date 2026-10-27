from PySide6.QtCore import Qt
from PySide6.QtGui import QImage

from nuero.orb.window import OrbWindow, orb_position


def make(level=0.0):
    return OrbWindow(220, 8, level_source=lambda: level, grab_screen=False)


def snapshot(orb):
    image = QImage(220, 220, QImage.Format.Format_ARGB32_Premultiplied)
    image.fill(Qt.GlobalColor.transparent)
    orb.render(image)
    return image


def test_orb_sits_centred_just_above_the_taskbar():
    assert orb_position((0, 0, 1920, 1032), 220, 8) == (850, 804)


def test_window_is_a_click_through_tool_window(qapp):
    flags = make().windowFlags()
    assert flags & Qt.WindowType.WindowTransparentForInput
    assert flags & Qt.WindowType.WindowStaysOnTopHint
    assert flags & Qt.WindowType.FramelessWindowHint


def test_drop_follows_the_voice_level(qapp):
    orb = make(level=0.8)
    orb.set_state("listening")
    assert orb.current_level() == 0.8
    orb.set_state("speaking")
    assert orb.current_level() == 0.8
    orb._finish_hide()


def test_thinking_moves_on_its_own(qapp):
    orb = make(level=0.0)
    orb.set_state("thinking")
    assert orb.current_level() > 0.1  # no sound while thinking, but the colours still swirl
    orb._finish_hide()


def test_shows_a_water_drop(qapp):
    orb = make()
    orb.set_state("listening")
    image = snapshot(orb)
    assert image.pixelColor(110, 110).alpha() > 150
    assert image.pixelColor(2, 2).alpha() == 0
    orb._finish_hide()


def test_orb_stays_on_screen_after_a_reply(qapp):
    orb = make()
    orb.set_state("speaking")
    orb.set_state("hide")
    assert orb.isVisible()
    assert orb.state == "awake"
    assert not orb._hide_timer.isActive()
    orb._finish_hide()


def test_doze_keeps_the_orb_visible_but_dimmed(qapp):
    orb = make()
    orb.set_state("listening")
    bright = snapshot(orb).pixelColor(110, 110).alpha()
    orb.set_state("doze")
    assert orb.isVisible() and orb.state == "doze"
    assert snapshot(orb).pixelColor(110, 110).alpha() < 0.6 * bright
    orb._finish_hide()


def test_offline_drop_is_grey(qapp):
    orb = make(level=0.6)
    orb.set_state("listening")
    c = snapshot(orb).pixelColor(110, 110)
    orb.set_state("offline")
    g = snapshot(orb).pixelColor(110, 110)
    spread = lambda col: max(col.red(), col.green(), col.blue()) - min(col.red(), col.green(), col.blue())
    assert spread(g) < spread(c)
    orb._finish_hide()


def test_sleep_waits_then_hides(qapp):
    orb = make()
    orb.set_state("speaking")
    orb.set_state("sleep")
    assert orb.isVisible()
    assert orb._hide_timer.isActive()
    orb._finish_hide()
    assert not orb.isVisible()
    assert orb.state == "idle"


def test_orb_goes_back_to_its_place_every_time(qapp):
    # Real (27 Oct): the orb appeared while a full-screen app ran at 1280x720 and stayed in the
    # middle of the screen after it went back to 1920x1080.
    orb = make()
    orb.set_state("listening")
    home = orb.pos()
    orb.move(5, 5)
    orb.set_state("doze")
    assert orb.pos() == home

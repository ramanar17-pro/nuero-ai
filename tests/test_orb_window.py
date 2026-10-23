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


def test_orb_stays_on_screen_after_a_reply(qapp):
    orb = OrbWindow(110, 16)
    orb.set_state("speaking")
    orb.set_state("hide")
    assert orb.isVisible()
    assert orb.state == "awake"
    assert not orb._hide_timer.isActive()
    orb._finish_hide()


def test_doze_keeps_the_orb_visible_but_dimmed(qapp):
    orb = OrbWindow(110, 16)
    orb.set_state("listening")
    orb.set_state("doze")
    assert orb.isVisible()
    assert orb.state == "doze"
    image = QImage(110, 110, QImage.Format.Format_ARGB32)
    image.fill(Qt.GlobalColor.transparent)
    orb.render(image)
    assert image.pixelColor(55, 55).alpha() < 160  # see-through, not solid
    orb._finish_hide()


def test_sleep_waits_then_hides(qapp):
    orb = OrbWindow(110, 16)
    orb.set_state("speaking")
    orb.set_state("sleep")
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

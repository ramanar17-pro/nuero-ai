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

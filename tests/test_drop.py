import pytest
from PySide6.QtCore import Qt
from PySide6.QtGui import QColor, QImage, QPainter

from nuero.orb.drop import draw_drop, heartbeat

SIZE = 220


def render(level=0.0, t=1.0, background=None, grey=False):
    image = QImage(SIZE, SIZE, QImage.Format.Format_ARGB32_Premultiplied)
    image.fill(Qt.GlobalColor.transparent)
    painter = QPainter(image)
    try:
        draw_drop(painter, SIZE, t, level, background=background, grey=grey)
    finally:
        painter.end()  # an unfinished painter crashes Qt
    return image


def colourfulness(c: QColor) -> int:
    return max(c.red(), c.green(), c.blue()) - min(c.red(), c.green(), c.blue())


def test_heartbeat_stays_between_zero_and_one_and_beats():
    values = [heartbeat(i / 100) for i in range(200)]
    assert 0.0 <= min(values) and max(values) <= 1.0
    assert max(values) > 0.9 and min(values) < 0.05


def test_drop_is_a_solid_round_drop_with_clear_surroundings(qapp):
    image = render()
    assert image.pixelColor(SIZE // 2, SIZE // 2).alpha() > 150  # dense water, not see-through
    assert image.pixelColor(2, 2).alpha() == 0  # nothing drawn in the corners: no rim, no box


def test_no_white_glow_when_speaking_loudly(qapp):
    # The owner asked for no glowing white: colours must stay colours at full volume.
    image = render(level=1.0, t=3.15)
    for x in range(SIZE // 2 - 30, SIZE // 2 + 31, 10):
        c = image.pixelColor(x, SIZE // 2)
        assert not (c.red() > 235 and c.green() > 235 and c.blue() > 235), (x, c.name())


def test_voice_makes_the_colours_stronger(qapp):
    quiet = colourfulness(render(level=0.0, t=2.0).pixelColor(SIZE // 2 - 15, SIZE // 2))
    loud = colourfulness(render(level=1.0, t=2.0).pixelColor(SIZE // 2 - 15, SIZE // 2))
    assert loud > quiet


def test_screen_behind_shows_through_magnified(qapp):
    stripes = QImage(SIZE, SIZE, QImage.Format.Format_ARGB32_Premultiplied)
    stripes.fill(QColor(255, 140, 0))
    plain = render(background=None).pixelColor(SIZE // 2, SIZE // 2 + 10)
    seen = render(background=stripes).pixelColor(SIZE // 2, SIZE // 2 + 10)
    assert seen.red() > plain.red()  # the orange screen tints the water


def test_offline_drop_is_grey(qapp):
    colour = colourfulness(render(level=0.6).pixelColor(SIZE // 2, SIZE // 2))
    grey = colourfulness(render(level=0.6, grey=True).pixelColor(SIZE // 2, SIZE // 2))
    assert grey < colour


@pytest.mark.parametrize("level", [-1.0, 5.0])
def test_out_of_range_levels_are_safe(qapp, level):
    render(level=level)

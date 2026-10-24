"""The new orb: a realistic 3D water drop on the screen, with Siri-style glowing lights inside.

No letter, no rim, no white glow. `level` (0..1) is how loud the voice is right now: the drop
swells like a heartbeat and the lights swirl faster and grow stronger. At 0 it only breathes.
"""
import math

from PySide6.QtCore import QPointF, QRectF, Qt
from PySide6.QtGui import QColor, QPainter, QPainterPath, QRadialGradient

# Siri-style lights swirling inside the water: (color, orbit x speed, orbit y speed, phase).
# They are mixed normally, so overlaps stay coloured (the owner didn't want a white glow).
LIGHTS = (
    (QColor(255, 45, 150), 0.83, 1.11, 0.0),   # magenta
    (QColor(40, 120, 255), -1.07, 0.71, 1.9),  # blue
    (QColor(40, 230, 220), 0.61, -0.97, 3.7),  # cyan
    (QColor(150, 70, 255), -0.73, -1.23, 5.1), # purple
)


def heartbeat(t: float, bpm: float = 72) -> float:
    """0..1 double-thump pulse ("lub-dub"), like a heartbeat."""
    phase = (t * bpm / 60.0) % 1.0
    lub = math.exp(-((phase - 0.08) / 0.05) ** 2)
    dub = 0.6 * math.exp(-((phase - 0.30) / 0.06) ** 2)
    return min(1.0, lub + dub)


def draw_drop(painter: QPainter, size: int, t: float, level: float, background=None,
              grey: bool = False) -> None:
    """A realistic water drop sitting on the screen, with Siri-style lights inside.

    background: an image of the screen behind the drop (same size as the drop's window). Like a
    real drop, it is shown slightly magnified inside the water. Without it the drop is plain glass.
    grey: offline look (no internet): the colours fade to grey.
    """
    painter.setRenderHint(QPainter.RenderHint.Antialiasing)
    painter.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform)
    painter.setPen(Qt.PenStyle.NoPen)
    level = max(0.0, min(1.0, level))
    center = QPointF(size / 2, size / 2 - size * 0.02)
    breathe = 0.010 * math.sin(2 * math.pi * t / 4.0)
    radius = size * 0.26 * (1 + breathe + 0.06 * level * heartbeat(t))  # heartbeat: a gentle swell
    drop = QPainterPath()
    drop.addEllipse(center, radius, radius)

    # 1. shadow on the screen (light comes from the top-left), with light focused inside it
    sc = QPointF(center.x() + radius * 0.28, center.y() + radius * 0.30)
    shadow = QRadialGradient(sc, radius * 1.15)
    shadow.setColorAt(0.70, QColor(0, 0, 0, 55))
    shadow.setColorAt(1.00, QColor(0, 0, 0, 0))
    painter.setBrush(shadow)
    painter.drawEllipse(sc, radius * 1.15, radius * 1.15)
    focus = QRadialGradient(QPointF(center.x() + radius * 0.55, center.y() + radius * 0.62), radius * 0.45)
    focus.setColorAt(0, QColor(255, 255, 255, 120))
    focus.setColorAt(1, QColor(255, 255, 255, 0))
    painter.setBrush(focus)
    painter.drawEllipse(QPointF(center.x() + radius * 0.55, center.y() + radius * 0.62), radius * 0.45, radius * 0.38)

    # 2. the water: whatever is behind it, magnified, like looking through a real drop
    painter.save()
    painter.setClipPath(drop)
    if background is not None and not background.isNull():
        zoom = 1.35
        w, h = background.width() * zoom, background.height() * zoom
        painter.setOpacity(0.45)  # dense water: the screen behind shows through only faintly
        painter.drawImage(QRectF(center.x() - center.x() * zoom, center.y() - center.y() * zoom, w, h), background)
        painter.setOpacity(1.0)
    body = QRadialGradient(QPointF(center.x() - radius * 0.25, center.y() - radius * 0.3), radius * 1.3)
    body.setColorAt(0.0, QColor(120, 170, 225, 120))
    body.setColorAt(0.7, QColor(60, 110, 185, 165))
    body.setColorAt(1.0, QColor(25, 55, 120, 200))
    painter.fillPath(drop, body)

    # 3. Siri-style lights inside the water: faint when quiet, glowing while speaking.
    #    Mixed normally (not added), so overlaps stay coloured instead of turning white.
    spin = t * (0.5 + 1.6 * level)
    for color, sx, sy, phase in LIGHTS:
        orbit = radius * (0.26 + 0.10 * level)
        pos = QPointF(center.x() + orbit * math.sin(sx * spin + phase),
                      center.y() + orbit * 0.8 * math.cos(sy * spin + phase))
        light = QRadialGradient(pos, radius * (0.50 + 0.30 * level))
        glow = QColor(color)
        glow.setAlpha(int(35 + 130 * level))
        light.setColorAt(0.0, glow)
        glow.setAlpha(0)
        light.setColorAt(1.0, glow)
        painter.fillPath(drop, light)

    # 4. the dark edge of a real drop (its curved side reflects darker surroundings)
    edge = QRadialGradient(center, radius)
    edge.setColorAt(0.72, QColor(0, 0, 0, 0))
    edge.setColorAt(0.93, QColor(10, 20, 40, 70))
    edge.setColorAt(1.00, QColor(10, 20, 40, 150))
    painter.fillPath(drop, edge)

    if grey:
        painter.fillPath(drop, QColor(120, 120, 125, 200))
    painter.restore()

    # 5. highlights: one small sharp reflection where the light hits, and a faint second one opposite
    painter.save()
    painter.translate(center.x() - radius * 0.40, center.y() - radius * 0.44)
    painter.rotate(-40)
    soft = QRadialGradient(QPointF(0, 0), radius * 0.30)
    soft.setColorAt(0, QColor(255, 255, 255, 120))
    soft.setColorAt(1, QColor(255, 255, 255, 0))
    painter.setBrush(soft)
    painter.drawEllipse(QPointF(0, 0), radius * 0.30, radius * 0.20)
    painter.setBrush(QColor(255, 255, 255, 240))
    painter.drawEllipse(QPointF(0, 0), radius * 0.13, radius * 0.07)
    painter.restore()
    painter.setBrush(QColor(255, 255, 255, 90))
    painter.drawEllipse(QPointF(center.x() + radius * 0.52, center.y() + radius * 0.50), radius * 0.06, radius * 0.035)

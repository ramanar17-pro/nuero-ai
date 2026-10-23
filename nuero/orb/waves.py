"""Glowing ribbon waves that swirl around the N."""
import math

from PySide6.QtCore import QPointF, QRectF, Qt
from PySide6.QtGui import QColor, QPen

WAVE_TILTS = (0, 36, 72, 108, 144)


def pulse(t_seconds: float, period: float = 0.6) -> float:
    return 0.5 + 0.5 * math.sin(2 * math.pi * t_seconds / period)


def draw_waves(painter, center: QPointF, radius: float, angle_deg: float, glow: float = 0.0) -> None:
    painter.save()
    painter.translate(center)
    painter.rotate(angle_deg)
    painter.setBrush(Qt.BrushStyle.NoBrush)
    for i, tilt in enumerate(WAVE_TILTS):
        painter.save()
        painter.rotate(tilt)
        rx = radius * 0.9
        ry = radius * (0.30 + 0.08 * (i % 2))
        rect = QRectF(-rx, -ry, 2 * rx, 2 * ry)
        for width, opacity in ((0.16, 0.10 + 0.15 * glow), (0.07, 0.25 + 0.25 * glow), (0.025, 0.85)):
            painter.setPen(QPen(QColor.fromRgbF(0.15, 0.55, 1.0, min(opacity, 1.0)), radius * width))
            painter.drawEllipse(rect)
        painter.restore()
    painter.restore()

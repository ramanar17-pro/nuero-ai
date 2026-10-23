"""The glowing ribbon-style N, spinning like a coin around its vertical axis."""
import math

from PySide6.QtCore import QPointF, Qt
from PySide6.QtGui import QColor, QPainterPath, QPen

GLOW_LAYERS = ((0.30, 0.16), (0.20, 0.32), (0.13, 1.0))  # (stroke width / size, opacity)
MIN_SCALE = 0.04


def coin_scale(angle_deg: float) -> float:
    return math.cos(math.radians(angle_deg))


def n_path(size: float) -> QPainterPath:
    half_h = size / 2
    half_w = size * 0.36
    path = QPainterPath(QPointF(-half_w, half_h))
    path.lineTo(-half_w, -half_h)
    path.lineTo(half_w, half_h)
    path.lineTo(half_w, -half_h)
    return path


def _pen(color: QColor, width: float) -> QPen:
    pen = QPen(color, width)
    pen.setJoinStyle(Qt.PenJoinStyle.BevelJoin)
    pen.setCapStyle(Qt.PenCapStyle.FlatCap)
    return pen


def draw_n(painter, center: QPointF, size: float, angle_deg: float) -> None:
    scale = coin_scale(angle_deg)
    if abs(scale) < MIN_SCALE:
        scale = math.copysign(MIN_SCALE, scale)
    light = 0.55 + 0.45 * abs(scale)  # dimmer when edge-on
    path = n_path(size)
    painter.save()
    painter.translate(center)
    painter.scale(scale, 1.0)
    painter.setBrush(Qt.BrushStyle.NoBrush)
    for width, opacity in GLOW_LAYERS:
        painter.setPen(_pen(QColor.fromRgbF(0.35 * light, 0.75 * light, 1.0 * light, opacity), size * width))
        painter.drawPath(path)
    painter.setPen(_pen(QColor.fromRgbF(0.92 * light, 0.98 * light, 1.0 * light, 1.0), size * 0.05))
    painter.drawPath(path)
    painter.restore()

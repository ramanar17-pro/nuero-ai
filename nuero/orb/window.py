"""Frameless, click-through orb that floats just above the taskbar."""
from PySide6.QtCore import QAbstractAnimation, QElapsedTimer, QPointF, QPropertyAnimation, Qt, QTimer
from PySide6.QtGui import QColor, QGuiApplication, QImage, QPainter, QPainterPath, QPen, QRadialGradient
from PySide6.QtWidgets import QWidget

from nuero.orb.n_layer import draw_n
from nuero.orb.waves import draw_waves, pulse

# Seconds per full turn: (N coin spin, waves). Waves turn counter-clockwise.
SPEEDS = {
    "awake": (4.0, 9.0),  # on screen between commands, until "turn off"
    "doze": (6.0, 14.0),  # conversation closed after quiet: dimmed, say "Hey Nuero" again
    "listening": (2.5, 6.0),
    "thinking": (1.0, 3.0),
    "speaking": (2.5, 6.0),
    "offline": (2.5, 6.0),
}
HIDE_DELAY_MS = 2000
DOZE_OPACITY = 0.4
FADE_IN_MS = 200
FADE_OUT_MS = 300
FRAME_MS = 16


def orb_position(available: tuple[int, int, int, int], size: int, margin: int) -> tuple[int, int]:
    x, y, width, height = available
    return x + width - size - margin, y + height - size - margin


def advance(angle: float, period_s: float, dt_s: float) -> float:
    return (angle + 360.0 * dt_s / period_s) % 360.0


def draw_base(painter, center: QPointF, radius: float) -> None:
    gradient = QRadialGradient(center, radius)
    gradient.setColorAt(0.0, QColor(10, 60, 170))
    gradient.setColorAt(0.7, QColor(4, 25, 90))
    gradient.setColorAt(1.0, QColor(2, 8, 35))
    painter.setPen(QPen(QColor(215, 218, 225), radius * 0.07))
    painter.setBrush(gradient)
    painter.drawEllipse(center, radius, radius)


def render_orb(painter, size: int, n_angle: float, wave_angle: float, glow: float, grey: bool) -> None:
    painter.setRenderHint(QPainter.RenderHint.Antialiasing)
    center = QPointF(size / 2, size / 2)
    radius = size * 0.46
    draw_base(painter, center, radius)
    painter.save()
    clip = QPainterPath()
    clip.addEllipse(center, radius * 0.95, radius * 0.95)
    painter.setClipPath(clip)
    draw_waves(painter, center, radius * 0.95, wave_angle, glow)
    draw_n(painter, center, size * 0.36, n_angle)
    painter.restore()
    if grey:
        painter.setPen(Qt.PenStyle.NoPen)
        painter.setBrush(QColor(110, 110, 110, 170))
        painter.drawEllipse(center, radius, radius)


class OrbWindow(QWidget):
    def __init__(self, size: int = 110, margin: int = 16):
        flags = (
            Qt.WindowType.FramelessWindowHint
            | Qt.WindowType.WindowStaysOnTopHint
            | Qt.WindowType.Tool
            | Qt.WindowType.WindowTransparentForInput
            | Qt.WindowType.WindowDoesNotAcceptFocus
        )
        super().__init__(None, flags)
        self.setAttribute(Qt.WidgetAttribute.WA_TranslucentBackground)
        self.setAttribute(Qt.WidgetAttribute.WA_ShowWithoutActivating)
        self.setFixedSize(size, size)
        self._margin = margin
        self.state = "idle"
        self.n_angle = 0.0
        self.wave_angle = 0.0
        self._elapsed = 0.0
        self._clock = QElapsedTimer()
        self._frame_timer = QTimer(self)
        self._frame_timer.setInterval(FRAME_MS)
        self._frame_timer.timeout.connect(self._tick)
        self._hide_timer = QTimer(self)
        self._hide_timer.setSingleShot(True)
        self._hide_timer.timeout.connect(self._fade_out)
        self._fade = QPropertyAnimation(self, b"windowOpacity", self)
        self._fade.finished.connect(self._on_fade_finished)

    def set_state(self, state: str) -> None:
        if state == "sleep":
            self._hide_timer.start(HIDE_DELAY_MS)
            return
        if state == "hide":  # a command finished: stay on screen
            state = "awake"
        self._hide_timer.stop()
        self.state = state
        fading_out = self._fade.state() == QAbstractAnimation.State.Running and self._fade.endValue() == 0.0
        if not self.isVisible() or fading_out:
            self._fade_in()
        self.update()

    def advance_frame(self, dt: float) -> None:
        n_period, wave_period = SPEEDS.get(self.state, SPEEDS["listening"])
        self.n_angle = advance(self.n_angle, n_period, dt)
        self.wave_angle = advance(self.wave_angle, -wave_period, dt)
        self._elapsed += dt

    def paintEvent(self, event) -> None:
        glow = pulse(self._elapsed) if self.state == "speaking" else 0.0
        if self.state == "doze":
            # Draw the whole orb first, then dim it once (dimming each overlapping layer adds up).
            image = QImage(self.size(), QImage.Format.Format_ARGB32_Premultiplied)
            image.fill(Qt.GlobalColor.transparent)
            layer = QPainter(image)
            render_orb(layer, self.width(), self.n_angle, self.wave_angle, glow, False)
            layer.end()
            painter = QPainter(self)
            painter.setOpacity(DOZE_OPACITY)
            painter.drawImage(0, 0, image)
            painter.end()
            return
        painter = QPainter(self)
        render_orb(painter, self.width(), self.n_angle, self.wave_angle, glow, self.state == "offline")
        painter.end()

    def _place(self) -> None:
        screen = QGuiApplication.primaryScreen().availableGeometry()
        x, y = orb_position((screen.x(), screen.y(), screen.width(), screen.height()), self.width(), self._margin)
        self.move(x, y)

    def _fade_in(self) -> None:
        if not self.isVisible():
            self._place()
            self.setWindowOpacity(0.0)
            self.show()
            self._clock.start()
            self._frame_timer.start()
        self._animate_to(1.0, FADE_IN_MS)

    def _fade_out(self) -> None:
        self._animate_to(0.0, FADE_OUT_MS)

    def _animate_to(self, value: float, duration_ms: int) -> None:
        self._fade.stop()
        self._fade.setDuration(duration_ms)
        self._fade.setStartValue(self.windowOpacity())
        self._fade.setEndValue(value)
        self._fade.start()

    def _on_fade_finished(self) -> None:
        if self._fade.endValue() == 0.0:
            self._finish_hide()

    def _finish_hide(self) -> None:
        self._frame_timer.stop()
        self.hide()
        self.state = "idle"

    def _tick(self) -> None:
        self.advance_frame(self._clock.restart() / 1000.0)
        self.update()

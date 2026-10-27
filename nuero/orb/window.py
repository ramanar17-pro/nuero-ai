"""Frameless, click-through water-drop orb, centred just above the taskbar.

It reacts to sound: the owner's voice while listening, Nuero's own voice while speaking.
"""
import ctypes
import math

from PySide6.QtCore import QAbstractAnimation, QElapsedTimer, QPropertyAnimation, Qt, QTimer
from PySide6.QtGui import QGuiApplication, QImage, QPainter
from PySide6.QtWidgets import QWidget

from nuero.orb.drop import draw_drop

HIDE_DELAY_MS = 2000
DOZE_OPACITY = 0.4
FADE_IN_MS = 200
FADE_OUT_MS = 300
FRAME_MS = 16
GRAB_MS = 150  # how often the screen behind the drop is looked at, for the magnifying effect
WDA_EXCLUDEFROMCAPTURE = 0x11  # Windows: keep this window out of screen captures (and out of its own view)


def orb_position(available: tuple[int, int, int, int], size: int, margin: int) -> tuple[int, int]:
    """Centred horizontally, just above the taskbar."""
    x, y, width, height = available
    return x + (width - size) // 2, y + height - size - margin


class OrbWindow(QWidget):
    def __init__(self, size: int = 220, margin: int = 8, level_source=lambda: 0.0, grab_screen: bool = True):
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
        self._level_source = level_source  # 0..1: how loud the voice is right now
        self.state = "idle"
        self._elapsed = 0.0
        self._behind = None  # what is on screen behind the drop
        self._clock = QElapsedTimer()
        self._frame_timer = QTimer(self)
        self._frame_timer.setInterval(FRAME_MS)
        self._frame_timer.timeout.connect(self._tick)
        self._grab_timer = QTimer(self)
        self._grab_timer.setInterval(GRAB_MS)
        self._grab_timer.timeout.connect(self._grab_behind)
        self._grab_screen = grab_screen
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
        self._place()  # the screen may have changed size since (real: a full-screen app at 1280x720)
        self.state = state
        fading_out = self._fade.state() == QAbstractAnimation.State.Running and self._fade.endValue() == 0.0
        if not self.isVisible() or fading_out:
            self._fade_in()
        self.update()

    def current_level(self) -> float:
        if self.state == "thinking":  # no sound while thinking, but the colours keep swirling
            return 0.35 + 0.15 * math.sin(2 * math.pi * 1.2 * self._elapsed)
        if self.state in ("doze", "offline"):
            return 0.0
        return max(0.0, min(1.0, self._level_source()))

    def paintEvent(self, event) -> None:
        offline = self.state == "offline"
        if self.state == "doze":
            # Draw the whole drop first, then dim it once (dimming each overlapping layer adds up).
            image = QImage(self.size(), QImage.Format.Format_ARGB32_Premultiplied)
            image.fill(Qt.GlobalColor.transparent)
            layer = QPainter(image)
            draw_drop(layer, self.width(), self._elapsed, 0.0, self._behind)
            layer.end()
            painter = QPainter(self)
            painter.setOpacity(DOZE_OPACITY)
            painter.drawImage(0, 0, image)
            painter.end()
            return
        painter = QPainter(self)
        draw_drop(painter, self.width(), self._elapsed, self.current_level(), self._behind, grey=offline)
        painter.end()

    def showEvent(self, event) -> None:
        super().showEvent(event)
        try:  # hide this window from screen captures, so it can look at the screen behind itself
            ctypes.windll.user32.SetWindowDisplayAffinity(int(self.winId()), WDA_EXCLUDEFROMCAPTURE)
        except (AttributeError, OSError):
            self._grab_screen = False  # not Windows / too old: plain glass instead of magnifying

    def _grab_behind(self) -> None:
        if not self._grab_screen or not self.isVisible():
            return
        shot = QGuiApplication.primaryScreen().grabWindow(0, self.x(), self.y(), self.width(), self.height())
        if not shot.isNull():
            self._behind = shot.toImage().scaled(self.width(), self.height())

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
            if self._grab_screen:
                self._grab_timer.start()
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
        self._grab_timer.stop()
        self.hide()
        self.state = "idle"

    def _tick(self) -> None:
        self._elapsed += self._clock.restart() / 1000.0
        self.update()

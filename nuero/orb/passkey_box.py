"""The bar under the drop where a passkey is typed (shown as dots), when Nuero doesn't know the voice."""
import ctypes
import queue

from PySide6.QtCore import QObject, Qt, QTimer, Signal
from PySide6.QtGui import QGuiApplication
from PySide6.QtWidgets import QHBoxLayout, QLineEdit, QWidget

from nuero.orb.window import orb_position

WIDTH = 260
HEIGHT = 34
CLOSE_AFTER_MS = 60_000  # nobody typed: the box closes and Nuero turns off


def box_position(available, orb_size: int, margin: int, width: int = WIDTH, height: int = HEIGHT):
    """Centred under the drop, inside the bottom of the orb's window (the drop is about half of it)."""
    orb_x, orb_y = orb_position(available, orb_size, margin)
    return orb_x + (orb_size - width) // 2, orb_y + orb_size - height - 6


def _bring_to_front(hwnd: int) -> None:
    """Windows only lets the active app take the keyboard; borrow its input for a moment."""
    try:
        user32 = ctypes.windll.user32
        front = user32.GetForegroundWindow()
        theirs = user32.GetWindowThreadProcessId(front, None)
        ours = ctypes.windll.kernel32.GetCurrentThreadId()
        user32.AttachThreadInput(ours, theirs, True)
        user32.SetForegroundWindow(hwnd)
        user32.AttachThreadInput(ours, theirs, False)
    except (AttributeError, OSError):
        pass


class PasskeyBox(QWidget):
    submitted = Signal(str)
    closed = Signal()

    def __init__(self, orb_size: int, orb_margin: int):
        super().__init__(None, Qt.WindowType.FramelessWindowHint | Qt.WindowType.WindowStaysOnTopHint
                         | Qt.WindowType.Tool)
        self.setAttribute(Qt.WidgetAttribute.WA_TranslucentBackground)
        self.setFixedSize(WIDTH, HEIGHT)
        self._orb_size = orb_size
        self._orb_margin = orb_margin
        self._field = QLineEdit(self)
        self._field.setEchoMode(QLineEdit.EchoMode.Password)
        self._field.setPlaceholderText("Passkey")
        self._field.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self._field.setStyleSheet(
            "QLineEdit { background: rgba(20, 24, 40, 220); color: white; border: 1px solid rgba(255,255,255,70);"
            " border-radius: 16px; padding: 4px 14px; font-size: 14px; }"
        )
        self._field.returnPressed.connect(self._submit)
        layout = QHBoxLayout(self)
        layout.setContentsMargins(0, 0, 0, 0)
        layout.addWidget(self._field)
        self._close_timer = QTimer(self)
        self._close_timer.setSingleShot(True)
        self._close_timer.timeout.connect(self._close)

    def open(self) -> None:
        screen = QGuiApplication.primaryScreen().availableGeometry()
        self.move(*box_position((screen.x(), screen.y(), screen.width(), screen.height()),
                                self._orb_size, self._orb_margin))
        self._field.clear()
        self.show()
        self.raise_()
        _bring_to_front(int(self.winId()))
        self.activateWindow()
        self._field.setFocus()
        self._close_timer.start(CLOSE_AFTER_MS)

    def keyPressEvent(self, event) -> None:
        if event.key() == Qt.Key.Key_Escape:
            self._close()
        else:
            super().keyPressEvent(event)

    def _submit(self) -> None:
        text = self._field.text()
        self._field.clear()  # the passkey doesn't stay in the box
        self._close_timer.stop()
        self.hide()  # shown again if it was wrong
        self.submitted.emit(text)

    def _close(self) -> None:
        self._close_timer.stop()
        self._field.clear()
        self.hide()
        self.closed.emit()


class PasskeyAsker(QObject):
    """Lets the pipeline thread ask for a typed passkey and wait for it; the box lives on the Qt thread."""

    _show = Signal()
    _hide = Signal()

    def __init__(self, box: PasskeyBox, timeout_s: float = CLOSE_AFTER_MS / 1000 + 5):
        super().__init__()
        self._timeout_s = timeout_s
        self._answers: queue.Queue = queue.Queue()
        self._show.connect(box.open)
        self._hide.connect(box.hide)
        box.submitted.connect(self._answers.put)
        box.closed.connect(lambda: self._answers.put(None))

    def ask(self) -> str | None:
        """The typed passkey, or None if the box was closed or nothing was typed in time."""
        while not self._answers.empty():  # nothing left over from an earlier time
            self._answers.get_nowait()
        self._show.emit()
        try:
            return self._answers.get(timeout=self._timeout_s)
        except queue.Empty:
            self._hide.emit()
            return None

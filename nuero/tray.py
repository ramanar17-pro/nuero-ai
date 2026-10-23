"""Tray icon with Pause / voice setup / passkey / Quit, each behind the admin password."""
from pathlib import Path

from PySide6.QtGui import QIcon
from PySide6.QtWidgets import QInputDialog, QLineEdit, QMenu, QSystemTrayIcon

from nuero.admin import check_admin_password


def ask_password_dialog() -> str | None:
    text, ok = QInputDialog.getText(None, "Nuero", "Password:", QLineEdit.EchoMode.Password)
    return text if ok else None


class Tray:
    def __init__(self, icon_path: Path, on_pause_toggled, on_voice, on_passkey, on_quit, has_voiceprint: bool,
                 ask_password=ask_password_dialog, check_password=check_admin_password):
        self._ask_password = ask_password
        self._check_password = check_password
        self._paused = False
        self._on_pause_toggled = on_pause_toggled

        self.menu = QMenu()
        self.pause_action = self.menu.addAction("Pause listening")
        self.pause_action.triggered.connect(lambda: self._guarded(self._toggle_pause))
        voice_label = "Re-train my voice" if has_voiceprint else "Set up my voice"
        self.menu.addAction(voice_label).triggered.connect(lambda: self._guarded(on_voice))
        self.menu.addAction("Change passkey").triggered.connect(lambda: self._guarded(on_passkey))
        self.menu.addSeparator()
        self.menu.addAction("Quit").triggered.connect(lambda: self._guarded(on_quit))

        self.icon = QSystemTrayIcon(QIcon(str(icon_path)))
        self.icon.setToolTip("Nuero")
        self.icon.setContextMenu(self.menu)
        self.icon.show()

    def _guarded(self, action) -> None:
        password = self._ask_password()
        if password is None:  # dialog cancelled
            return
        if not self._check_password(password):
            self.notify("Wrong password")
            return
        action()

    def _toggle_pause(self) -> None:
        self._paused = not self._paused
        self.pause_action.setText("Resume listening" if self._paused else "Pause listening")
        self._on_pause_toggled(self._paused)

    def notify(self, message: str) -> None:
        self.icon.showMessage("Nuero", message, QSystemTrayIcon.MessageIcon.Warning, 8000)

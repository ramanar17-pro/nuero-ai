"""Tray icon with Pause / voice setup / passkey / Quit, plus warning notifications."""
from pathlib import Path

from PySide6.QtGui import QIcon
from PySide6.QtWidgets import QMenu, QSystemTrayIcon


class Tray:
    def __init__(self, icon_path: Path, on_pause_toggled, on_voice, on_passkey, on_quit, has_voiceprint: bool):
        self.menu = QMenu()
        self.pause_action = self.menu.addAction("Pause listening")
        self.pause_action.setCheckable(True)
        self.pause_action.toggled.connect(lambda paused: self._on_pause(paused, on_pause_toggled))
        voice_label = "Re-train my voice" if has_voiceprint else "Set up my voice"
        self.menu.addAction(voice_label).triggered.connect(lambda: on_voice())
        self.menu.addAction("Change passkey").triggered.connect(lambda: on_passkey())
        self.menu.addSeparator()
        self.menu.addAction("Quit").triggered.connect(lambda: on_quit())

        self.icon = QSystemTrayIcon(QIcon(str(icon_path)))
        self.icon.setToolTip("Nuero")
        self.icon.setContextMenu(self.menu)
        self.icon.show()

    def _on_pause(self, paused: bool, callback) -> None:
        self.pause_action.setText("Resume listening" if paused else "Pause listening")
        callback(paused)

    def notify(self, message: str) -> None:
        self.icon.showMessage("Nuero", message, QSystemTrayIcon.MessageIcon.Warning, 8000)

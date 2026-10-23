import importlib

import pytest

MODULES = [
    "PySide6.QtWidgets",
    "vosk",
    "speech_recognition",
    "pyaudio",
    "google.genai",
    "httpx",
    "edge_tts",
    "pygame",
    "pyttsx3",
    "pycaw.pycaw",
    "comtypes",
    "screen_brightness_control",
    "win32gui",
    "win32com.client",
    "pyperclip",
    "pyautogui",
    "dotenv",
    "numpy",
    "resemblyzer",
]


@pytest.mark.parametrize("module", MODULES)
def test_dependency_imports(module):
    importlib.import_module(module)

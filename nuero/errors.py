"""Exceptions shared across Nuero's parts."""


class NueroError(Exception):
    """Base class for Nuero errors."""


class OfflineError(NueroError):
    """The internet (speech, Gemini or voice service) is unreachable."""


class QuotaError(NueroError):
    """Gemini free-tier limit reached."""


class ApiKeyError(NueroError):
    """Gemini API key is missing or rejected."""


class MicrophoneError(NueroError):
    """No usable microphone."""

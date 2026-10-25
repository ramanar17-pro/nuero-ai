"""Watches Nuero's memory and says each reminder out loud when its time comes."""
import logging
import threading
from datetime import datetime, timedelta

from nuero.memory import Entry, Memory

log = logging.getLogger(__name__)

CHECK_EVERY_S = 20
LATE_AFTER = timedelta(minutes=5)  # later than this (laptop asleep, Nuero off) it was missed


def _clock_text(moment: datetime) -> str:
    return f"{moment.hour % 12 or 12}:{moment:%M} {moment:%p}"


def reminder_sentence(entry: Entry, now: datetime, owner_name: str) -> str:
    if now - entry.due_at > LATE_AFTER:
        return f"Sir, you missed a reminder at {_clock_text(entry.due_at)}: {entry.text}."
    return f"Sir, it's {_clock_text(entry.due_at)}. Reminder: {entry.text}."


class ReminderClock:
    """announce(sentence) -> True once said; False when Nuero is busy, so it's tried again next check."""

    def __init__(self, memory: Memory, announce, owner_name: str, clock=datetime.now, interval_s=CHECK_EVERY_S):
        self._memory = memory
        self._announce = announce
        self._owner_name = owner_name
        self._clock = clock
        self._interval_s = interval_s
        self._stopped = threading.Event()

    def check(self) -> None:
        if self._memory.clear_if_due():
            log.info("Memory cleared (every 4 days); upcoming reminders kept")
        for entry in self._memory.due():
            if not self._announce(reminder_sentence(entry, self._clock(), self._owner_name)):
                return
            log.info("Reminder said: %s", entry.id)
            self._memory.mark_done(entry)

    def run_forever(self) -> None:
        while not self._stopped.wait(self._interval_s):
            try:
                self.check()
            except Exception:
                log.exception("Reminder check failed")

    def stop(self) -> None:
        self._stopped.set()

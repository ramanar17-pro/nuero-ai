"""Nuero's own memory: notes and timed reminders, kept in "Nuero's folder".

memory.json is Nuero's data; "Nuero's memory.txt" is the same thing written for the owner to read.
Everything is cleared every 4 days, except reminders that haven't happened yet.
"""
import json
import os
import threading
import uuid
from dataclasses import asdict, dataclass
from datetime import datetime, timedelta
from pathlib import Path

CLEAR_EVERY = timedelta(days=4)
FOLDER_NAME = "Nuero's folder"
TEXT_NAME = "Nuero's memory.txt"


def when_text(moment: datetime) -> str:
    """Mon 26 Oct 2026, 7:00 AM"""
    hour = moment.hour % 12 or 12
    return f"{moment:%a} {moment.day} {moment:%b %Y}, {hour}:{moment:%M} {moment:%p}"


@dataclass
class Entry:
    id: str
    kind: str  # "note" or "reminder"
    text: str
    created: str
    due: str | None = None
    done: bool = False

    @property
    def due_at(self) -> datetime | None:
        return datetime.fromisoformat(self.due) if self.due else None


class Memory:
    def __init__(self, folder: Path, clock=datetime.now, open_file=os.startfile):
        self.folder = Path(folder)
        self.data_file = self.folder / "memory.json"
        self.text_file = self.folder / TEXT_NAME
        self._clock = clock
        self._open_file = open_file  # shows the owner what was written
        self._lock = threading.Lock()
        self.entries: list[Entry] = []
        self._cleared_at = clock()
        self._load()
        if not self.data_file.exists():
            self._save()  # the folder is there from the start, ready for the owner to look at

    # ---- what the owner asks for ----

    def remember(self, text: str) -> Entry:
        return self._add("note", text, None)

    def remind(self, text: str, when: datetime) -> Entry:
        if when <= self._clock():
            raise ValueError(f"{when_text(when)} has already passed.")
        return self._add("reminder", text, when)

    def summary(self) -> str:
        with self._lock:
            notes = [e.text for e in self.entries if e.kind == "note"]
            reminders = [f"{e.text} at {when_text(e.due_at)}" for e in self.entries
                         if e.kind == "reminder" and not e.done]
        if not notes and not reminders:
            return "I'm not remembering anything right now."
        parts = []
        if reminders:
            parts.append("Reminders: " + "; ".join(reminders) + ".")
        if notes:
            parts.append("Notes: " + "; ".join(notes) + ".")
        return " ".join(parts)

    # ---- used by the reminder clock ----

    def due(self) -> list[Entry]:
        now = self._clock()
        with self._lock:
            return [e for e in self.entries if e.kind == "reminder" and not e.done and e.due_at <= now]

    def mark_done(self, entry: Entry) -> None:
        with self._lock:
            for e in self.entries:
                if e.id == entry.id:
                    e.done = True
            self._save()

    def clear_if_due(self) -> bool:
        """Every 4 days start fresh, keeping only reminders that haven't happened yet."""
        now = self._clock()
        with self._lock:
            if now - self._cleared_at < CLEAR_EVERY:
                return False
            self.entries = [e for e in self.entries if e.kind == "reminder" and not e.done and e.due_at > now]
            self._cleared_at = now
            self._save()
            return True

    # ---- storage ----

    def _add(self, kind: str, text: str, when: datetime | None) -> Entry:
        entry = Entry(uuid.uuid4().hex[:8], kind, text.strip(), self._clock().isoformat(timespec="seconds"),
                      when.isoformat(timespec="minutes") if when else None)
        with self._lock:
            self.entries.append(entry)
            self._save()
        try:
            self._open_file(self.text_file)
        except OSError:
            pass  # writing it down is what matters; showing it is a bonus
        return entry

    def _load(self) -> None:
        if not self.data_file.exists():
            return
        data = json.loads(self.data_file.read_text(encoding="utf-8"))
        self.entries = [Entry(**e) for e in data.get("entries", [])]
        self._cleared_at = datetime.fromisoformat(data.get("cleared_at", self._cleared_at.isoformat()))

    def _save(self) -> None:
        self.folder.mkdir(parents=True, exist_ok=True)
        data = {"cleared_at": self._cleared_at.isoformat(timespec="seconds"),
                "entries": [asdict(e) for e in self.entries]}
        self.data_file.write_text(json.dumps(data, indent=2), encoding="utf-8")
        self.text_file.write_text(self._as_text(), encoding="utf-8")

    def _as_text(self) -> str:
        lines = ["Nuero's memory",
                 f"(Cleared every 4 days. Next clear: {when_text(self._cleared_at + CLEAR_EVERY)})", ""]
        reminders = [e for e in self.entries if e.kind == "reminder"]
        notes = [e for e in self.entries if e.kind == "note"]
        lines.append("REMINDERS")
        lines += [f"  [{'done' if e.done else '    '}] {when_text(e.due_at)}  -  {e.text}" for e in reminders] or ["  (none)"]
        lines += ["", "NOTES"]
        lines += [f"  - {e.text}   (saved {when_text(datetime.fromisoformat(e.created))})" for e in notes] or ["  (none)"]
        return "\n".join(lines) + "\n"

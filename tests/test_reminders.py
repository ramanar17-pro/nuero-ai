from datetime import datetime

from nuero.memory import Entry, Memory
from nuero.reminders import ReminderClock, reminder_sentence


class Clock:
    def __init__(self, now):
        self.now = now

    def __call__(self):
        return self.now


def memory_at(tmp_path, clock):
    return Memory(tmp_path / "Nuero's folder", clock=clock, open_file=lambda path: None)


def test_sentence_on_time_and_missed():
    entry = Entry("a", "reminder", "write the test", "2026-10-25T22:30:00", "2026-10-26T07:00")
    assert reminder_sentence(entry, datetime(2026, 10, 26, 7, 0, 20), "Ramanar") == \
        "Sir, it's 7:00 AM. Reminder: write the test."
    missed = reminder_sentence(entry, datetime(2026, 10, 26, 9, 30), "Ramanar")
    assert missed == "Sir, you missed a reminder at 7:00 AM: write the test."


def test_clock_announces_once_when_time_comes(tmp_path):
    clock = Clock(datetime(2026, 10, 25, 22, 30))
    memory = memory_at(tmp_path, clock)
    memory.remind("write the test", datetime(2026, 10, 26, 7, 0))
    said = []
    reminders = ReminderClock(memory, announce=lambda text: said.append(text) or True, owner_name="Ramanar",
                              clock=clock)
    reminders.check()
    assert said == []
    clock.now = datetime(2026, 10, 26, 7, 0, 10)
    reminders.check()
    reminders.check()
    assert said == ["Sir, it's 7:00 AM. Reminder: write the test."]


def test_busy_announcer_tries_again_later(tmp_path):
    clock = Clock(datetime(2026, 10, 25, 22, 30))
    memory = memory_at(tmp_path, clock)
    memory.remind("write the test", datetime(2026, 10, 25, 22, 31))
    clock.now = datetime(2026, 10, 25, 22, 31)
    answers = [False, True]
    said = []

    def announce(text):
        said.append(text)
        return answers.pop(0)

    reminders = ReminderClock(memory, announce=announce, owner_name="Ramanar", clock=clock)
    reminders.check()  # Nuero was in the middle of a conversation
    reminders.check()
    reminders.check()
    assert len(said) == 2
    assert memory.due() == []


def test_clock_clears_memory_every_four_days(tmp_path):
    clock = Clock(datetime(2026, 10, 25, 22, 30))
    memory = memory_at(tmp_path, clock)
    memory.remember("old note")
    clock.now = datetime(2026, 10, 29, 22, 31)
    ReminderClock(memory, announce=lambda text: True, owner_name="Ramanar", clock=clock).check()
    assert memory.summary() == "I'm not remembering anything right now."

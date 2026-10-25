from datetime import datetime, timedelta

from nuero.memory import Memory

NOW = datetime(2026, 10, 25, 22, 30)


class Clock:
    def __init__(self, now=NOW):
        self.now = now

    def __call__(self):
        return self.now


def make(tmp_path, clock=None):
    opened = []
    memory = Memory(tmp_path / "Nuero's folder", clock=clock or Clock(), open_file=opened.append)
    return memory, opened


def test_folder_and_text_file_are_created(tmp_path):
    memory, _ = make(tmp_path)
    memory.remember("my locker code is in the blue book")
    folder = tmp_path / "Nuero's folder"
    text = (folder / "Nuero's memory.txt").read_text(encoding="utf-8")
    assert "my locker code is in the blue book" in text


def test_reminder_is_written_and_the_file_is_opened(tmp_path):
    memory, opened = make(tmp_path)
    memory.remind("write the test", datetime(2026, 10, 26, 7, 0))
    text = memory.text_file.read_text(encoding="utf-8")
    assert "write the test" in text and "Mon 26 Oct 2026, 7:00 AM" in text
    assert opened == [memory.text_file]


def test_memory_survives_a_restart(tmp_path):
    memory, _ = make(tmp_path)
    memory.remind("write the test", datetime(2026, 10, 26, 7, 0))
    again, _ = make(tmp_path)
    assert [e.text for e in again.entries] == ["write the test"]


def test_reminder_becomes_due_at_its_time_and_only_once(tmp_path):
    clock = Clock()
    memory, _ = make(tmp_path, clock)
    memory.remind("write the test", datetime(2026, 10, 26, 7, 0))
    assert memory.due() == []
    clock.now = datetime(2026, 10, 26, 7, 0, 30)
    due = memory.due()
    assert [e.text for e in due] == ["write the test"]
    memory.mark_done(due[0])
    assert memory.due() == []


def test_past_time_is_refused(tmp_path):
    memory, _ = make(tmp_path)
    try:
        memory.remind("too late", NOW - timedelta(hours=1))
    except ValueError as e:
        assert "already passed" in str(e)
    else:
        raise AssertionError("a reminder in the past should be refused")


def test_cleared_every_four_days_but_future_reminders_are_kept(tmp_path):
    clock = Clock()
    memory, _ = make(tmp_path, clock)
    memory.remember("old note")
    memory.remind("done reminder", NOW + timedelta(hours=1))
    memory.remind("next week reminder", NOW + timedelta(days=7))
    memory.mark_done(memory.entries[1])
    clock.now = NOW + timedelta(days=3, hours=23)
    assert memory.clear_if_due() is False  # not 4 days yet
    clock.now = NOW + timedelta(days=4)
    assert memory.clear_if_due() is True
    assert [e.text for e in memory.entries] == ["next week reminder"]
    assert "old note" not in memory.text_file.read_text(encoding="utf-8")


def test_summary_for_reading_back(tmp_path):
    memory, _ = make(tmp_path)
    assert memory.summary() == "I'm not remembering anything right now."
    memory.remember("the wifi password is on the router")
    memory.remind("write the test", datetime(2026, 10, 26, 7, 0))
    summary = memory.summary()
    assert "the wifi password is on the router" in summary
    assert "write the test" in summary and "Mon 26 Oct 2026, 7:00 AM" in summary


def test_missed_reminders_are_still_due_after_the_laptop_was_off(tmp_path):
    clock = Clock()
    memory, _ = make(tmp_path, clock)
    memory.remind("write the test", datetime(2026, 10, 26, 7, 0))
    clock.now = datetime(2026, 10, 26, 9, 15)  # laptop was off at 7
    assert [e.text for e in memory.due()] == ["write the test"]


def test_folder_and_text_exist_from_the_start(tmp_path):
    folder = tmp_path / "Nuero's folder"
    Memory(folder, clock=lambda: datetime(2026, 10, 25, 22, 30), open_file=lambda path: None)
    assert "(none)" in (folder / "Nuero's memory.txt").read_text(encoding="utf-8")

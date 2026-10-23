from nuero.actions import writing


def run(target, window_class):
    copied, focused, pasted = [], [], []

    def get_class(hwnd):
        if isinstance(window_class, Exception):
            raise window_class
        return window_class

    reply = writing.write_text(
        "Hello teacher",
        target,
        copy=copied.append,
        focus=focused.append,
        paste=lambda: pasted.append(True),
        get_class=get_class,
    )
    return reply, copied, focused, pasted


def test_pastes_into_the_saved_window():
    reply, copied, focused, pasted = run(123, "Notepad")
    assert reply == "Done, I wrote it."
    assert copied == ["Hello teacher"]
    assert focused == [123]
    assert pasted == [True]


def test_desktop_target_only_copies():
    reply, copied, focused, pasted = run(123, "Progman")
    assert reply == "I copied it, paste it where you want."
    assert copied == ["Hello teacher"]
    assert focused == [] and pasted == []


def test_no_target_only_copies():
    reply, copied, focused, pasted = run(None, "Notepad")
    assert reply == "I copied it, paste it where you want."
    assert focused == []


def test_closed_window_only_copies():
    reply, _, focused, _ = run(123, OSError("invalid window handle"))
    assert reply == "I copied it, paste it where you want."
    assert focused == []

import pytest

from nuero.actions import registry
from nuero.actions.registry import ActionContext
from nuero.errors import OfflineError


def ctx(**overrides):
    values = dict(say=lambda t: None, listen=lambda: "", target_window=None, answer=lambda q: "42")
    values.update(overrides)
    return ActionContext(**values)


def test_every_declaration_has_a_handler():
    names = [d["name"] for d in registry.DECLARATIONS]
    assert len(names) == 15
    assert {"send_email", "close_app", "close_website", "get_weather"} <= set(names)
    assert sorted(names) == sorted(registry.HANDLERS)


def test_dispatch_routes_arguments(monkeypatch):
    seen = []

    def fake_set_volume(level=None, change=None):
        seen.append((level, change))
        return "Volume 40."

    monkeypatch.setattr(registry.system, "set_volume", fake_set_volume)
    assert registry.dispatch("set_volume", {"level": 40}, ctx()) == "Volume 40."
    assert seen == [(40, None)]


def test_write_text_gets_target_window(monkeypatch):
    seen = []
    monkeypatch.setattr(registry.writing, "write_text", lambda text, target: seen.append((text, target)) or "ok")
    registry.dispatch("write_text", {"text": "Hi"}, ctx(target_window=555))
    assert seen == [("Hi", 555)]


def test_answer_question_uses_context():
    assert registry.dispatch("answer_question", {"question": "q"}, ctx(answer=lambda q: f"A:{q}")) == "A:q"


def test_unknown_action():
    assert registry.dispatch("launch_rocket", {}, ctx()) == "Sorry, I can't do that yet."


def test_action_crash_is_reported(monkeypatch):
    def boom(name):
        raise RuntimeError("bad")

    monkeypatch.setattr(registry.apps, "open_app", boom)
    assert registry.dispatch("open_app", {"name": "x"}, ctx()) == "Sorry, something went wrong while trying to open app."


def test_offline_error_propagates(monkeypatch):
    def offline(name):
        raise OfflineError("down")

    monkeypatch.setattr(registry.apps, "open_app", offline)
    with pytest.raises(OfflineError):
        registry.dispatch("open_app", {"name": "x"}, ctx())

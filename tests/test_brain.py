from types import SimpleNamespace

import httpx
import pytest
from google.genai import errors

from nuero.brain import NOT_UNDERSTOOD, QUOTA_MESSAGE, Brain
from nuero.errors import ApiKeyError, OfflineError


class FakeModels:
    def __init__(self, result):
        self.result = result
        self.calls = []

    def generate_content(self, model, contents, config):
        self.calls.append((model, contents, config))
        if isinstance(self.result, Exception):
            raise self.result
        return self.result


def brain_with(result):
    models = FakeModels(result)
    return Brain(SimpleNamespace(models=models), "test-model"), models


def response(text=None, calls=None):
    return SimpleNamespace(text=text, function_calls=calls)


def test_function_call_becomes_call_decision():
    call = SimpleNamespace(name="open_app", args={"name": "Google Chrome"})
    brain, models = brain_with(response(calls=[call]))
    decision = brain.decide("open chrome")
    assert (decision.kind, decision.name, decision.args) == ("call", "open_app", {"name": "Google Chrome"})
    model, contents, config = models.calls[0]
    assert model == "test-model"
    assert contents == "open chrome"
    assert len(config.tools[0].function_declarations) == 18


def test_plain_text_becomes_reply():
    brain, _ = brain_with(response(text=" Hello there! "))
    decision = brain.decide("hi")
    assert (decision.kind, decision.text) == ("reply", "Hello there!")


def test_empty_reply_is_not_understood():
    brain, _ = brain_with(response(text=None))
    assert brain.decide("mumble").text == NOT_UNDERSTOOD


def test_quota_error_becomes_spoken_message():
    error = errors.APIError(429, {"error": {"code": 429, "message": "Resource exhausted", "status": "RESOURCE_EXHAUSTED"}})
    brain, _ = brain_with(error)
    assert brain.decide("hi").text == QUOTA_MESSAGE
    assert brain.answer_question("hi") == QUOTA_MESSAGE


def test_bad_key_raises_api_key_error():
    error = errors.APIError(
        400,
        {"error": {"code": 400, "message": "API key not valid. Please pass a valid API key.", "status": "INVALID_ARGUMENT"}},
    )
    brain, _ = brain_with(error)
    with pytest.raises(ApiKeyError):
        brain.decide("hi")


def test_network_failure_raises_offline():
    brain, _ = brain_with(httpx.ConnectError("down"))
    with pytest.raises(OfflineError):
        brain.decide("hi")


class SearchBlockedModels(FakeModels):
    """Free tier: Google Search grounding is refused with 429, plain answers work."""

    def generate_content(self, model, contents, config):
        self.calls.append((model, contents, config))
        if config.tools and config.tools[0].google_search is not None:
            raise errors.APIError(429, {"error": {"code": 429, "message": "quota", "status": "RESOURCE_EXHAUSTED"}})
        return response(text="Sundar Pichai.")


def test_answer_question_falls_back_when_search_not_allowed():
    models = SearchBlockedModels(None)
    brain = Brain(SimpleNamespace(models=models), "test-model")
    assert brain.answer_question("who runs google") == "Sundar Pichai."
    assert not models.calls[-1][2].tools


def test_answer_question_uses_google_search():
    brain, models = brain_with(response(text="India won by 5 wickets."))
    assert brain.answer_question("who won the match") == "India won by 5 wickets."
    config = models.calls[0][2]
    assert config.tools[0].google_search is not None

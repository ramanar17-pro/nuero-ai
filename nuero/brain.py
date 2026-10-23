"""Sends the owner's words to Gemini and turns the reply into a Decision."""
from dataclasses import dataclass, field

import httpx
from google import genai
from google.genai import errors, types

from nuero.actions.registry import DECLARATIONS
from nuero.errors import ApiKeyError, OfflineError, QuotaError

SYSTEM_PROMPT = (
    "You are Nuero, the owner's personal voice assistant on their Windows laptop. "
    "When a request matches one of your tools, call exactly one tool. "
    "For questions about facts, news, sports, weather or anything you would need to look up, call answer_question. "
    "For open_app, use the app's full official name, for example 'Visual Studio Code' or 'Google Chrome'. "
    "For write_text, write the complete finished text the owner asked for. "
    "If no tool fits, reply in 1 to 3 short spoken sentences of plain English with no markdown."
)
ANSWER_PROMPT = (
    "You are Nuero, a voice assistant. Answer in 1 to 3 short spoken sentences "
    "of plain English with no markdown, lists or links."
)
QUOTA_MESSAGE = "I've hit my daily limit, try again later."
NOT_UNDERSTOOD = "Sorry, I didn't catch that."
NO_ANSWER = "I couldn't find an answer to that."


@dataclass
class Decision:
    kind: str  # "call" or "reply"
    text: str = ""
    name: str = ""
    args: dict = field(default_factory=dict)


class Brain:
    def __init__(self, client, model: str):
        self._client = client
        self._model = model
        self._action_config = types.GenerateContentConfig(
            system_instruction=SYSTEM_PROMPT,
            tools=[types.Tool(function_declarations=[types.FunctionDeclaration(**d) for d in DECLARATIONS])],
            automatic_function_calling=types.AutomaticFunctionCallingConfig(disable=True),
        )
        self._answer_config = types.GenerateContentConfig(
            system_instruction=ANSWER_PROMPT,
            tools=[types.Tool(google_search=types.GoogleSearch())],
        )
        # The free tier refuses Google Search grounding; answer from Gemini's own knowledge instead.
        self._plain_answer_config = types.GenerateContentConfig(system_instruction=ANSWER_PROMPT)

    @classmethod
    def from_key(cls, api_key: str, model: str) -> "Brain":
        return cls(genai.Client(api_key=api_key), model)

    def decide(self, text: str) -> Decision:
        try:
            response = self._generate(text, self._action_config)
        except QuotaError:
            return Decision("reply", QUOTA_MESSAGE)
        calls = response.function_calls
        if calls:
            return Decision("call", name=calls[0].name, args=dict(calls[0].args or {}))
        reply = (response.text or "").strip()
        return Decision("reply", reply or NOT_UNDERSTOOD)

    def answer_question(self, question: str) -> str:
        try:
            try:
                response = self._generate(question, self._answer_config)
            except QuotaError:
                response = self._generate(question, self._plain_answer_config)
        except QuotaError:
            return QUOTA_MESSAGE
        return (response.text or "").strip() or NO_ANSWER

    def _generate(self, contents: str, config):
        try:
            return self._client.models.generate_content(model=self._model, contents=contents, config=config)
        except httpx.TransportError as e:
            raise OfflineError(str(e)) from e
        except errors.APIError as e:
            if e.code == 429:
                raise QuotaError(str(e)) from e
            if e.code in (401, 403) or "api key" in str(e).lower():
                raise ApiKeyError(str(e)) from e
            raise

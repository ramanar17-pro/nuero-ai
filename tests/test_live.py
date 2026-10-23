import asyncio
from contextlib import asynccontextmanager
from types import SimpleNamespace

from nuero.live import LIVE_DECLARATIONS, LiveConversation


def resp(data=None, heard=None, turn_complete=False, interrupted=False, calls=None):
    content = SimpleNamespace(
        input_transcription=SimpleNamespace(text=heard) if heard else None,
        turn_complete=turn_complete,
        interrupted=interrupted,
    )
    tool_call = SimpleNamespace(function_calls=calls) if calls else None
    return SimpleNamespace(data=data, server_content=content, tool_call=tool_call)


def call(tool, **args):
    return SimpleNamespace(id=f"id-{tool}", name=tool, args=args)


class FakeSession:
    def __init__(self, turns):
        self.turns = list(turns)
        self.sent_audio = []
        self.tool_responses = []

    async def send_realtime_input(self, audio):
        self.sent_audio.append(audio.data)

    async def send_tool_response(self, function_responses):
        self.tool_responses.extend(function_responses)

    async def receive(self):
        if not self.turns:
            await asyncio.sleep(3600)  # nothing more from the model
        for r in self.turns.pop(0):
            yield r


class FakeClient:
    def __init__(self, session=None, error=None):
        self.session = session
        self.error = error
        self.configs = []
        self.aio = SimpleNamespace(live=SimpleNamespace(connect=self._connect))

    @asynccontextmanager
    async def _connect(self, model, config):
        self.configs.append(config)
        if self.error:
            raise self.error
        yield self.session


class FakeMic:
    def __init__(self, clock):
        self.clock = clock
        self.closed = False

    async def read(self):
        await asyncio.sleep(0.005)
        self.clock.t += 1  # each read = 1 "second" so idle tests run fast
        return b"\x01\x01" * 1600

    def close(self):
        self.closed = True


class FakePlayer:
    def __init__(self, busy_checks=0):
        self.played = []
        self.busy_checks = busy_checks  # report "speaking" for this many checks
        self.cleared = 0

    def play(self, data):
        self.played.append(data)

    def is_busy(self):
        self.busy_checks -= 1
        return self.busy_checks >= 0

    def clear(self):
        self.cleared += 1

    def wait_done(self, timeout=30):
        return True


class Clock:
    def __init__(self):
        self.t = 0.0

    def __call__(self):
        return self.t


def converse(turns, player=None, actions=None, error=None, idle=3):
    clock = Clock()
    session = FakeSession(turns)
    client = FakeClient(session, error)
    player = player or FakePlayer()
    ran, states = [], []
    mics = []

    def run_action(name, args):
        ran.append((name, args))
        return (actions or {}).get(name, "Done.")

    def make_mic():
        mics.append(FakeMic(clock))
        return mics[-1]

    convo = LiveConversation(
        client=client, model="live-test", mic_factory=make_mic, player=player,
        run_action=run_action, emit=states.append, idle_seconds=idle, clock=clock,
    )
    outcome = convo.run(b"WAKE")
    return SimpleNamespace(outcome=outcome, session=session, client=client, player=player,
                           ran=ran, states=states, mics=mics)


def test_tools_offered_to_live():
    names = {d["name"] for d in LIVE_DECLARATIONS}
    assert {"open_app", "open_folder", "play_youtube", "write_text", "turn_off", "shutdown_now"} <= names
    assert "answer_question" not in names  # Live answers questions itself
    assert "shutdown" not in names  # Live confirms out loud, then calls shutdown_now


def test_wake_audio_is_sent_first():
    r = converse([])
    assert r.session.sent_audio[0] == b"WAKE"
    assert r.client.configs[0].tools[0].function_declarations


def test_action_runs_and_result_goes_back_to_live():
    turns = [[
        resp(heard="Open my downloads folder."),
        resp(calls=[call("open_folder", name="Downloads")]),
        resp(data=b"VOICE"),
        resp(turn_complete=True),
    ]]
    r = converse(turns, actions={"open_folder": "Opening Downloads."})
    assert r.ran == [("open_folder", {"name": "Downloads"})]
    assert r.session.tool_responses[0].response == {"result": "Opening Downloads."}
    assert r.player.played == [b"VOICE"]
    assert "speaking" in r.states and "thinking" in r.states
    assert r.outcome == "idle"
    assert r.mics[0].closed


def test_turn_off_tool_ends_conversation():
    turns = [[resp(calls=[call("turn_off")]), resp(data=b"BYE"), resp(turn_complete=True)]]
    r = converse(turns, idle=1000)
    assert r.outcome == "turn_off"
    assert r.ran == []  # handled by Nuero itself, not an action
    assert r.player.played == [b"BYE"]


def test_spoken_turn_off_ends_conversation_even_without_tool():
    turns = [[resp(heard="Hey Nuero, turn"), resp(heard=" off."), resp(data=b"OK"), resp(turn_complete=True)]]
    r = converse(turns, idle=1000)
    assert r.outcome == "turn_off"


def test_turn_off_the_volume_is_not_turn_off():
    turns = [[resp(heard="Turn off the volume."), resp(calls=[call("set_volume", change="mute")]),
              resp(turn_complete=True)]]
    r = converse(turns)
    assert r.outcome == "idle"
    assert r.ran == [("set_volume", {"change": "mute"})]


def test_mic_sends_silence_while_nuero_speaks():
    r = converse([], player=FakePlayer(busy_checks=3))
    mic_chunks = r.session.sent_audio[1:]
    assert all(c == bytes(len(c)) for c in mic_chunks[:3])  # silence while speaking
    assert mic_chunks[3] != bytes(len(mic_chunks[3]))  # real mic audio after


def test_interruption_clears_queued_voice():
    r = converse([[resp(data=b"A"), resp(interrupted=True), resp(turn_complete=True)]])
    assert r.player.cleared == 1


def test_connection_failure_is_unavailable():
    r = converse([], error=OSError("no internet"))
    assert r.outcome == "unavailable"

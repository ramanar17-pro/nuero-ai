import asyncio
from contextlib import asynccontextmanager
from types import SimpleNamespace

from nuero.live import LIVE_DECLARATIONS, LiveConversation


def resp(data=None, heard=None, turn_complete=False, interrupted=False, calls=None, said=None):
    content = SimpleNamespace(
        input_transcription=SimpleNamespace(text=heard) if heard else None,
        output_transcription=SimpleNamespace(text=said) if said else None,
        turn_complete=turn_complete,
        interrupted=interrupted,
    )
    tool_call = SimpleNamespace(function_calls=calls) if calls else None
    return SimpleNamespace(data=data, server_content=content, tool_call=tool_call)


def call(tool, **args):
    return SimpleNamespace(id=f"id-{tool}", name=tool, args=args)


class FakeSession:
    def __init__(self, turns, after_chunks=0):
        self.turns = list(turns)
        self.after_chunks = after_chunks  # wait for this much mic audio before answering
        self.sent_audio = []
        self.tool_responses = []
        self.client_texts = []

    async def send_client_content(self, turns, turn_complete):
        self.client_texts.append(turns.parts[0].text)

    async def send_realtime_input(self, audio):
        self.sent_audio.append(audio.data)

    async def send_tool_response(self, function_responses):
        self.tool_responses.extend(function_responses)

    async def receive(self):
        if not self.turns:
            await asyncio.sleep(3600)  # nothing more from the model
        target = len(self.sent_audio) + self.after_chunks  # fresh speech before each answer
        while len(self.sent_audio) < target:
            await asyncio.sleep(0.001)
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


QUIET = b"\x01\x00" * 1600  # nearly silent
SPEECH = b"\x00\x10" * 1600  # loud enough to count as speech


class FakeMic:
    def __init__(self, clock, chunk=QUIET):
        self.clock = clock
        self.chunk = chunk
        self.closed = False

    async def read(self):
        await asyncio.sleep(0.005)
        self.clock.t += 1  # each read = 1 "second" so idle tests run fast
        return self.chunk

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


def converse(turns, player=None, actions=None, error=None, idle=3, verify=None,
             start_verified=None, speaker_check=None, mic_chunk=QUIET, after_chunks=0, intruder_audio=None,
             adopt_voice=None, typed_check=None):
    clock = Clock()
    session = FakeSession(turns, after_chunks)
    client = FakeClient(session, error)
    player = player or FakePlayer()
    ran, states = [], []
    mics = []

    def run_action(name, args):
        ran.append((name, args))
        return (actions or {}).get(name, "Done.")

    def make_mic():
        mics.append(FakeMic(clock, mic_chunk))
        return mics[-1]

    convo = LiveConversation(
        client=client, model="live-test", mic_factory=make_mic, player=player,
        run_action=run_action, emit=states.append, idle_seconds=idle, clock=clock, owner_name="Ramanar",
        intruder_audio=intruder_audio,
    )
    outcome = convo.run(b"WAKE", verify=verify, start_verified=start_verified, speaker_check=speaker_check,
                        adopt_voice=adopt_voice, typed_check=typed_check)
    return SimpleNamespace(outcome=outcome, session=session, client=client, player=player,
                           ran=ran, states=states, mics=mics, verified=convo.verified)


def tool_result(r, i):
    return r.session.tool_responses[i].response["result"]


def test_owner_conversation_is_verified_without_passkey():
    r = converse([])
    assert r.verified
    assert r.session.client_texts == []
    names = {d.name for d in r.client.configs[0].tools[0].function_declarations}
    assert "verify_passkey" not in names


def test_unknown_voice_is_asked_for_the_passkey_by_live():
    r = converse([], verify=lambda phrase: "ok")
    assert "passkey" in r.session.client_texts[0].lower()
    names = {d.name for d in r.client.configs[0].tools[0].function_declarations}
    assert "verify_passkey" in names
    assert not r.verified


def test_actions_blocked_until_passkey_is_right():
    turns = [[
        resp(calls=[call("open_app", name="notepad")]),
        resp(calls=[call("verify_passkey", phrase="red tiger")]),
        resp(calls=[call("verify_passkey", phrase="blue tigers singing")]),
        resp(calls=[call("open_app", name="notepad")]),
        resp(turn_complete=True),
    ]]
    checked = []

    def verify(phrase):
        checked.append(phrase)
        return "ok" if phrase == "blue tigers singing" else "wrong"

    r = converse(turns, verify=verify)
    assert checked == ["red tiger", "blue tigers singing"]
    assert r.ran == [("open_app", {"name": "notepad"})]  # only the call after the right passkey
    assert "passkey" in tool_result(r, 0).lower()  # blocked
    assert "wrong" in tool_result(r, 1).lower()
    assert r.verified


def test_passkey_is_never_written_to_the_log(caplog):
    turns = [[resp(heard="blue tigers singing"), resp(calls=[call("verify_passkey", phrase="blue tigers singing")]),
              resp(turn_complete=True)],
             [resp(heard="open notepad"), resp(turn_complete=True)]]
    with caplog.at_level("INFO", logger="nuero.live"):
        converse(turns, verify=lambda phrase: "ok")
    assert "blue tigers" not in caplog.text
    assert "open notepad" in caplog.text  # after verification, commands are logged again


def other_voice_says_open_notepad():
    return [[resp(calls=[call("open_app", name="notepad")]), resp(data=b"SURE"), resp(turn_complete=True)]]


def test_other_voice_hears_oops_and_nuero_turns_off_the_first_time():
    # The owner's rule: any other voice, first sentence -> "Oops, this is not Ramanar" and turn off.
    checked = []
    player = FakePlayer()
    r = converse(
        other_voice_says_open_notepad(), player=player, verify=lambda p: "wrong", start_verified=True,
        speaker_check=lambda audio: checked.append(len(audio)) or False,
        mic_chunk=SPEECH, after_chunks=25, idle=60, intruder_audio=b"OOPS",
    )
    assert len(checked) == 1 and checked[0] >= 15 * 3200
    assert r.ran == []  # Notepad not opened
    assert player.played == [b"OOPS"]  # no answer to them, only "Oops"
    assert r.outcome == "intruder"
    assert not r.verified


def test_owner_voice_mid_conversation_carries_on():
    r = converse(
        other_voice_says_open_notepad(), verify=lambda p: "wrong", start_verified=True,
        speaker_check=lambda audio: True, mic_chunk=SPEECH, after_chunks=25, idle=40,
    )
    assert r.ran == [("open_app", {"name": "notepad"})]
    assert r.session.client_texts == []


def test_short_phrases_are_not_judged():
    # "yes" / "okay" are too short to judge a voice reliably (owner scored low on short clips).
    checked = []
    r = converse(
        other_voice_says_open_notepad(), verify=lambda p: "wrong", start_verified=True,
        speaker_check=lambda audio: checked.append(1) or False, mic_chunk=SPEECH, after_chunks=5, idle=40,
    )
    assert checked == []
    assert r.ran == [("open_app", {"name": "notepad"})]


def test_after_the_passkey_voices_are_still_checked():
    # Real log: the owner used the passkey, then his father spoke and Nuero never checked again.
    turns = [[resp(calls=[call("verify_passkey", phrase="blue tigers singing")]), resp(turn_complete=True)],
             [resp(data=b"A"), resp(turn_complete=True)],
             [resp(calls=[call("open_app", name="notepad")]), resp(turn_complete=True)]]
    checked, adopted = [], []
    r = converse(turns, verify=lambda p: "ok", start_verified=False,
                 speaker_check=lambda audio: checked.append(1) or False, adopt_voice=adopted.append,
                 mic_chunk=SPEECH, after_chunks=25, idle=60, intruder_audio=b"OOPS")
    assert adopted and len(adopted[0]) > 0  # the passkey speaker's voice becomes this conversation's voice
    assert checked  # ...and later speech is still checked against it
    assert r.outcome == "intruder"
    assert r.ran == []


def test_record_a_sentence_in_the_live_voice():
    from nuero.live import record_sentence

    session = FakeSession([[resp(data=b"OO"), resp(data=b"PS"), resp(turn_complete=True)]])
    client = FakeClient(session)
    audio = asyncio.run(record_sentence(client, "live-test", "Charon", "Oops, this is not Ramanar."))
    assert audio == b"OOPS"
    assert session.client_texts == ["Oops, this is not Ramanar."]
    config = client.configs[0]
    assert config.speech_config.voice_config.prebuilt_voice_config.voice_name == "Charon"


def test_lockout_ends_the_conversation():
    turns = [[resp(calls=[call("verify_passkey", phrase="nope")]), resp(data=b"LOCKED"), resp(turn_complete=True)]]
    r = converse(turns, verify=lambda phrase: "locked", idle=1000)
    assert r.outcome == "locked"
    assert not r.verified


def test_gemini_knows_the_date_and_time_for_reminders():
    # "remind me at 7 am tomorrow" needs today's date.
    r = converse([])
    assert "Right now it is" in r.client.configs[0].system_instruction
    assert "set_reminder" in r.client.configs[0].system_instruction


def test_owner_is_addressed_as_sir_and_by_name():
    r = converse([])
    prompt = r.client.configs[0].system_instruction
    assert "'sir'" in prompt and "'Mr Ramanar'" in prompt


EMAIL = {"to": "mani@example.com", "subject": "Hello", "body": "I have finished the work."}


def test_questions_never_open_a_search_tab():
    # Real log: "who first stepped on the moon?" opened a Google tab instead of just answering.
    turns = [[resp(heard="Who first stepped on the moon?"),
              resp(calls=[call("google_search", query="who first stepped on moon")]),
              resp(turn_complete=True)]]
    r = converse(turns)
    assert r.ran == []
    assert "out loud" in tool_result(r, 0)


def test_search_still_works_when_asked_for():
    turns = [[resp(heard="Search Google for cheap football boots."),
              resp(calls=[call("google_search", query="cheap football boots")]),
              resp(turn_complete=True)]]
    r = converse(turns)
    assert r.ran == [("google_search", {"query": "cheap football boots"})]


def test_weather_is_looked_up_silently():
    turns = [[resp(heard="Will it rain tomorrow?"), resp(calls=[call("get_weather", place="")]),
              resp(turn_complete=True)]]
    r = converse(turns, actions={"get_weather": "Weather for Trichy..."})
    assert r.ran == [("get_weather", {"place": ""})]


def test_email_tools_are_prepare_then_send():
    names = {d["name"] for d in LIVE_DECLARATIONS}
    assert {"prepare_email", "send_prepared_email"} <= names
    assert "send_email" not in names  # Live can't send in one step any more


def test_email_cannot_be_sent_before_the_owner_answers():
    # Real log: Live sent the email in the same breath as preparing it, before "yes".
    turns = [[resp(calls=[call("prepare_email", **EMAIL)]),
              resp(calls=[call("send_prepared_email")]),
              resp(turn_complete=True)]]
    r = converse(turns)
    assert r.ran == []
    assert "hasn't answered" in tool_result(r, 1)


def test_email_sent_after_yes():
    turns = [[resp(calls=[call("prepare_email", **EMAIL)]), resp(data=b"SHALL I SEND IT?"), resp(turn_complete=True)],
             [resp(heard="Yes, send it."), resp(calls=[call("send_prepared_email")]), resp(turn_complete=True)]]
    r = converse(turns, actions={"send_email": "Sent the email to mani@example.com."})
    assert r.ran == [("send_email", EMAIL)]
    assert tool_result(r, 1) == "Sent the email to mani@example.com."


def test_same_email_is_never_sent_twice():
    # Real log: the same email went out three times as the owner kept saying "yes".
    yes = [resp(heard="Yes, send it."), resp(calls=[call("send_prepared_email")]), resp(turn_complete=True)]
    again = [resp(calls=[call("prepare_email", **EMAIL)]), resp(turn_complete=True)]
    turns = [[resp(calls=[call("prepare_email", **EMAIL)]), resp(turn_complete=True)], yes, again, yes]
    r = converse(turns)
    assert r.ran == [("send_email", EMAIL)]
    assert "already sent" in tool_result(r, 3).lower()


def test_send_without_a_prepared_email():
    r = converse([[resp(heard="send it"), resp(calls=[call("send_prepared_email")]), resp(turn_complete=True)]])
    assert r.ran == []
    assert "no prepared email" in tool_result(r, 0).lower()


class FakeGate:
    """Lets through the chunk numbers listed in `open_at` (as if they followed "Hey Nuero")."""

    def __init__(self, open_at=()):
        self.open_at = set(open_at)
        self.n = 0
        self.replies = []

    def feed(self, chunk):
        self.n += 1
        return chunk if self.n in self.open_at else None

    def open_for_reply(self, seconds):
        self.replies.append(seconds)


def converse_gated(turns, gate, **kwargs):
    clock = Clock()
    session = FakeSession(turns, after_chunks=kwargs.pop("after_chunks", 0))
    convo = LiveConversation(
        client=FakeClient(session), model="m", mic_factory=lambda: FakeMic(clock, SPEECH), player=FakePlayer(),
        run_action=lambda n, a: "ok", emit=lambda s: None, idle_seconds=kwargs.pop("idle", 6), clock=clock,
        gate_factory=lambda: gate, intruder_audio=b"OOPS",
    )
    outcome = convo.run(b"WAKE", start_verified=True, **kwargs)
    return SimpleNamespace(session=session, outcome=outcome, convo=convo)


def test_room_chatter_never_reaches_gemini():
    # Real log: people chatting nearby ("I bought just one shirt") got answered.
    r = converse_gated([], FakeGate(open_at=()))
    assert all(c == bytes(len(c)) for c in r.session.sent_audio[1:])


def test_hey_nuero_sentences_reach_gemini():
    r = converse_gated([], FakeGate(open_at={3, 4}))
    assert r.session.sent_audio[3] == SPEECH and r.session.sent_audio[4] == SPEECH


def test_first_sentence_after_waking_needs_no_second_hey():
    gate = FakeGate()
    converse_gated([], gate)
    assert gate.replies and gate.replies[0] >= 5


def test_a_question_from_nuero_opens_the_door_for_the_answer():
    gate = FakeGate()
    converse_gated([[resp(data=b"Q", said="Shall I send it?"), resp(turn_complete=True)]], gate)
    assert len(gate.replies) == 2  # at the start, and after "Shall I send it?"


def test_a_plain_answer_does_not_open_the_door():
    gate = FakeGate()
    converse_gated([[resp(data=b"A", said="It is sunny in Trichy."), resp(turn_complete=True)]], gate)
    assert len(gate.replies) == 1  # only the one at the start


def test_every_sentence_is_voice_checked_and_one_wrong_voice_is_enough():
    # Real log: a friend with a similar voice kept getting answers; nothing was ever checked.
    checked = []
    gate = FakeGate(open_at=set(range(2, 12)))  # a 1-second "Hey Nuero, ..." sentence
    r = converse_gated([[resp(data=b"ANSWER"), resp(turn_complete=True)]], gate,
                       speaker_check=lambda audio: checked.append(len(audio)) or False, after_chunks=12)
    assert checked  # judged even though it was only about a second long
    assert r.outcome == "intruder"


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


class FakeEcho:
    """Returns what is 'left' after removing Nuero's voice: scripted per chunk."""

    def __init__(self, leftovers):
        self.leftovers = list(leftovers)

    def process(self, mic, reference):
        return self.leftovers.pop(0) if self.leftovers else QUIET


class BusyPlayer(FakePlayer):
    def __init__(self):
        super().__init__(busy_checks=6)

    def take_reference(self, n):
        return bytes(n)


def converse_with_echo(leftovers, speaker_check=None):
    clock = Clock()
    turns = [[resp(data=b"TALKING"), resp(turn_complete=True)]] if speaker_check else []
    session = FakeSession(turns, after_chunks=25)
    player = BusyPlayer()
    if speaker_check:
        player.busy_checks = 30
    states = []
    convo = LiveConversation(
        client=FakeClient(session), model="m", mic_factory=lambda: FakeMic(clock, SPEECH), player=player,
        run_action=lambda n, a: "ok", emit=states.append, idle_seconds=8, clock=clock,
        echo_canceller=FakeEcho(leftovers),
    )
    outcome = convo.run(b"WAKE", start_verified=True, speaker_check=speaker_check)
    return SimpleNamespace(session=session, player=player, outcome=outcome, states=states)


def test_someone_speaking_over_nuero_stops_it():
    r = converse_with_echo([SPEECH] * 4)  # 0.4 s of someone talking over Nuero
    assert r.player.cleared >= 1  # Nuero stopped talking
    assert SPEECH in r.session.sent_audio  # and Live hears them
    assert "listening" in r.states


ECHO_LEFTOVER = b"\xfa\x00" * 1600  # rms 250: a trace of Nuero's own voice after echo cancelling


def test_gemini_never_hears_nuero_talking_to_itself():
    # Real log: Live transcribed Nuero's own words ("Shall I send it?", "Would you like me to
    # prepare...") as if the owner said them, kept interrupting itself and the voice broke up.
    r = converse_with_echo([ECHO_LEFTOVER] * 6)
    sent_while_speaking = r.session.sent_audio[1:6]
    assert sent_while_speaking and all(c == bytes(len(c)) for c in sent_while_speaking)
    assert r.player.cleared == 0


def test_nuero_does_not_interrupt_itself():
    # Its own voice is removed by the echo canceller: only quiet is left.
    r = converse_with_echo([QUIET] * 8)
    assert r.player.cleared == 0


def test_talking_over_nuero_is_not_used_to_judge_the_voice():
    # Real log: speech recorded while Nuero was talking mixed in its voice -> owner scored 0.58.
    checked = []
    r = converse_with_echo([SPEECH] * 30, speaker_check=lambda audio: checked.append(1) or False)
    assert r.player.cleared >= 1  # Nuero still stops when talked over
    assert checked == []  # but that mixed audio is never judged


def test_leftover_echo_is_never_used_to_judge_the_voice():
    # Brief echo leftovers (real test: peaks of 242) must not count as the owner speaking,
    # or the voice check could fail and say "Oops" to the owner.
    checked = []
    r = converse_with_echo([SPEECH, SPEECH, QUIET] * 10,  # 2 s of bursts, never 0.3 s in a row
                           speaker_check=lambda audio: checked.append(1) or False)
    assert r.player.cleared == 0
    assert checked == []


def test_owner_voice_level_reaches_the_orb():
    from nuero.audio_io import Loudness

    clock = Clock()
    meter = Loudness(clock=clock)
    heard = []

    class Meter:
        def update(self, chunk):
            meter.update(chunk)
            heard.append(meter.read())

    convo = LiveConversation(
        client=FakeClient(FakeSession([])), model="m", mic_factory=lambda: FakeMic(clock, SPEECH),
        player=FakePlayer(), run_action=lambda n, a: "ok", emit=lambda s: None, idle_seconds=3, clock=clock,
        loudness=Meter(),
    )
    convo.run(b"WAKE")
    assert heard and max(heard) > 0.5


def test_mic_stays_muted_through_pauses_until_the_answer_is_complete():
    # Real test: in a pause between sentences the mic opened, Gemini heard Nuero's own "come"
    # and cut the story off.
    class PausingSession(FakeSession):
        async def receive(self):
            yield resp(data=b"FIRST SENTENCE")
            while len(self.sent_audio) < 8:  # a pause: the speaker is quiet, but the answer isn't over
                await asyncio.sleep(0.001)
            self.during_pause = list(self.sent_audio[2:8])
            yield resp(data=b"SECOND SENTENCE")
            yield resp(turn_complete=True)
            await asyncio.sleep(3600)

    clock = Clock()
    session = PausingSession([])
    convo = LiveConversation(
        client=FakeClient(session), model="m", mic_factory=lambda: FakeMic(clock, SPEECH),
        player=FakePlayer(busy_checks=1), run_action=lambda n, a: "ok", emit=lambda s: None,
        idle_seconds=12, clock=clock,
    )
    convo.run(b"WAKE")
    assert all(c == bytes(len(c)) for c in session.during_pause)


def test_interruption_clears_queued_voice():
    r = converse([[resp(data=b"A"), resp(interrupted=True), resp(turn_complete=True)]])
    assert r.player.cleared == 1


def test_connection_failure_is_unavailable():
    r = converse([], error=OSError("no internet"))
    assert r.outcome == "unavailable"


def test_suspicious_voice_is_asked_to_type_the_passkey_and_carries_on_if_right():
    # The owner's rule (26 Oct): recognised voice -> straight in; something "sussy" -> ask, don't throw out.
    # Real log: the owner's own sentences often score low and used to get "Oops".
    adopted, asked = [], []
    player = FakePlayer()
    r = converse(
        other_voice_says_open_notepad(), player=player, start_verified=True,
        speaker_check=lambda audio: False, adopt_voice=adopted.append,
        typed_check=lambda: asked.append(1) or True,
        mic_chunk=SPEECH, after_chunks=25, idle=40, intruder_audio=b"OOPS",
    )
    assert asked == [1]
    assert r.ran == [("open_app", {"name": "notepad"})]  # what they asked for still happens
    assert player.played == [b"SURE"]  # the answer, no "Oops"
    assert len(adopted) == 1  # this voice is the conversation's voice from now on
    assert r.verified and r.outcome != "intruder"


def test_suspicious_voice_without_the_passkey_turns_nuero_off():
    player = FakePlayer()
    r = converse(
        other_voice_says_open_notepad(), player=player, start_verified=True,
        speaker_check=lambda audio: False, typed_check=lambda: False,
        mic_chunk=SPEECH, after_chunks=25, idle=40, intruder_audio=b"OOPS",
    )
    assert r.ran == []
    assert player.played == []  # no answer to them
    assert r.outcome == "intruder" and not r.verified


def test_personality_comes_from_the_shared_brain_file():
    # The phone app reads the same file, so the laptop and the phone stay the same Nuero.
    import json
    from pathlib import Path

    from nuero.live import LIVE_PROMPT

    brain = json.loads((Path(__file__).parents[1] / "shared" / "brain.json").read_text(encoding="utf-8"))
    assert LIVE_PROMPT.startswith(brain["identity"].format(device="Windows laptop"))
    for key in ("tools", "answer_out_loud", "turn_off"):
        assert brain[key] in LIVE_PROMPT


def test_turn_off_is_never_voice_checked():
    # Real log (28-29 Oct): "Just turn off." scored low and got the passkey bar instead of turning off.
    checked = []
    player = FakePlayer()
    turns = [[resp(heard="Just turn off."), resp(data=b"BYE"), resp(turn_complete=True)]]
    r = converse(turns, player=player, start_verified=True,
                 speaker_check=lambda audio: checked.append(1) or False,
                 mic_chunk=SPEECH, after_chunks=25, idle=40, intruder_audio=b"OOPS")
    assert checked == []
    assert r.outcome == "turn_off"
    assert b"OOPS" not in player.played

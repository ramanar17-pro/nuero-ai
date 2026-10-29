import numpy as np
import pytest

from nuero.voicelock import (
    VoiceLock,
    build_voiceprint,
    check_passkey,
    normalize_passkey,
    save_passkey,
)


class Clock:
    def __init__(self):
        self.t = 0.0

    def __call__(self):
        return self.t


def test_normalize_passkey():
    assert normalize_passkey("  Blue-Tiger 7! ") == "bluetigerseven"


@pytest.mark.parametrize(
    "heard",
    ["Blue Tigers Singing", "Bluetigers singing", "blue-tigers, singing!", "Blue tiger's singing."],
)
def test_passkey_ignores_spacing_and_punctuation(tmp_path, heard):
    # Whisper sometimes merges words ("Bluetigers") or adds punctuation.
    path = tmp_path / "passkey.json"
    save_passkey("BLUE TIGERS SINGING", path)
    assert check_passkey(heard, path)


def test_save_and_check_passkey(tmp_path):
    path = tmp_path / "passkey.json"
    save_passkey("blue tiger seven", path)
    assert check_passkey("Blue tiger 7", path)
    assert not check_passkey("red tiger seven", path)
    assert "blue" not in path.read_text()


@pytest.mark.parametrize(
    "heard",
    [
        "My passkey is blue tigers singing.",
        "Hey Nuero, blue tigers singing.",
        "It's blue tigers singing, okay?",
        "Bluetigers singing",
    ],
)
def test_passkey_found_inside_a_longer_sentence(tmp_path, heard):
    # Live passes on everything the owner said, not just the passkey words.
    path = tmp_path / "passkey.json"
    save_passkey("blue tigers singing", path)
    assert check_passkey(heard, path)


@pytest.mark.parametrize("heard", ["blue tigers", "my passkey is red tigers singing", "singing tigers blue"])
def test_wrong_or_partial_passkey_still_rejected(tmp_path, heard):
    path = tmp_path / "passkey.json"
    save_passkey("blue tigers singing", path)
    assert not check_passkey(heard, path)


def reversible():
    # stand-ins for Windows' encryption (DPAPI), so tests don't depend on the account
    return dict(protect=lambda b: b[::-1], unprotect=lambda b: b[::-1])


@pytest.mark.parametrize("heard", ["blue tiger singing", "blue tigers singin", "Blue tigers, singing please"])
def test_small_mishearings_of_the_passkey_are_accepted(tmp_path, heard):
    # Real log: the owner's correct passkey was rejected 3 times and Nuero locked.
    path = tmp_path / "passkey.json"
    save_passkey("blue tigers singing", path, **reversible())
    assert check_passkey(heard, path, **reversible())


@pytest.mark.parametrize("heard", ["red lions dancing", "blue", "blue tigers", "green tigers swimming"])
def test_wrong_passkeys_still_rejected(tmp_path, heard):
    path = tmp_path / "passkey.json"
    save_passkey("blue tigers singing", path, **reversible())
    assert not check_passkey(heard, path, **reversible())


def test_passkey_file_keeps_no_readable_passkey(tmp_path):
    path = tmp_path / "passkey.json"
    save_passkey("blue tigers singing", path, **reversible())
    assert "blue" not in path.read_text() and "tigers" not in path.read_text()


def test_closeness_score_for_the_log(tmp_path):
    from nuero.voicelock import passkey_closeness

    path = tmp_path / "passkey.json"
    save_passkey("blue tigers singing", path, **reversible())
    assert passkey_closeness("blue tiger singing", path, **reversible()) > 0.9
    assert passkey_closeness("red lions dancing", path, **reversible()) < 0.6


def test_old_passkey_files_still_work(tmp_path):
    import json

    path = tmp_path / "passkey.json"
    save_passkey("blue tigers singing", path)
    data = json.loads(path.read_text())
    del data["letters"]
    path.write_text(json.dumps(data))
    assert check_passkey("Blue tigers singing.", path)


def test_check_passkey_missing_file(tmp_path):
    assert not check_passkey("anything", tmp_path / "none.json")


def test_build_voiceprint_is_unit_mean():
    voiceprint = build_voiceprint([[1, 0], [0, 1]], lambda clip: np.array(clip, dtype=float))
    np.testing.assert_allclose(voiceprint, [0.70710678, 0.70710678], atol=1e-6)


@pytest.fixture
def files(tmp_path):
    np.save(tmp_path / "vp.npy", np.array([1.0, 0.0]))
    save_passkey("blue tiger", tmp_path / "pk.json")
    return tmp_path


def make_lock(folder, vector=(1.0, 0.0), clock=None, embed=None):
    return VoiceLock(
        folder / "vp.npy",
        folder / "pk.json",
        threshold=0.8,
        embed=embed or (lambda audio: np.array(vector)),
        clock=clock or Clock(),
    )


def test_owner_voice_passes(files):
    assert make_lock(files, vector=(0.9, 0.436)).is_owner(b"audio")


def test_other_voice_fails(files):
    assert not make_lock(files, vector=(0.5, 0.866)).is_owner(b"audio")


def test_missing_voiceprint_fails(files):
    (files / "vp.npy").unlink()
    lock = make_lock(files)
    assert not lock.has_voiceprint()
    assert not lock.is_owner(b"audio")


def test_embedding_error_fails(files):
    def boom(audio):
        raise ValueError("too short")

    assert not make_lock(files, embed=boom).is_owner(b"")


def test_warm_up_runs_the_embedder_once(files):
    calls = []
    lock = make_lock(files, embed=lambda audio: calls.append(len(audio)) or np.array([1.0, 0.0]))
    lock.warm_up()
    assert len(calls) == 1 and calls[0] > 0


def test_warm_up_ignores_errors(files):
    def boom(audio):
        raise ValueError("no speech")

    make_lock(files, embed=boom).warm_up()  # must not raise


def test_session_voice_is_learned_and_used_mid_conversation(files):
    # Real numbers: same voice vs this conversation's voice 0.89, a different voice 0.50.
    voices = {b"me": np.array([1.0, 0.0]), b"me again": np.array([0.95, 0.31]), b"father": np.array([0.5, 0.866])}
    lock = make_lock(files, embed=lambda audio: voices[audio])
    lock.start_session(b"me")
    assert lock.same_speaker(b"me again")
    assert not lock.same_speaker(b"father")


def test_session_reference_adapts_to_the_owner(files):
    voices = {b"start": np.array([1.0, 0.0]), b"later": np.array([0.8, 0.6])}
    lock = make_lock(files, embed=lambda audio: voices[audio])
    lock.start_session(b"start")
    assert lock.same_speaker(b"later")  # 0.80: passes, and the reference moves toward it
    assert lock.session_score(b"later") > 0.8


def test_without_a_session_voice_the_setup_voiceprint_is_used(files):
    lock = make_lock(files, vector=(0.9, 0.436))
    assert lock.same_speaker(b"audio")  # owner voiceprint score 0.9
    lock.start_session(b"x")
    lock.end_session()
    assert lock.same_speaker(b"audio")


def test_success_resets_wrong_count(files):
    lock = make_lock(files)
    assert lock.try_passkey("nope") == "wrong"
    assert lock.try_passkey("nope") == "wrong"
    assert lock.try_passkey("blue tiger") == "ok"
    assert lock.try_passkey("nope") == "wrong"


def test_three_wrong_locks_for_five_minutes(files):
    clock = Clock()
    lock = make_lock(files, clock=clock)
    assert lock.try_passkey("a") == "wrong"
    assert lock.try_passkey("b") == "wrong"
    assert lock.try_passkey("c") == "locked"
    assert lock.is_locked()
    assert lock.try_passkey("blue tiger") == "locked"
    clock.t = 301
    assert not lock.is_locked()
    assert lock.try_passkey("blue tiger") == "ok"


def test_owner_is_not_thrown_out_when_the_short_start_clip_is_a_poor_match(files):
    # Real numbers (10:36): the owner's own sentences scored 0.40 and 0.65 against the short
    # "Hey Nuero" clip, and got "Oops". Matching the owner's set-up voiceprint is enough.
    voices = {b"hey nuero": np.array([0.2, 0.98]), b"owner sentence": np.array([0.95, 0.31]),
              b"friend": np.array([0.3, -0.954])}
    lock = make_lock(files, embed=lambda audio: voices[audio])  # voiceprint (1, 0), threshold 0.8
    lock.start_session(b"hey nuero")
    assert lock.same_speaker(b"owner sentence")
    assert not lock.same_speaker(b"friend")  # matches neither: still "Oops"


def test_typed_passkey_must_match_exactly(tmp_path):
    # The passkey is typed now (dots in the bar), so capitals, numbers and symbols count, and
    # nothing "close enough" gets in (the old spoken passkey had to tolerate mishearings).
    from nuero.voicelock import check_passkey, passkey_closeness, save_typed_passkey

    path = tmp_path / "pk.json"
    save_typed_passkey("Moon#River7", path)
    assert check_passkey("Moon#River7", path)
    assert check_passkey("  Moon#River7 ", path)  # stray spaces around it are fine
    for wrong in ("moon#river7", "MoonRiver7", "Moon#River", "Moon#River77", "my passkey is Moon#River7"):
        assert not check_passkey(wrong, path), wrong
    assert passkey_closeness("Moon#River", path) == 0.0  # nothing about it is kept to compare
    assert "Moon" not in path.read_text(encoding="utf-8")  # only a hash is stored


def test_two_models_combined_give_the_average_of_their_scores():
    # 29 Oct real test on the owner's 20 recordings vs 17 other voices: the old model overlapped
    # (gap -0.07); TitaNet and ERes2Net together kept every other voice below the owner (gap +0.10).
    from nuero.voicelock import combine

    a1, a2 = np.array([1.0, 0.0]), np.array([0.0, 2.0, 0.0])  # model 1 and model 2 for clip A
    b1, b2 = np.array([0.6, 0.8]), np.array([0.0, 0.0, 1.0])  # for clip B
    score = float(combine([a1, a2]) @ combine([b1, b2]))
    assert abs(score - (0.6 + 0.0) / 2) < 1e-9


def test_voiceprint_keeps_each_model_s_half_balanced():
    from nuero.voicelock import combine

    clips = [combine([np.array([1.0, 0.0]), np.array([0.0, 1.0])]),
             combine([np.array([0.0, 1.0]), np.array([0.0, 1.0])])]
    voiceprint = build_voiceprint(clips, lambda c: c, parts=2)
    first, second = voiceprint[:2], voiceprint[2:]
    assert abs(np.linalg.norm(first) - np.linalg.norm(second)) < 1e-9
    assert abs(np.linalg.norm(voiceprint) - 1) < 1e-9


def test_mid_conversation_uses_the_same_bar_as_the_start(files):
    voices = {b"start": np.array([1.0, 0.0]), b"owner": np.array([0.85, 0.53]), b"other": np.array([0.3, 0.95])}
    lock = make_lock(files, embed=lambda audio: voices[audio])  # threshold 0.8
    lock.start_session(b"start")
    assert lock.same_speaker(b"owner")  # 0.85: above the bar
    assert not lock.same_speaker(b"other")  # 0.30 against both the session and the voiceprint

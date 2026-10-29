import json

from nuero.config import Settings, load_api_key, load_settings, save_api_key


def test_missing_settings_file_gives_defaults(tmp_path):
    assert load_settings(tmp_path / "nope.json") == Settings()


def test_every_voice_is_male_by_default():
    # Owner picked Charon out of 4 male Live voices; the backup voice is male too.
    settings = Settings()
    assert settings.live_voice == "Charon"
    assert settings.voice == "en-US-ChristopherNeural"


def test_owner_name_default():
    assert Settings().owner_name == "Ramanar"


def test_home_city_default():
    assert Settings().home_city == "Trichy"


def test_settings_file_overrides_and_ignores_unknown(tmp_path):
    path = tmp_path / "settings.json"
    path.write_text(
        json.dumps({"voice": "en-GB-SoniaNeural", "orb_size": 90, "bogus": 1}),
        encoding="utf-8",
    )
    settings = load_settings(path)
    assert settings.voice == "en-GB-SoniaNeural"
    assert settings.orb_size == 90
    assert settings.gemini_model == "gemini-3.5-flash"
    # Fastest Live model in the real test: tool call 0.02 s, first voice 0.55 s after speech ended.
    assert settings.live_model == "gemini-3.1-flash-live-preview"
    assert settings.conversation_idle_s == 60
    # Owner's real scores on the laptop mic: 0.53-0.85 (typically ~0.68); other voices: 0.41-0.61.
    assert settings.voice_match_threshold == 0.42  # TitaNet + ERes2Net combined (29 Oct real test)


def test_api_key_round_trip(tmp_path):
    env = tmp_path / ".env"
    save_api_key("  abc123 ", env)
    assert load_api_key(env) == "abc123"


def test_missing_or_blank_api_key_is_none(tmp_path):
    env = tmp_path / ".env"
    assert load_api_key(env) is None
    env.write_text("GEMINI_API_KEY=\n", encoding="utf-8")
    assert load_api_key(env) is None

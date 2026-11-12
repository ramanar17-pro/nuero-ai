import zipfile

import pytest

import install


def test_extract_model_renames_top_folder(tmp_path):
    zip_path = tmp_path / "model.zip"
    with zipfile.ZipFile(zip_path, "w") as zf:
        zf.writestr("vosk-model-small-en-us-0.15/am/final.mdl", "x")
        zf.writestr("vosk-model-small-en-us-0.15/README", "r")
    target = tmp_path / "models" / "vosk-small"
    target.parent.mkdir()
    install.extract_model(zip_path, target)
    assert (target / "am" / "final.mdl").read_text() == "x"
    assert not (target.parent / "vosk-model-small-en-us-0.15").exists()


def test_pythonw_path_prefers_pythonw(tmp_path):
    (tmp_path / "python.exe").write_text("")
    (tmp_path / "pythonw.exe").write_text("")
    assert install.pythonw_path(str(tmp_path / "python.exe")) == tmp_path / "pythonw.exe"


def test_pythonw_path_falls_back(tmp_path):
    (tmp_path / "python.exe").write_text("")
    assert install.pythonw_path(str(tmp_path / "python.exe")) == tmp_path / "python.exe"


def test_check_python_rejects_old_versions():
    with pytest.raises(SystemExit):
        install.check_python((3, 10))
    install.check_python((3, 11))


def test_ten_enrollment_sentences():
    assert len(install.ENROLL_SENTENCES) == 10


def typing(monkeypatch, answers):
    answers = list(answers)
    monkeypatch.setattr(install.getpass, "getpass", lambda prompt="": answers.pop(0))


def test_change_passkey_is_all_typed(monkeypatch, tmp_path):
    from nuero.voicelock import check_passkey, save_typed_passkey

    path = tmp_path / "passkey.json"
    save_typed_passkey("Old#Key1", path)
    monkeypatch.setattr(install, "PASSKEY", path)
    typing(monkeypatch, ["Old#Key1", "abc", "New$Key22", "New$Key2", "New$Key22", "New$Key22"])
    install.choose_passkey()  # too short, then a mismatch, then right
    assert check_passkey("New$Key22", path)
    assert not check_passkey("Old#Key1", path)


def test_wrong_current_passkey_changes_nothing(monkeypatch, tmp_path):
    from nuero.voicelock import check_passkey, save_typed_passkey

    path = tmp_path / "passkey.json"
    save_typed_passkey("Old#Key1", path)
    monkeypatch.setattr(install, "PASSKEY", path)
    typing(monkeypatch, ["guess"])
    with pytest.raises(SystemExit):
        install.choose_passkey()
    assert check_passkey("Old#Key1", path)


def test_window_from_tray_stays_open_after_wrong_passkey(monkeypatch, tmp_path, capsys):
    from nuero.voicelock import save_typed_passkey

    path = tmp_path / "passkey.json"
    save_typed_passkey("Old#Key1", path)
    monkeypatch.setattr(install, "PASSKEY", path)
    monkeypatch.setattr(install, "check_python", lambda: None)
    typing(monkeypatch, ["guess"])
    pauses = []
    monkeypatch.setattr("builtins.input", lambda prompt="": pauses.append(prompt) or "")
    install.main(["--passkey"])
    assert "not the current passkey" in capsys.readouterr().out
    assert len(pauses) == 1


def test_voice_models_are_downloaded_once(tmp_path):
    from nuero.voicelock import SPEAKER_MODELS

    fetched = []

    def fetch(url, path):
        fetched.append(url)
        open(path, "wb").close()

    install.download_speaker_models(tmp_path, fetch=fetch)
    install.download_speaker_models(tmp_path, fetch=fetch)
    assert len(fetched) == len(SPEAKER_MODELS)
    assert all(url.startswith("https://github.com/k2-fsa/sherpa-onnx/") for url in fetched)

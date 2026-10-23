import logging

import main


def test_installer_command_uses_console_python(tmp_path):
    (tmp_path / "python.exe").write_text("")
    (tmp_path / "pythonw.exe").write_text("")
    command = main.installer_command("--voice", executable=str(tmp_path / "pythonw.exe"))
    assert command == [str(tmp_path / "python.exe"), str(main.ROOT / "install.py"), "--voice"]


def test_installer_command_falls_back_to_current_python(tmp_path):
    (tmp_path / "pythonw.exe").write_text("")
    command = main.installer_command("--passkey", executable=str(tmp_path / "pythonw.exe"))
    assert command[0] == str(tmp_path / "pythonw.exe")


def test_setup_logging_writes_to_file(tmp_path):
    log_file = tmp_path / "nuero.log"
    main.setup_logging(log_file)
    logging.getLogger("nuero.test").warning("hello log")
    for handler in logging.getLogger().handlers:
        handler.flush()
    assert "hello log" in log_file.read_text(encoding="utf-8")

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


def test_warm_up_warms_every_slow_part():
    calls = []

    class Part:
        def __init__(self, name):
            self.name = name

        def warm_up(self):
            calls.append(self.name)

    main.warm_up(Part("ears"), Part("lock"), Part("speaker"))
    assert calls == ["ears", "lock", "speaker"]


def test_only_one_nuero_can_run(tmp_path):
    lock_path = tmp_path / "nuero.lock"
    first = main.acquire_single_instance(lock_path)
    assert first is not None
    assert main.acquire_single_instance(lock_path) is None
    first.unlock()
    assert main.acquire_single_instance(lock_path) is not None


def test_allow_ctrl_c_restores_default_interrupt():
    import signal

    previous = signal.getsignal(signal.SIGINT)
    try:
        main.allow_ctrl_c()
        assert signal.getsignal(signal.SIGINT) is signal.SIG_DFL
    finally:
        signal.signal(signal.SIGINT, previous)


def test_setup_logging_writes_to_file(tmp_path):
    log_file = tmp_path / "nuero.log"
    main.setup_logging(log_file)
    logging.getLogger("nuero.test").warning("hello log")
    for handler in logging.getLogger().handlers:
        handler.flush()
    assert "hello log" in log_file.read_text(encoding="utf-8")

from nuero.admin import check_admin_password, save_admin_password


def test_admin_password_round_trip(tmp_path):
    path = tmp_path / "admin.json"
    save_admin_password("testpass#", path)
    assert check_admin_password("testpass#", path)
    assert "testpass" not in path.read_text()


def test_admin_password_is_exact(tmp_path):
    path = tmp_path / "admin.json"
    save_admin_password("testpass#", path)
    assert not check_admin_password("Testpass#", path)
    assert not check_admin_password("testpass", path)
    assert not check_admin_password("", path)


def test_missing_admin_file_denies(tmp_path):
    assert not check_admin_password("testpass#", tmp_path / "admin.json")

import pytest

from nuero.actions import web


@pytest.fixture
def opened(monkeypatch):
    urls = []
    monkeypatch.setattr(web, "open_url", urls.append)
    return urls


def test_google_search_opens_encoded_url(opened):
    assert web.google_search("best laptops 2026") == "Here are the Google results for best laptops 2026."
    assert opened == ["https://www.google.com/search?q=best+laptops+2026"]


def test_open_website_accepts_https(opened):
    assert web.open_website("https://www.youtube.com") == "Opening youtube.com."
    assert opened == ["https://www.youtube.com"]


def test_open_website_rejects_other_schemes(opened):
    assert "http or https" in web.open_website("file:///C:/Windows")
    assert opened == []


def test_extract_video_id_finds_first():
    html = 'junk "videoId":"dQw4w9WgXcQ" more "videoId":"aaaaaaaaaaa"'
    assert web.extract_video_id(html) == "dQw4w9WgXcQ"


def test_extract_video_id_none_when_missing():
    assert web.extract_video_id("<html></html>") is None


def test_play_youtube_opens_watch_page(opened, monkeypatch):
    monkeypatch.setattr(web, "fetch", lambda url: '"videoId":"dQw4w9WgXcQ"')
    assert web.play_youtube("believer") == "Playing believer on YouTube."
    assert opened == ["https://www.youtube.com/watch?v=dQw4w9WgXcQ"]


def test_play_youtube_falls_back_to_results(opened, monkeypatch):
    def boom(url):
        raise OSError("no network")

    monkeypatch.setattr(web, "fetch", boom)
    assert web.play_youtube("believer") == "I opened YouTube results for believer."
    assert opened == ["https://www.youtube.com/results?search_query=believer"]


def test_find_browser_returns_first_existing(tmp_path):
    edge = tmp_path / "msedge.exe"
    edge.write_text("")
    assert web.find_browser([tmp_path / "missing.exe", edge]) == edge
    assert web.find_browser([tmp_path / "missing.exe"]) is None


def test_edge_is_preferred_over_chrome():
    # The owner's Gmail is signed in to Edge, their default browser.
    names = [p.name for p in web.BROWSER_CANDIDATES]
    assert names.index("msedge.exe") < names.index("chrome.exe")

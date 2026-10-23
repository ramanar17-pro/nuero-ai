import pytest

from nuero.router import route

KNOWN_APPS = {"notepad", "google chrome", "visual studio code", "calculator", "spotify"}


def app_exists(name):
    return name.lower() in KNOWN_APPS or name.lower() in {"chrome", "vs code"}


@pytest.mark.parametrize(
    "text, name, args",
    [
        # apps
        ("open notepad", "open_app", {"name": "notepad"}),
        ("Open Notepad.", "open_app", {"name": "notepad"}),
        ("Hey new arrow, open notepad please.", "open_app", {"name": "notepad"}),
        ("launch google chrome", "open_app", {"name": "google chrome"}),
        ("start the calculator app", "open_app", {"name": "calculator"}),
        # folders
        ("open downloads", "open_folder", {"name": "downloads"}),
        ("Open my Downloads folder please.", "open_folder", {"name": "downloads"}),
        ("open the documents folder", "open_folder", {"name": "documents"}),
        # websites
        ("open youtube", "open_website", {"url": "https://www.youtube.com"}),
        ("Open Gmail.", "open_website", {"url": "https://mail.google.com"}),
        # youtube
        ("play believer on youtube", "play_youtube", {"query": "believer"}),
        ("Play Believer by Imagine Dragons.", "play_youtube", {"query": "believer by imagine dragons"}),
        # search
        ("search for best laptops 2026", "google_search", {"query": "best laptops 2026"}),
        ("Google how tall is mount everest?", "google_search", {"query": "how tall is mount everest"}),
        # volume
        ("volume 30", "set_volume", {"level": 30}),
        ("Set the volume to 45.", "set_volume", {"level": 45}),
        ("volume up", "set_volume", {"change": "up"}),
        ("make it louder", "set_volume", {"change": "up"}),
        ("turn the volume down", "set_volume", {"change": "down"}),
        ("mute", "set_volume", {"change": "mute"}),
        ("unmute", "set_volume", {"change": "unmute"}),
        # brightness
        ("brightness 70", "set_brightness", {"level": 70}),
        ("set brightness to 20 percent", "set_brightness", {"level": 20}),
        ("brighter", "set_brightness", {"change": "up"}),
        ("make the screen darker", "set_brightness", {"change": "down"}),
        # files
        ("find my resume", "find_file", {"name": "resume"}),
        ("Find the file called budget.", "find_file", {"name": "budget"}),
        # closing
        ("close notepad", "close_app", {"name": "notepad"}),
        ("Close Google Chrome.", "close_app", {"name": "google chrome"}),
        ("close youtube", "close_website", {"name": "youtube"}),
        ("Close the Gmail tab.", "close_website", {"name": "gmail"}),
        # shutdown (still asks yes/no before doing anything)
        ("shut down the laptop", "shutdown", {}),
        ("Shutdown.", "shutdown", {}),
    ],
)
def test_simple_commands_are_handled_locally(text, name, args):
    decision = route(text, app_exists=app_exists)
    assert decision is not None
    assert (decision.kind, decision.name, decision.args) == ("call", name, args)


@pytest.mark.parametrize(
    "text",
    [
        "what is quantum physics",
        "write an email to my teacher asking for leave tomorrow",
        "who won yesterday's match",
        "open my resume",  # not an app or folder: let Gemini decide (find_file)
        "tell me a joke",
        "",
    ],
)
def test_everything_else_goes_to_gemini(text):
    assert route(text, app_exists=app_exists) is None

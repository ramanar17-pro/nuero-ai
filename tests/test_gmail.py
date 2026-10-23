from urllib.parse import parse_qs, urlparse

from nuero.actions import gmail


def params(url):
    return {k: v[0] for k, v in parse_qs(urlparse(url).query).items()}


def test_compose_url_fills_subject_and_body():
    p = params(gmail.compose_url("Manikandan ST", "Meeting", "See you at 5 & bring the notes."))
    assert p["view"] == "cm"
    assert p["su"] == "Meeting"
    assert p["body"] == "See you at 5 & bring the notes."
    assert "to" not in p  # a name is typed into To so Gmail can search contacts


def test_compose_url_uses_an_address_directly():
    assert params(gmail.compose_url("mani.st@gmail.com", "", "Hi"))["to"] == "mani.st@gmail.com"


def run(to, subject="", body="Hello", window_opens=True):
    steps = []
    reply = gmail.send_email(
        to, subject, body,
        open_url=lambda url: steps.append(("open", params(url).get("su"), params(url).get("to"))),
        wait_for_gmail=lambda timeout: window_opens,
        type_text=lambda text: steps.append(("type", text)),
        press=lambda *keys: steps.append(("press",) + keys),
        sleep=lambda s: None,
    )
    return reply, steps


def test_send_to_a_name_searches_contacts_then_sends():
    reply, steps = run("Manikandan ST", subject="Meeting")
    assert steps == [
        ("open", "Meeting", None),
        ("type", "Manikandan ST"),
        ("press", "enter"),        # pick Gmail's top suggestion
        ("press", "ctrl", "enter"),  # Gmail's send shortcut
    ]
    assert reply == "I've sent the email to Manikandan ST."


def test_send_to_an_address_skips_the_search():
    reply, steps = run("mani.st@gmail.com")
    assert steps == [("open", None, "mani.st@gmail.com"), ("press", "ctrl", "enter")]


def test_nothing_is_pressed_if_gmail_does_not_open():
    reply, steps = run("Manikandan ST", window_opens=False)
    assert [s[0] for s in steps] == ["open"]
    assert "signed in to Gmail" in reply


def test_needs_a_recipient():
    reply, steps = run("  ")
    assert steps == []
    assert "Who" in reply

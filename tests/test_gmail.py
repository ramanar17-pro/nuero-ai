from urllib.parse import parse_qs, urlparse

from nuero.actions import gmail


def params(url):
    return {k: v[0] for k, v in parse_qs(urlparse(url).query).items()}


def test_compose_opens_empty_so_everything_is_typed_visibly():
    p = params(gmail.COMPOSE_URL)
    assert p["view"] == "cm"
    assert "su" not in p and "body" not in p and "to" not in p


def run(to, subject="Meeting", body="See you at 5.", opens=True, closes=True):
    steps = []
    reply = gmail.send_email(
        to, subject, body,
        open_url=lambda url: steps.append(("open",)),
        wait_for_compose=lambda timeout: opens,
        wait_for_sent=lambda timeout: closes,
        type_text=lambda text: steps.append(("type", text)),
        press=lambda *keys: steps.append(("press",) + keys),
        sleep=lambda s: None,
    )
    return reply, steps


def test_types_every_field_then_sends():
    reply, steps = run("Manikandan ST")
    assert steps == [
        ("open",),
        ("type", "Manikandan ST"),
        ("press", "enter"),          # pick Gmail's contact suggestion
        ("press", "tab"),
        ("type", "Meeting"),
        ("press", "tab"),
        ("type", "See you at 5."),
        ("press", "ctrl", "enter"),  # Gmail's Send shortcut
    ]
    assert reply == "Sent the email to Manikandan ST."


def test_empty_subject_is_skipped_but_message_still_typed():
    reply, steps = run("mani.st@gmail.com", subject="")
    assert ("type", "") not in steps
    assert steps[-2] == ("type", "See you at 5.")


def test_nothing_typed_if_compose_does_not_open():
    reply, steps = run("Manikandan ST", opens=False)
    assert steps == [("open",)]
    assert "signed in" in reply


def test_says_so_if_sending_cannot_be_confirmed():
    reply, steps = run("Manikandan ST", closes=False)
    assert steps[-1] == ("press", "ctrl", "enter")
    assert "couldn't confirm" in reply


def test_needs_a_recipient():
    reply, steps = run("  ")
    assert steps == []
    assert "Who" in reply


def test_typing_splits_plain_text_from_special_characters():
    typed, pasted = [], []
    gmail.type_like_a_person("Hi ரமணர் ok", write=lambda t, interval: typed.append(t), paste=pasted.append)
    assert typed == ["Hi ", " ok"]
    assert pasted == ["ரமணர்"]

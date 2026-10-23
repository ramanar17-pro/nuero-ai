from nuero.actions import weather

GEO = {"results": [{"name": "Trichy", "admin1": "Tamil Nadu", "latitude": 10.8, "longitude": 78.7}]}
FORECAST = {
    "current": {"temperature_2m": 31.4, "weather_code": 2},
    "daily": {
        "time": ["2026-10-24", "2026-10-25", "2026-10-26"],
        "weather_code": [2, 61, 95],
        "temperature_2m_min": [24.2, 23.8, 23.1],
        "temperature_2m_max": [33.1, 30.4, 29.0],
        "precipitation_probability_max": [10, 70, 90],
    },
}


def fake_fetch(urls):
    def fetch(url):
        urls.append(url)
        return GEO if "geocoding" in url else FORECAST

    return fetch


def test_weather_reports_now_and_the_coming_days():
    urls = []
    text = weather.get_weather("", home="Trichy", fetch_json=fake_fetch(urls))
    assert text.startswith("Weather for Trichy, Tamil Nadu. Now: 31°C, partly cloudy.")
    assert "Sun 25 Oct: 24 to 30°C, slight rain, 70% chance of rain" in text
    assert "Mon 26 Oct: 23 to 29°C, thunderstorm, 90% chance of rain" in text
    assert "name=Trichy" in urls[0]  # no place said: the home city


def test_weather_for_a_named_place():
    urls = []
    weather.get_weather("Chennai", home="Trichy", fetch_json=fake_fetch(urls))
    assert "name=Chennai" in urls[0]


def test_unknown_place():
    text = weather.get_weather("Atlantis", home="Trichy", fetch_json=lambda url: {"results": []})
    assert text == "I couldn't find a place called Atlantis."


def test_weather_offline():
    def boom(url):
        raise OSError("no internet")

    assert weather.get_weather("", home="Trichy", fetch_json=boom) == "I can't get the weather right now."

"""Weather looked up silently (Open-Meteo: free, no key), for Nuero to say out loud. No browser tab."""
import json
import urllib.parse
import urllib.request
from datetime import date

GEOCODE = "https://geocoding-api.open-meteo.com/v1/search"
FORECAST = "https://api.open-meteo.com/v1/forecast"
DAYS = 7

# WMO weather codes -> words
_CODES = {
    0: "clear sky", 1: "mainly clear", 2: "partly cloudy", 3: "overcast", 45: "fog", 48: "fog",
    51: "light drizzle", 53: "drizzle", 55: "heavy drizzle", 61: "slight rain", 63: "rain",
    65: "heavy rain", 80: "rain showers", 81: "rain showers", 82: "violent rain showers",
    95: "thunderstorm", 96: "thunderstorm with hail", 99: "thunderstorm with hail",
}


def _fetch_json(url: str) -> dict:
    with urllib.request.urlopen(url, timeout=10) as response:
        return json.load(response)


def _words(code) -> str:
    return _CODES.get(code, "mixed weather")


def get_weather(place: str = "", home: str = "Trichy", fetch_json=_fetch_json) -> str:
    """Current weather and the next 7 days, as plain text for Live to answer from."""
    place = place.strip() or home
    try:
        found = fetch_json(GEOCODE + "?" + urllib.parse.urlencode({"name": place, "count": 1, "language": "en"}))
        results = found.get("results") or []
        if not results:
            return f"I couldn't find a place called {place}."
        spot = results[0]
        data = fetch_json(FORECAST + "?" + urllib.parse.urlencode({
            "latitude": spot["latitude"], "longitude": spot["longitude"], "timezone": "auto",
            "forecast_days": DAYS, "current": "temperature_2m,weather_code",
            "daily": "weather_code,temperature_2m_min,temperature_2m_max,precipitation_probability_max",
        }))
    except OSError:
        return "I can't get the weather right now."
    name = ", ".join(p for p in (spot.get("name"), spot.get("admin1")) if p)
    now = data["current"]
    lines = [f"Weather for {name}. Now: {round(now['temperature_2m'])}°C, {_words(now['weather_code'])}."]
    daily = data["daily"]
    for i, day in enumerate(daily["time"]):
        label = date.fromisoformat(day).strftime("%a %d %b").replace(" 0", " ")
        lines.append(
            f"{label}: {round(daily['temperature_2m_min'][i])} to {round(daily['temperature_2m_max'][i])}°C, "
            f"{_words(daily['weather_code'][i])}, {daily['precipitation_probability_max'][i]}% chance of rain."
        )
    return " ".join(lines)

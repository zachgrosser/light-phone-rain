"""What the radar sources have in common."""

from datetime import datetime, timezone

from radar import STEP


class Unavailable(Exception):
    """There should be radar here, but there isn't any right now."""


def now():
    return datetime.now(timezone.utc)


def nowcast(source, issued, start, step, rain):
    return {
        "source": source,
        "issued": int(issued.timestamp()),
        "start": int(start.timestamp()),
        "stepSeconds": int(step.total_seconds()),
        "mm": rain,
    }


def answer_from(forecast, latitude, longitude):
    rain = forecast.rain_at(latitude, longitude)
    return rain and nowcast(forecast.source, forecast.issued, forecast.start, STEP, rain)

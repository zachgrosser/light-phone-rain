"""Answers "how much rain in the next two hours, here?" from KNMI's radar forecast."""

import json
import logging
import os
import threading
import time
import urllib.error
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

from knmi import Knmi
from radar import STEP, Forecast, read_range

log = logging.getLogger("drizzle-radar")

# KNMI puts out a file every 5 minutes, usually 2 to 2.5 minutes after its time.
PUBLISH_DELAY = timedelta(seconds=165)
RETRY_SECONDS = 60
MAX_RETRY_SECONDS = 600
TOO_OLD = timedelta(minutes=20)


def now():
    return datetime.now(timezone.utc)


class Radar:
    """Keeps the newest forecast in memory. Nothing is written to disk."""

    def __init__(self, knmi):
        self.knmi = knmi
        self.name = None
        self.forecast = None
        self.in_range = None

    def update(self):
        """True if there was a new forecast."""
        name = self.knmi.latest_forecast()
        if name == self.name:
            return False
        try:
            self.in_range = read_range(self.knmi.measured_for(name))
        except (OSError, KeyError) as error:
            # the range rarely changes, so the last one will do
            if self.in_range is None:
                raise
            log.warning("No measured rain for %s: %s", name, error)
        self.forecast = Forecast(self.knmi.forecast(name), self.in_range)
        self.name = name
        return True

    def current(self):
        forecast = self.forecast
        return forecast if forecast and now() - forecast.issued < TOO_OLD else None

    def run(self):
        wait = RETRY_SECONDS
        while True:
            try:
                if self.update():
                    log.info("Loaded %s", self.name)
                    due = self.forecast.issued + STEP + PUBLISH_DELAY
                    wait = max((due - now()).total_seconds(), RETRY_SECONDS)
                else:
                    wait = RETRY_SECONDS
            except Exception as error:
                wait = min(max(wait, RETRY_SECONDS) * 2, MAX_RETRY_SECONDS)
                if isinstance(error, urllib.error.HTTPError) and error.code == 429:
                    wait = MAX_RETRY_SECONDS
                log.warning("Update failed, next try in %d s: %s", wait, error)
            time.sleep(wait)


def answer(radar, target):
    """The HTTP status and JSON for a request."""
    url = urlsplit(target)
    forecast = radar.current()
    if url.path == "/health":
        issued = radar.forecast.issued.isoformat() if radar.forecast else None
        return (200 if forecast else 503), {"ok": forecast is not None, "issued": issued}
    if url.path != "/v1/nowcast":
        return 404, {"error": "not found"}
    query = parse_qs(url.query)
    try:
        latitude, longitude = float(query["lat"][0]), float(query["lon"][0])
    except (KeyError, ValueError):
        return 400, {"error": "lat and lon are needed"}
    if not (-90 <= latitude <= 90 and -180 <= longitude <= 180):
        return 400, {"error": "lat or lon is out of bounds"}
    if forecast is None:
        return 503, {"error": "no recent radar"}
    rain = forecast.rain_at(latitude, longitude)
    if rain is None:
        return 404, {"error": "out of range"}
    return 200, {
        "source": "KNMI",
        "issued": int(forecast.issued.timestamp()),
        "start": int(forecast.start.timestamp()),
        "stepSeconds": int(STEP.total_seconds()),
        "mm": rain,
    }


class Handler(BaseHTTPRequestHandler):
    radar = None
    timeout = 10
    server_version = "DrizzleRadar"
    sys_version = ""

    def do_GET(self):
        status, body = answer(self.radar, self.path)
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    # Requests contain where someone is, so they're never logged.
    def log_message(self, *args):
        pass


def main():
    logging.basicConfig(level=logging.INFO, format="%(message)s")
    key = os.environ.get("KNMI_API_KEY")
    if not key:
        raise SystemExit("KNMI_API_KEY is missing")
    radar = Radar(Knmi(key))
    threading.Thread(target=radar.run, daemon=True).start()
    Handler.radar = radar
    port = int(os.environ.get("PORT", "8377"))
    log.info("Listening on 127.0.0.1:%d", port)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()


if __name__ == "__main__":
    main()

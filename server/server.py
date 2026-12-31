"""Answers "how much rain in the next two hours, here?" from the radar forecasts of several weather services."""

import json
import logging
import os
import threading
import time
import urllib.error
from datetime import timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

from alerts import Warnings
from dwd import Germany
from eccc import NorthAmerica
from knmi import Knmi
from radar import STEP, read_knmi, read_range
from source import Unavailable, answer_from, now
from storm import Hail, Lightning

log = logging.getLogger("drizzle-radar")

# KNMI puts out a file every 5 minutes, usually 2 to 2.5 minutes after its time.
PUBLISH_DELAY = timedelta(seconds=165)
RETRY_SECONDS = 60
MAX_RETRY_SECONDS = 600
TOO_OLD = timedelta(minutes=20)


class Netherlands:
    """Keeps KNMI's newest forecast in memory. Nothing is written to disk."""

    def __init__(self, knmi, loading):
        self.knmi = knmi
        self.loading = loading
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
        data = self.knmi.forecast(name)
        with self.loading:
            self.forecast = read_knmi(data, self.in_range)
        self.name = name
        return True

    def current(self):
        forecast = self.forecast
        return forecast if forecast and now() - forecast.issued < TOO_OLD else None

    def rain(self, latitude, longitude):
        # about where its map ends, for when there's no map to ask
        if not (48 <= latitude <= 56 and 0 <= longitude <= 11):
            return None
        forecast = self.current()
        if forecast is None:
            raise Unavailable
        return answer_from(forecast, latitude, longitude)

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


def answer(sources, target, warnings=None, storm=None):
    """The HTTP status and JSON for a request. The first source that sees the place answers."""
    url = urlsplit(target)
    if url.path == "/health":
        # only KNMI's radar is always there; the others wait until somebody asks
        radar = sources[0]
        ok = radar.current() is not None
        issued = radar.forecast.issued.isoformat() if radar.forecast else None
        return (200 if ok else 503), {"ok": ok, "issued": issued}
    if url.path not in ("/v1/nowcast", "/v1/warnings"):
        return 404, {"error": "not found"}
    query = parse_qs(url.query)
    try:
        latitude, longitude = float(query["lat"][0]), float(query["lon"][0])
    except (KeyError, ValueError):
        return 400, {"error": "lat and lon are needed"}
    if not (-90 <= latitude <= 90 and -180 <= longitude <= 180):
        return 400, {"error": "lat or lon is out of bounds"}
    if url.path == "/v1/warnings":
        found = {name: near for name, one in (storm or {}).items() if (near := one.near(latitude, longitude))}
        try:
            found["warnings"] = warnings.at(latitude, longitude)
        except Unavailable:
            pass
        return (200, found) if found else (503, {"error": "no recent warnings"})
    missing = False
    for source in sources:
        try:
            found = source.rain(latitude, longitude)
        except Unavailable:
            missing = True
            continue
        except Exception as error:
            # one broken source shouldn't stop the others, and the message could hold the location
            log.warning("%s: %s", type(source).__name__, type(error).__name__)
            missing = True
            continue
        if found:
            return 200, found
    return (503, {"error": "no recent radar"}) if missing else (404, {"error": "out of range"})


class Handler(BaseHTTPRequestHandler):
    sources = ()
    warnings = None
    storm = None
    timeout = 10
    server_version = "RainmateRadar"
    sys_version = ""

    def do_GET(self):
        status, body = answer(self.sources, self.path, self.warnings, self.storm)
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
    # reading a map takes the most memory, so only one at a time
    loading = threading.Lock()
    knmi = Knmi(key)
    netherlands = Netherlands(knmi, loading)
    threading.Thread(target=netherlands.run, daemon=True).start()
    germany = Germany(loading)
    threading.Thread(target=germany.run, daemon=True).start()
    Handler.sources = [netherlands, germany, NorthAmerica()]
    Handler.warnings = Warnings(knmi)
    Handler.storm = {"lightning": Lightning(), "hail": Hail(knmi)}
    for watcher in Handler.storm.values():
        threading.Thread(target=watcher.run, daemon=True).start()
    port = int(os.environ.get("PORT", "8377"))
    log.info("Listening on 127.0.0.1:%d", port)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()


if __name__ == "__main__":
    main()

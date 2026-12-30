"""Germany's radar forecast, from DWD's open data server."""

import logging
import threading
import time
import urllib.request
from datetime import timedelta

from agent import USER_AGENT
from radar import read_dwd
from source import Unavailable, answer_from, now

log = logging.getLogger("drizzle-radar")

LATEST = "https://opendata.dwd.de/weather/radar/composite/rv/composite_rv_LATEST.tar"

REFRESH_AFTER = timedelta(minutes=12)
TOO_OLD = timedelta(minutes=20)

# Phones check about every 15 minutes, so this is a couple of missed checks.
KEEP_GOING = timedelta(minutes=40)
CHECK_SECONDS = 20
RETRY_SECONDS = 120


def download():
    request = urllib.request.Request(LATEST, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=60) as response:
        return response.read()


class Germany:
    """A file is 6 MB and can take half a minute, so it's downloaded in the background, and only while
    somebody in Germany is asking."""

    def __init__(self, loading, download=download):
        self.loading = loading
        self.download = download
        self.forecast = None
        self.asked = None
        self.wanted = threading.Event()

    def _age(self):
        forecast = self.forecast
        return now() - forecast.issued if forecast else timedelta.max

    def update(self):
        """True if the forecast is recent enough for now."""
        if self._age() < REFRESH_AFTER:
            return True
        try:
            data = self.download()
            with self.loading:
                self.forecast = read_dwd(data)
            log.info("Loaded DWD's radar of %s", self.forecast.issued.strftime("%H:%M"))
            return True
        except Exception as error:
            log.warning("DWD: %s", error)
            return False

    def run(self):
        while True:
            self.wanted.wait()
            self.wanted.clear()
            while now() - self.asked < KEEP_GOING:
                time.sleep(CHECK_SECONDS if self.update() else RETRY_SECONDS)
            self.forecast = None

    def rain(self, latitude, longitude):
        if not (46 <= latitude <= 56 and 2 <= longitude <= 18):
            return None
        self.asked = now()
        self.wanted.set()
        forecast = self.forecast
        if forecast is None or now() - forecast.issued > TOO_OLD:
            raise Unavailable
        return answer_from(forecast, latitude, longitude)

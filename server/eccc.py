"""The radar forecast for the United States and Canada, from Environment and Climate Change Canada.

Their rules don't allow downloading the whole map, so this looks up one place at a time, and stops well
before the 86,400 requests a day they allow.
https://eccc-msc.github.io/open-data/en/usage-policy/
"""

import json
import logging
import math
import threading
import urllib.parse
import urllib.request
from collections import OrderedDict
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone

from agent import USER_AGENT
from source import Unavailable, now, nowcast

log = logging.getLogger("drizzle-radar")

GEOMET = "https://geo.weather.gc.ca/geomet"
LAYER = "Radar_1km_RainPrecipRate-Extrapolation"
TIME = "%Y-%m-%dT%H:%M:%SZ"

# They have one for every 6 minutes. Every second one is enough, and half the requests.
STEP = timedelta(minutes=12)
STEPS = 6
FAINT = 0.1
MARGIN_KM = 80

REMEMBER = timedelta(minutes=5)
REMEMBER_EDGE = timedelta(days=1)
REMEMBERED_PLACES = 2000
TOO_OLD = timedelta(minutes=30)
MOST_PER_DAY = 40_000


def look_up(latitude, longitude, **when):
    """The rain in mm an hour and the time of the forecast, or None where the radar can't see."""
    query = {
        "service": "WMS", "version": "1.3.0", "request": "GetFeatureInfo", "crs": "EPSG:4326",
        "layers": LAYER, "query_layers": LAYER, "info_format": "application/json",
        "bbox": f"{latitude - 0.015:.4f},{longitude - 0.015:.4f},{latitude + 0.015:.4f},{longitude + 0.015:.4f}",
        "width": 3, "height": 3, "i": 1, "j": 1, **when,
    }
    request = urllib.request.Request(f"{GEOMET}?{urllib.parse.urlencode(query)}", headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=5) as response:
        reply = json.load(response)
    # {} or an empty list
    if not reply or not reply["features"]:
        return None
    found = reply["features"][0]["properties"]
    return float(found["value"]), found["dim_reference_time"]


class Memory:
    def __init__(self, keep):
        self.keep = keep
        self.known = OrderedDict()
        self.lock = threading.Lock()

    def get(self, key):
        with self.lock:
            until, value = self.known.get(key, (None, None))
            return value if until and now() < until else None

    def put(self, key, value):
        with self.lock:
            self.known[key] = now() + self.keep, value
            self.known.move_to_end(key)
            while len(self.known) > REMEMBERED_PLACES:
                self.known.popitem(last=False)


class NorthAmerica:
    def __init__(self, look_up=look_up):
        self.look_up = look_up
        self.pool = ThreadPoolExecutor(6)
        self.answers = Memory(REMEMBER)
        self.edges = Memory(REMEMBER_EDGE)
        self.lock = threading.Lock()
        self.day, self.asked = None, 0

    def _spend(self, requests):
        with self.lock:
            if self.day != now().date():
                self.day, self.asked = now().date(), 0
            if self.asked + requests > MOST_PER_DAY:
                raise Unavailable
            self.asked += requests

    def _sees_around(self, latitude, longitude):
        """Rain from just outside the radar's sight would come without warning."""
        north = MARGIN_KM / 111.2
        east = north / math.cos(math.radians(latitude))
        around = [(latitude + north, longitude), (latitude - north, longitude),
                  (latitude, longitude + east), (latitude, longitude - east)]
        self._spend(len(around))
        return all(self.pool.map(lambda place: self.look_up(*place), around))

    def _ask(self, latitude, longitude):
        self._spend(1)
        first = self.look_up(latitude, longitude)
        if first is None:
            return False
        if self.edges.get((latitude, longitude)) is None:
            self.edges.put((latitude, longitude), self._sees_around(latitude, longitude))
        if not self.edges.get((latitude, longitude)):
            return False
        issued = datetime.strptime(first[1], TIME).replace(tzinfo=timezone.utc)
        if now() - issued > TOO_OLD:
            raise Unavailable
        self._spend(STEPS)
        later = list(self.pool.map(
            lambda i: self.look_up(latitude, longitude, time=(issued + STEP * i).strftime(TIME), dim_reference_time=first[1]),
            range(1, STEPS + 1),
        ))
        if None in later:
            raise Unavailable
        rates = [rate if rate >= FAINT else 0.0 for rate, _ in [first, *later]]
        hours = STEP / timedelta(hours=1)
        rain = [round((a + b) / 2 * hours, 3) for a, b in zip(rates, rates[1:])]
        return nowcast("ECCC", issued, issued, STEP, rain)

    def rain(self, latitude, longitude):
        if not (17 <= latitude <= 72 and -172 <= longitude <= -50):
            return None
        place = round(latitude, 2), round(longitude, 2)
        answer = self.answers.get(place)
        if answer is None:
            try:
                answer = self._ask(*place)
            except (OSError, KeyError, ValueError) as error:
                # the error could have the address in it, and that has the place in it
                log.warning("ECCC: %s", type(error).__name__)
                raise Unavailable from None
            self.answers.put(place, answer)
        return answer or None

"""Official weather warnings for one place, in the words of the weather service that issued them."""

import json
import logging
import re
import threading
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta

from agent import USER_AGENT
from eccc import Memory
from source import Unavailable, now

log = logging.getLogger("drizzle-radar")

REMEMBER = timedelta(minutes=5)
TOO_OLD = timedelta(minutes=30)

# Canada's limit is 86,400 requests a day, and the radar takes at most 40,000 of them.
MOST_CANADA_PER_DAY = 20_000


def fetch_json(url, nowhere=()):
    """nowhere is what the service answers when it doesn't cover the place."""
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=5) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        if error.code in nowhere:
            return None
        raise


def seconds(text):
    return int(datetime.fromisoformat(text.replace("Z", "+00:00")).timestamp()) if text else None


def paragraphs(*texts):
    return "\n\n".join(text.strip() for text in texts if text and text.strip())


def unwrapped(text):
    """The US breaks its lines at 70 characters."""
    return paragraphs(*(" ".join(part.split()) for part in (text or "").split("\n\n")))


def warning(by, level, title, text, issued, start, end):
    return {
        "by": by, "level": level, "title": title, "text": text,
        "issued": seconds(issued), "start": seconds(start or issued), "end": seconds(end),
    }


def _in_ring(x, y, ring):
    inside = False
    for (x1, y1, *_), (x2, y2, *_) in zip(ring, ring[1:] + ring[:1]):
        if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
            inside = not inside
    return inside


def in_area(latitude, longitude, area):
    """The first ring of a polygon is its outside, the others are holes."""
    polygons = [area["coordinates"]] if area["type"] == "Polygon" else area["coordinates"]
    return any(
        _in_ring(longitude, latitude, rings[0]) and not any(_in_ring(longitude, latitude, hole) for hole in rings[1:])
        for rings in polygons
    )


KNMI_LEVELS = {"yellow": 1, "orange": 2, "amber": 2, "red": 3}
KNMI_WORDS = {"road-ice": "icy roads"}


def from_knmi(snapshot, latitude, longitude):
    found = []
    for item in snapshot["warnings"]:
        if item["warning_type"] != "warning" or item["operational_status"] != "Actual":
            continue
        for part in item["parts"]:
            level = KNMI_LEVELS.get(part.get("color"))
            if level is None or part["status"] == "expired" or not in_area(latitude, longitude, part["area"]):
                continue
            words, guidance = item["texts"]["en"], part.get("guidance", {}).get("en", {})
            what = KNMI_WORDS.get(item["phenomenon"], item["phenomenon"].replace("-", " ").replace("_", " "))
            colour = "orange" if level == 2 else part["color"]
            found.append(warning(
                "KNMI", level, f"code {colour} for {what}",
                paragraphs(words["headline"], words["description"], words.get("detailed_description"),
                           guidance.get("impact"), guidance.get("instruction")),
                part["version_dt"], part["onset"], part["expires"],
            ))
    return found


class KnmiWarnings:
    """One file has every warning in the country, and a new one comes whenever something changes."""

    def __init__(self, knmi):
        self.knmi = knmi
        self.lock = threading.Lock()
        self.name = self.snapshot = self.checked = self.tried = None

    def _update(self):
        if self.tried and now() - self.tried < REMEMBER:
            return
        self.tried = now()
        try:
            name = self.knmi.latest_warnings()
            if name != self.name:
                self.snapshot = json.loads(self.knmi.warnings(name))
                self.name = name
            self.checked = now()
        except Exception as error:
            log.warning("KNMI's warnings: %s", type(error).__name__)

    def find(self, latitude, longitude):
        with self.lock:
            self._update()
        if self.checked is None or now() - self.checked > TOO_OLD:
            raise Unavailable
        return from_knmi(self.snapshot, latitude, longitude)


# DWD's lowest level is for ordinary wind and frost, and there's nearly always one.
DWD_LEVELS = {"moderate": 1, "severe": 2, "extreme": 3}


def from_dwd(reply):
    found = []
    for alert in (reply or {"alerts": []})["alerts"]:
        level = DWD_LEVELS.get(alert["severity"])
        if level is None or alert["category"] != "met":
            continue
        title = alert["headline_en"].removeprefix("Official ").lower()
        # some are only for the mountains
        height = re.search(r"Height range: > (\d+) m", alert["description_en"] or "")
        if height:
            title += f" above {height[1]} m"
        found.append(warning(
            "DWD", level, title, paragraphs(alert["description_en"], alert["instruction_en"]),
            alert["effective"], alert["onset"], alert["expires"],
        ))
    return found


def germany(latitude, longitude):
    return from_dwd(fetch_json(f"https://api.brightsky.dev/alerts?lat={latitude:.2f}&lon={longitude:.2f}", (400, 404)))


US_LEVELS = {"Moderate": 1, "Severe": 2, "Extreme": 3}


def from_nws(reply):
    found = []
    for alert in (reply or {"features": []})["features"]:
        alert = alert["properties"]
        level = US_LEVELS.get(alert["severity"])
        if level is None or alert["category"] != "Met" or alert["status"] != "Actual" or alert["messageType"] == "Cancel":
            continue
        found.append(warning(
            "NWS", level, alert["event"], paragraphs(unwrapped(alert["description"]), unwrapped(alert["instruction"])),
            alert["sent"], alert["onset"], alert["ends"] or alert["expires"],
        ))
    return found


def united_states(latitude, longitude):
    return from_nws(fetch_json(f"https://api.weather.gov/alerts/active?point={latitude:.2f},{longitude:.2f}", (400, 404)))


CANADA_LEVELS = {"yellow": 1, "orange": 2, "red": 3}


def from_canada(reply):
    found = []
    for alert in reply["features"]:
        alert = alert["properties"]
        if alert["alert_type"] == "statement" or alert["status_en"] == "ended":
            continue
        colour = alert["risk_colour_en"]
        found.append(warning(
            "Environment Canada", CANADA_LEVELS.get(colour, 1),
            f"{colour} {alert['alert_name_en']}" if colour else alert["alert_name_en"], alert["alert_text_en"].strip(),
            alert["publication_datetime"], alert["validity_datetime"],
            alert["event_end_datetime"] or alert["expiration_datetime"],
        ))
    return found


class Canada:
    def __init__(self, fetch=fetch_json):
        self.fetch = fetch
        self.lock = threading.Lock()
        self.day, self.asked = None, 0

    def __call__(self, latitude, longitude):
        with self.lock:
            if self.day != now().date():
                self.day, self.asked = now().date(), 0
            if self.asked >= MOST_CANADA_PER_DAY:
                raise Unavailable
            self.asked += 1
        query = urllib.parse.urlencode({
            "f": "json", "skipGeometry": "true", "limit": 50,
            "filter": f"INTERSECTS(geometry, POINT({longitude:.2f} {latitude:.2f}))",
        })
        return from_canada(self.fetch(f"https://api.weather.gc.ca/collections/weather-alerts/items?{query}"))


class Warnings:
    def __init__(self, knmi, germany=germany, united_states=united_states, canada=None):
        # south, north, west, east. They overlap at the borders, and each service knows which places are its own.
        self.services = [
            ((50.6, 53.8, 3.0, 7.4), KnmiWarnings(knmi).find),
            ((47.2, 55.1, 5.8, 15.1), germany),
            ((18.8, 49.5, -161, -66.8), united_states),
            ((51, 71.5, -170, -129), united_states),
            ((41.6, 71.5, -141.1, -52), canada or Canada()),
        ]
        self.pool = ThreadPoolExecutor(6)
        self.answers = Memory(REMEMBER)

    def at(self, latitude, longitude):
        place = round(latitude, 2), round(longitude, 2)
        found = self.answers.get(place)
        if found is None:
            services = [find for (south, north, west, east), find in self.services
                        if south <= latitude <= north and west <= longitude <= east]
            found = [one for some in self.pool.map(lambda find: self._ask(find, *place), services) for one in some]
            self.answers.put(place, found)
        return found

    def _ask(self, find, latitude, longitude):
        try:
            return find(latitude, longitude)
        except Unavailable:
            raise
        except Exception as error:
            # the error could have the address in it, and that has the place in it
            log.warning("Warnings: %s", type(error).__name__)
            raise Unavailable from None

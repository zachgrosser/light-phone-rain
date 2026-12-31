"""Lightning seen by satellite, and hail seen by KNMI's radar."""

import io
import logging
import math
import re
import time
import urllib.parse
import urllib.request
from datetime import datetime, timedelta

import h5py
import numpy as np
import pyproj
from PIL import Image

from agent import USER_AGENT
from source import now

log = logging.getLogger("drizzle-radar")

CHECK_SECONDS = 60
MAX_WAIT_SECONDS = 600

WMS = "https://view.eumetsat.int/geoserver/mtg_fd/li_afa/ows?"
MAP_TIME = timedelta(minutes=5)
MAPS = 4
LIGHTNING_TOO_OLD = timedelta(minutes=40)
LIGHTNING_KM = 40
SOUTH, NORTH, WEST, EAST = 34, 72, -25, 45
DEGREE = 25  # pixels

HAIL_TOO_OLD = timedelta(minutes=20)
HAIL_KM = 10
# KNMI's percentages stay low: real hail in Amsterdam on 31 December 2026 was 26%
HAIL_PERCENT = 20


class Watcher:
    """Keeps the newest maps ready, so nobody waits for them."""

    def run(self):
        wait = CHECK_SECONDS
        while True:
            try:
                self.update()
                wait = CHECK_SECONDS
            except Exception as error:
                wait = min(wait * 2, MAX_WAIT_SECONDS)
                log.warning("%s: %s, next try in %d s", type(self).__name__, type(error).__name__, wait)
            time.sleep(wait)


def fetch(query):
    request = urllib.request.Request(WMS + urllib.parse.urlencode(query), headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=15) as response:
        return response.read()


def newest_map(capabilities):
    found = re.search(rb'<Dimension name="time" default="([^"]+)"', capabilities)
    return datetime.fromisoformat(found[1].decode().replace("Z", "+00:00"))


def flashes(png):
    """Latitudes and longitudes of the pixels with lightning. The rest of the map is transparent."""
    rows, columns = np.nonzero(np.asarray(Image.open(io.BytesIO(png)).convert("RGBA"))[:, :, 3])
    return NORTH - (rows + 0.5) / DEGREE, WEST + (columns + 0.5) / DEGREE


def nearest_km(latitude, longitude, where):
    latitudes, longitudes = where
    if not len(latitudes):
        return math.inf
    east = (longitudes - longitude) * 111.3 * math.cos(math.radians(latitude))
    return float(np.hypot((latitudes - latitude) * 111.2, east).min())


class Lightning(Watcher):
    """EUMETSAT's map of the last flashes over Europe, a new one every 5 minutes."""

    def __init__(self, fetch=fetch):
        self.fetch = fetch
        self.maps = {}

    def update(self):
        newest = newest_map(self.fetch({"service": "WMS", "version": "1.3.0", "request": "GetCapabilities"}))
        wanted = [newest - MAP_TIME * i for i in range(MAPS)]
        self.maps = {at: where for at, where in self.maps.items() if at in wanted}
        for at in wanted:
            if at not in self.maps:
                where = flashes(self.fetch({
                    "service": "WMS", "version": "1.1.1", "request": "GetMap", "layers": "li_afa", "styles": "",
                    "srs": "EPSG:4326", "bbox": f"{WEST},{SOUTH},{EAST},{NORTH}",
                    "width": (EAST - WEST) * DEGREE, "height": (NORTH - SOUTH) * DEGREE,
                    "format": "image/png", "transparent": "true", "time": at.strftime("%Y-%m-%dT%H:%M:%S.000Z"),
                }))
                self.maps = {**self.maps, at: where}

    def near(self, latitude, longitude):
        if not (SOUTH <= latitude <= NORTH and WEST <= longitude <= EAST):
            return None
        for at, where in sorted(self.maps.items(), reverse=True):
            km = nearest_km(latitude, longitude, where)
            if km <= LIGHTNING_KM and now() - at < LIGHTNING_TOO_OLD:
                # a map is named after its first minute
                return {"km": round(km), "at": int((at + MAP_TIME).timestamp())}
        return None


def read_hail(data):
    """Percentages, and what turns a place into a row and a column."""
    with h5py.File(io.BytesIO(data), "r") as f:
        formula = f["image1/calibration"].attrs["calibration_formulas"].decode()
        if formula != "GEO = 0.393701 * PV + -0.393701":
            raise ValueError(f"Unexpected units in the hail file: {formula}")
        raw = f["image1/image_data"][:]
        projection = f["geographic/map_projection"].attrs["projection_proj4_params"].decode()
        top = float(f["geographic"].attrs["geo_row_offset"][0])
        left = float(f["geographic"].attrs["geo_column_offset"][0])
    percent = np.where(raw == 255, 0, np.maximum(raw * 0.393701 - 0.393701, 0))
    to_grid = pyproj.Transformer.from_crs("EPSG:4326", projection, always_xy=True)

    def cell(latitude, longitude):
        x, y = to_grid.transform(longitude, latitude)
        return -y - top, x - left

    return percent, cell


class Hail(Watcher):
    def __init__(self, knmi):
        self.knmi = knmi
        self.name = self.time = self.map = None

    def update(self):
        name = self.knmi.latest_hail()
        if name != self.name:
            self.map = read_hail(self.knmi.hail(name))
            self.time = datetime.strptime(name[-15:-3] + "+0000", "%Y%m%d%H%M%z")
            self.name = name

    def near(self, latitude, longitude):
        if not (50.6 <= latitude <= 53.8 and 3.0 <= longitude <= 7.4):
            return None
        if self.map is None or now() - self.time > HAIL_TOO_OLD:
            return None
        percent, cell = self.map
        row, column = cell(latitude, longitude)
        rows, columns = np.ogrid[:percent.shape[0], :percent.shape[1]]
        around = np.hypot(rows + 0.5 - row, columns + 0.5 - column) <= HAIL_KM
        most = round(float(percent[around].max())) if around.any() else 0
        return {"percent": most, "at": int(self.time.timestamp())} if most >= HAIL_PERCENT else None

"""Reads KNMI's radar files and looks up the rain for one place."""

import io
import math
from datetime import datetime, timedelta, timezone

import h5py
import numpy as np
import pyproj

STEP = timedelta(minutes=5)
OUT_OF_RANGE = 65535
MISSING = 65534

# Rain can travel about this far in the two hours the forecast covers. Closer to the edge of what
# the radar sees, it could arrive without warning.
MARGIN_KM = 100
RINGS = [(d * math.sin(t * math.pi / 16), d * math.cos(t * math.pi / 16))
         for d in range(10, MARGIN_KM + 1, 10) for t in range(32)]


def _valid_time(image):
    text = image.attrs["image_datetime_valid"].decode()
    return datetime.strptime(text, "%d-%b-%Y;%H:%M:%S.%f").replace(tzinfo=timezone.utc)


def read_range(data):
    """Where the radar can see. Only KNMI's file of measured rain marks this; the forecast says 0."""
    with h5py.File(io.BytesIO(data), "r") as f:
        return f["image1/image_data"][:] != OUT_OF_RANGE


class Forecast:
    def __init__(self, data, in_range):
        with h5py.File(io.BytesIO(data), "r") as f:
            count = sum(1 for name in f if name.startswith("image"))
            images = [f[f"image{i + 1}"] for i in range(count)]
            times = [_valid_time(image) for image in images]
            if times != [times[0] + STEP * i for i in range(count)]:
                raise ValueError("The radar file isn't in 5-minute steps")
            formula = images[0]["calibration"].attrs["calibration_formulas"].decode()
            if formula != "GEO=0.010000*PV+0.000000":
                raise ValueError(f"Unexpected units in the radar file: {formula}")
            self.steps = np.stack([image["image_data"][:] for image in images])
            geo = f["geographic"]
            projection = geo["map_projection"].attrs["projection_proj4_params"].decode()
            self.row_offset = float(geo.attrs["geo_row_offset"][0])
            self.column_offset = float(geo.attrs["geo_column_offset"][0])
        if self.steps.shape[1:] != in_range.shape:
            raise ValueError("The radar files have different grids")
        self.in_range = in_range
        # each step is the rain in the five minutes before its time
        self.start = times[0] - STEP
        self.issued = times[0]
        self.to_grid = pyproj.Transformer.from_crs("EPSG:4326", projection, always_xy=True)

    def _cell(self, latitude, longitude):
        x, y = self.to_grid.transform(longitude, latitude)
        if not (math.isfinite(x) and math.isfinite(y)):
            return None
        return math.floor(-y - self.row_offset), math.floor(x - self.column_offset)

    def _visible(self, row, column):
        rows, columns = self.in_range.shape
        return 0 <= row < rows and 0 <= column < columns and bool(self.in_range[row, column])

    def rain_at(self, latitude, longitude):
        """mm per 5 minutes, or None if the radar can't see far enough around the place."""
        cell = self._cell(latitude, longitude)
        if cell is None or not self._visible(*cell):
            return None
        row, column = cell
        if not all(self._visible(round(row + dy), round(column + dx)) for dy, dx in RINGS):
            return None
        # Drizzle only sends a rounded location, so use the square kilometres around it too
        around = self.steps[:, row - 1:row + 2, column - 1:column + 2]
        if (around >= MISSING).any():
            return None
        return [round(float(mm), 3) for mm in around.mean(axis=(1, 2)) / 100]

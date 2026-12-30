"""Reads the radar files of KNMI and DWD, and looks up the rain for one place."""

import io
import math
import tarfile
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
    """Rain on a map, as mm per step times scale. Every step ends at its own time, the first at issued."""

    def __init__(self, source, steps, in_range, issued, projection, scale, cell):
        self.source = source
        self.steps = steps
        self.in_range = in_range
        self.issued = issued
        self.start = issued - STEP
        self.scale = scale
        self.cell_at = cell
        self.to_grid = pyproj.Transformer.from_crs("EPSG:4326", projection, always_xy=True)

    def _cell(self, latitude, longitude):
        x, y = self.to_grid.transform(longitude, latitude)
        if not (math.isfinite(x) and math.isfinite(y)):
            return None
        row, column = self.cell_at(x, y)
        return math.floor(row), math.floor(column)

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
        # Rainmate only sends a rounded location, so use the square kilometers around it too
        around = self.steps[:, row - 1:row + 2, column - 1:column + 2]
        if (around >= MISSING).any():
            return None
        return [round(float(mm), 3) for mm in around.mean(axis=(1, 2)) / self.scale]


def read_knmi(data, in_range):
    with h5py.File(io.BytesIO(data), "r") as f:
        count = sum(1 for name in f if name.startswith("image"))
        images = [f[f"image{i + 1}"] for i in range(count)]
        times = [_valid_time(image) for image in images]
        if times != [times[0] + STEP * i for i in range(count)]:
            raise ValueError("The radar file isn't in 5-minute steps")
        formula = images[0]["calibration"].attrs["calibration_formulas"].decode()
        if formula != "GEO=0.010000*PV+0.000000":
            raise ValueError(f"Unexpected units in the radar file: {formula}")
        steps = np.stack([image["image_data"][:] for image in images])
        geo = f["geographic"]
        projection = geo["map_projection"].attrs["projection_proj4_params"].decode()
        top = float(geo.attrs["geo_row_offset"][0])
        left = float(geo.attrs["geo_column_offset"][0])
    if steps.shape[1:] != in_range.shape:
        raise ValueError("The radar files have different grids")
    return Forecast("KNMI", steps, in_range, times[0], projection, 100, lambda x, y: (-y - top, x - left))


def _dwd_time(what, name):
    text = what.attrs[f"{name}date"].decode() + what.attrs[f"{name}time"].decode()
    return datetime.strptime(text, "%Y%m%d%H%M%S").replace(tzinfo=timezone.utc)


def read_dwd(data):
    """A tar with one ODIM HDF5 file for every 5 minutes. The first is measured, the rest is the forecast."""
    steps, times = None, []
    with tarfile.open(fileobj=io.BytesIO(data)) as tar:
        members = sorted((m for m in tar if m.isfile()), key=lambda m: m.name)
        for i, member in enumerate(members):
            with h5py.File(io.BytesIO(tar.extractfile(member).read()), "r") as f:
                what, where = f["dataset1/data1/what"].attrs, f["where"].attrs
                if what["quantity"] != b"ACRR" or not math.isclose(what["gain"], 0.001, rel_tol=1e-3):
                    raise ValueError("Unexpected units in the radar file")
                start, end = _dwd_time(f["dataset1/what"], "start"), _dwd_time(f["dataset1/what"], "end")
                if end - start != STEP:
                    raise ValueError("The radar file isn't in 5-minute steps")
                times.append(end)
                raw = f["dataset1/data1/data"][:]
                nothing = raw == what["nodata"]
                if steps is None:
                    steps = np.empty((len(members), *raw.shape), dtype=np.uint16)
                    projection = where["projdef"].decode()
                    corner = (where["UL_lon"], where["UL_lat"])
                    size = (where["xscale"], where["yscale"])
                # 0 is "nothing seen", and 1 is 0 mm
                wet = np.where(raw > 0, raw - 1, 0)
                steps[i] = np.where(nothing, MISSING, np.minimum(wet, MISSING - 1))
    if not times or times != [times[0] + STEP * i for i in range(len(times))]:
        raise ValueError("The radar file isn't in 5-minute steps")
    left, top = pyproj.Transformer.from_crs("EPSG:4326", projection, always_xy=True).transform(*corner)
    return Forecast(
        "DWD", steps, steps[0] != MISSING, times[0], projection, 1000,
        lambda x, y: ((top - y) / size[1], (x - left) / size[0]),
    )

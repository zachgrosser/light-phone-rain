import io
import unittest
import urllib.error
from datetime import datetime, timedelta, timezone

import h5py
import numpy as np

import server
from radar import OUT_OF_RANGE, Forecast, read_range

PROJECTION = b"+proj=stere +lat_0=90 +lon_0=0 +lat_ts=60 +a=6378137 +b=6356752 +x_0=0 +y_0=0 +units=km"
AMSTERDAM = (398, 347)


def radar_file(steps, start, formula=b"GEO=0.010000*PV+0.000000"):
    buffer = io.BytesIO()
    with h5py.File(buffer, "w") as f:
        geo = f.create_group("geographic")
        geo.attrs["geo_row_offset"] = [3650.0]
        geo.attrs["geo_column_offset"] = [0.0]
        geo.create_group("map_projection").attrs["projection_proj4_params"] = np.bytes_(PROJECTION)
        for i, step in enumerate(steps):
            image = f.create_group(f"image{i + 1}")
            valid = start + timedelta(minutes=5 * i)
            image.attrs["image_datetime_valid"] = np.bytes_(valid.strftime("%d-%b-%Y;%H:%M:%S.000").upper())
            image.create_group("calibration").attrs["calibration_formulas"] = np.bytes_(formula)
            image.create_dataset("image_data", data=step, compression="gzip")
    return buffer.getvalue()


def grid(value=0):
    return np.full((765, 700), value, dtype=np.uint16)


class FakeKnmi:
    def __init__(self, issued, steps, measured=None):
        self.name = "RAD_NL25_RAC_FM_1.h5"
        self.issued, self.steps = issued, steps
        self.measured = grid() if measured is None else measured
        self.fail_measured = False

    def latest_forecast(self):
        return self.name

    def forecast(self, name):
        return radar_file(self.steps, self.issued)

    def measured_for(self, name):
        if self.fail_measured:
            raise urllib.error.URLError("offline")
        return radar_file([self.measured], self.issued)


class ServerTest(unittest.TestCase):
    def setUp(self):
        self.issued = server.now().replace(second=0, microsecond=0)
        self.steps = [grid() for _ in range(25)]
        row, column = AMSTERDAM
        # image11 is the five minutes that end 50 minutes after the first
        self.steps[10][row - 1:row + 2, column - 1:column + 2] = 30

    def radar(self, **kwargs):
        radar = server.Radar(FakeKnmi(self.issued, self.steps, **kwargs))
        self.assertTrue(radar.update())
        return radar

    def test_rain_at_amsterdam(self):
        status, body = server.answer(self.radar(), "/v1/nowcast?lat=52.37&lon=4.90")
        self.assertEqual(200, status)
        self.assertEqual(25, len(body["mm"]))
        self.assertEqual([0.3], [mm for mm in body["mm"] if mm])
        self.assertEqual(0.3, body["mm"][10])
        self.assertEqual(int(self.issued.timestamp()) - 300, body["start"])

    def test_row_order_is_north_to_south(self):
        forecast = self.radar().forecast
        self.assertLess(forecast._cell(53.2, 6.5)[0], forecast._cell(50.8, 5.7)[0])

    def test_places_the_radar_cannot_see(self):
        radar = self.radar()
        for place in ("lat=51.51&lon=-0.13", "lat=1.29&lon=103.85", "lat=-90&lon=0"):
            self.assertEqual(404, server.answer(radar, f"/v1/nowcast?{place}")[0])

    def test_places_close_to_the_edge_of_range(self):
        measured = grid()
        row, column = AMSTERDAM
        measured[:, column + 90:] = OUT_OF_RANGE
        radar = self.radar(measured=measured)
        self.assertEqual(404, server.answer(radar, "/v1/nowcast?lat=52.37&lon=4.90")[0])

    def test_bad_requests(self):
        radar = self.radar()
        for query in ("", "?lat=52", "?lat=x&lon=4", "?lat=nan&lon=4", "?lat=91&lon=4"):
            self.assertEqual(400, server.answer(radar, "/v1/nowcast" + query)[0])
        self.assertEqual(404, server.answer(radar, "/")[0])

    def test_old_radar_is_not_used(self):
        self.issued -= timedelta(minutes=25)
        radar = self.radar()
        self.assertEqual(503, server.answer(radar, "/v1/nowcast?lat=52.37&lon=4.90")[0])
        self.assertEqual(503, server.answer(radar, "/health")[0])

    def test_before_the_first_download(self):
        radar = server.Radar(None)
        self.assertEqual(503, server.answer(radar, "/v1/nowcast?lat=52.37&lon=4.90")[0])
        self.assertEqual((503, {"ok": False, "issued": None}), server.answer(radar, "/health"))

    def test_the_same_file_is_not_loaded_twice(self):
        self.assertFalse(self.radar().update())

    def test_a_missing_measured_file_keeps_the_last_range(self):
        radar = self.radar()
        radar.knmi.name, radar.knmi.fail_measured = "RAD_NL25_RAC_FM_2.h5", True
        self.assertTrue(radar.update())
        radar = server.Radar(radar.knmi)
        self.assertRaises(urllib.error.URLError, radar.update)

    def test_changed_units_are_refused(self):
        data = radar_file(self.steps, self.issued, formula=b"GEO=0.1*PV")
        self.assertRaises(ValueError, Forecast, data, read_range(radar_file([grid()], self.issued)))


if __name__ == "__main__":
    unittest.main()

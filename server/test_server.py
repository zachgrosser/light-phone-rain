import io
import tarfile
import threading
import unittest
import unittest.mock
import urllib.error
from datetime import datetime, timedelta, timezone

import h5py
import numpy as np

import eccc
import server
from dwd import Germany
from radar import OUT_OF_RANGE, read_dwd, read_knmi, read_range
from source import Unavailable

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
        radar = server.Netherlands(FakeKnmi(self.issued, self.steps, **kwargs), threading.Lock())
        self.assertTrue(radar.update())
        return radar

    def test_rain_at_amsterdam(self):
        status, body = server.answer([self.radar()], "/v1/nowcast?lat=52.37&lon=4.90")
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
            self.assertEqual(404, server.answer([radar], f"/v1/nowcast?{place}")[0])

    def test_places_close_to_the_edge_of_range(self):
        measured = grid()
        row, column = AMSTERDAM
        measured[:, column + 90:] = OUT_OF_RANGE
        radar = self.radar(measured=measured)
        self.assertEqual(404, server.answer([radar], "/v1/nowcast?lat=52.37&lon=4.90")[0])

    def test_bad_requests(self):
        radar = self.radar()
        for query in ("", "?lat=52", "?lat=x&lon=4", "?lat=nan&lon=4", "?lat=91&lon=4"):
            self.assertEqual(400, server.answer([radar], "/v1/nowcast" + query)[0])
        self.assertEqual(404, server.answer([radar], "/")[0])

    def test_old_radar_is_not_used(self):
        self.issued -= timedelta(minutes=25)
        radar = self.radar()
        self.assertEqual(503, server.answer([radar], "/v1/nowcast?lat=52.37&lon=4.90")[0])
        self.assertEqual(503, server.answer([radar], "/health")[0])

    def test_before_the_first_download(self):
        radar = server.Netherlands(None, threading.Lock())
        self.assertEqual(503, server.answer([radar], "/v1/nowcast?lat=52.37&lon=4.90")[0])
        self.assertEqual((503, {"ok": False, "issued": None}), server.answer([radar], "/health"))

    def test_the_same_file_is_not_loaded_twice(self):
        self.assertFalse(self.radar().update())

    def test_a_missing_measured_file_keeps_the_last_range(self):
        radar = self.radar()
        radar.knmi.name, radar.knmi.fail_measured = "RAD_NL25_RAC_FM_2.h5", True
        self.assertTrue(radar.update())
        radar = server.Netherlands(radar.knmi, threading.Lock())
        self.assertRaises(urllib.error.URLError, radar.update)

    def test_changed_units_are_refused(self):
        data = radar_file(self.steps, self.issued, formula=b"GEO=0.1*PV")
        self.assertRaises(ValueError, read_knmi, data, read_range(radar_file([grid()], self.issued)))


DWD_PROJECTION = b"+proj=stere +lat_ts=60 +lat_0=90 +lon_0=10 +x_0=543196.835217764 +y_0=3622588.8619310022 +units=m +a=6378137 +b=6356752.3142451802 +no_defs"
BERLIN = (416, 783)


def dwd_file(issued, rain=0, gain=0.001, seen=True):
    """rain is in thousandths of a mm, in Berlin only and in every step."""
    buffer = io.BytesIO()
    with tarfile.open(fileobj=buffer, mode="w") as tar:
        for i in range(25):
            data = np.full((1200, 1100), 1 if i % 2 else 0, dtype=np.uint32)
            data[:, 1050:] = 4294967295
            if not seen:
                data[:, BERLIN[1] + 50:] = 4294967295
            row, column = BERLIN
            data[row - 1:row + 2, column - 1:column + 2] = rain + 1
            end = issued + timedelta(minutes=5 * i)
            one = io.BytesIO()
            with h5py.File(one, "w") as f:
                f.create_dataset("dataset1/data1/data", data=data, compression="gzip")
                f.create_group("dataset1/data1/what").attrs.update({"gain": gain, "nodata": 4294967295.0, "quantity": np.bytes_(b"ACRR")})
                start = end - timedelta(minutes=5)
                f.create_group("dataset1/what").attrs.update({
                    "startdate": np.bytes_(start.strftime("%Y%m%d")), "starttime": np.bytes_(start.strftime("%H%M%S")),
                    "enddate": np.bytes_(end.strftime("%Y%m%d")), "endtime": np.bytes_(end.strftime("%H%M%S")),
                })
                f.create_group("where").attrs.update({
                    "projdef": np.bytes_(DWD_PROJECTION), "xscale": 1000.0, "yscale": 1000.0,
                    "UL_lon": 1.463301510256666, "UL_lat": 55.862087108249824,
                })
            info = tarfile.TarInfo(f"composite_rv_{i * 5:03d}-hd5")
            info.size = len(one.getvalue())
            tar.addfile(info, io.BytesIO(one.getvalue()))
    return buffer.getvalue()


class GermanyTest(unittest.TestCase):
    def setUp(self):
        self.issued = server.now().replace(second=0, microsecond=0)
        self.downloads = 0

    def germany(self, **kwargs):
        def download():
            self.downloads += 1
            return dwd_file(self.issued, **kwargs)
        germany = Germany(threading.Lock(), download)
        self.assertTrue(germany.update())
        return germany

    def test_rain_in_berlin(self):
        status, body = server.answer([self.germany(rain=250)], "/v1/nowcast?lat=52.52&lon=13.40")
        self.assertEqual(200, status)
        self.assertEqual("DWD", body["source"])
        self.assertEqual([0.25] * 25, body["mm"])
        self.assertEqual(int(self.issued.timestamp()) - 300, body["start"])

    def test_dry_is_not_the_same_as_out_of_sight(self):
        self.assertEqual({0.0}, set(self.germany().rain(48.14, 11.58)["mm"]))
        self.assertIsNone(self.germany(seen=False).rain(52.52, 13.4))

    def test_the_first_question_starts_the_download(self):
        germany = Germany(threading.Lock(), lambda: dwd_file(self.issued))
        self.assertIsNone(germany.rain(40.71, -74.01))
        self.assertFalse(germany.wanted.is_set())
        self.assertEqual(503, server.answer([germany], "/v1/nowcast?lat=52.52&lon=13.40")[0])
        self.assertTrue(germany.wanted.is_set())

    def test_one_download_is_enough_for_everyone(self):
        germany = self.germany()
        self.assertTrue(germany.update())
        self.assertEqual(1, self.downloads)

    def test_when_the_download_fails(self):
        def fail():
            raise urllib.error.URLError("offline")
        germany = Germany(threading.Lock(), fail)
        self.assertFalse(germany.update())
        self.assertRaises(Unavailable, germany.rain, 52.52, 13.4)

    def test_changed_units_are_refused(self):
        self.assertRaises(ValueError, read_dwd, dwd_file(self.issued, gain=0.01))

    def test_germany_helps_when_knmi_is_out(self):
        knmi = server.Netherlands(None, threading.Lock())
        status, body = server.answer([knmi, self.germany()], "/v1/nowcast?lat=52.22&lon=6.89")
        self.assertEqual((200, "DWD"), (status, body["source"]))


class NorthAmericaTest(unittest.TestCase):
    def setUp(self):
        self.issued = server.now().replace(second=0, microsecond=0) - timedelta(minutes=10)
        self.rates = [0.0] * 7
        self.requests = []
        self.blind = lambda latitude, longitude: False

    def look_up(self, latitude, longitude, time=None, dim_reference_time=None):
        self.requests.append((latitude, longitude))
        if self.blind(latitude, longitude):
            return None
        issued = self.issued.strftime(eccc.TIME)
        at = datetime.strptime(time or issued, eccc.TIME).replace(tzinfo=timezone.utc)
        return self.rates[round((at - self.issued) / eccc.STEP)], issued

    def test_rain_in_new_york(self):
        self.rates = [0.04, 0.0, 6.0, 6.0, 0.0, 0.0, 0.0]
        status, body = server.answer([eccc.NorthAmerica(self.look_up)], "/v1/nowcast?lat=40.71&lon=-74.01")
        self.assertEqual((200, "ECCC", 720), (status, body["source"], body["stepSeconds"]))
        self.assertEqual([0.0, 0.6, 1.2, 0.6, 0.0, 0.0], body["mm"])
        self.assertEqual(int(self.issued.timestamp()), body["start"])

    def test_what_canada_sends(self):
        def reply(text):
            return unittest.mock.patch("urllib.request.urlopen", return_value=io.BytesIO(text))
        with reply(b'{"features": [{"properties": {"value": 0.6, "dim_reference_time": "2026-12-30T09:18:00Z"}}]}'):
            self.assertEqual((0.6, "2026-12-30T09:18:00Z"), eccc.look_up(40.71, -74.01))
        for nothing in b"{}", b'{"features": []}':
            with reply(nothing):
                self.assertIsNone(eccc.look_up(19.43, -99.13))

    def test_a_broken_source_does_not_stop_the_others(self):
        def broken(*args, **when):
            raise RuntimeError
        self.assertEqual(503, server.answer([eccc.NorthAmerica(broken)], "/v1/nowcast?lat=40.71&lon=-74.01")[0])

    def test_answers_are_remembered(self):
        america = eccc.NorthAmerica(self.look_up)
        america.rain(40.71, -74.01)
        asked = len(self.requests)
        america.rain(40.712, -74.009)
        self.assertEqual(asked, len(self.requests))

    def test_where_the_radar_cannot_see(self):
        self.blind = lambda latitude, longitude: True
        self.assertIsNone(eccc.NorthAmerica(self.look_up).rain(38.0, -60.0))
        self.blind = lambda latitude, longitude: latitude > 41
        self.assertIsNone(eccc.NorthAmerica(self.look_up).rain(40.71, -74.01))

    def test_stops_before_their_limit(self):
        america = eccc.NorthAmerica(self.look_up)
        america.day, america.asked = server.now().date(), eccc.MOST_PER_DAY - 3
        self.assertRaises(Unavailable, america.rain, 40.71, -74.01)
        self.assertLessEqual(america.asked, eccc.MOST_PER_DAY)

    def test_nobody_elsewhere_is_looked_up(self):
        self.assertIsNone(eccc.NorthAmerica(self.look_up).rain(52.37, 4.9))
        self.assertEqual([], self.requests)

    def test_old_forecasts_are_not_used(self):
        self.issued -= timedelta(minutes=30)
        self.assertRaises(Unavailable, eccc.NorthAmerica(self.look_up).rain, 40.71, -74.01)


if __name__ == "__main__":
    unittest.main()

import io
import json
import tarfile
import threading
import unittest
import unittest.mock
import urllib.error
from datetime import datetime, timedelta, timezone

import h5py
import numpy as np
from PIL import Image

import alerts
import eccc
import server
import storm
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


SQUARE = [[4.0, 52.0], [5.0, 52.0], [5.0, 53.0], [4.0, 53.0], [4.0, 52.0]]
HOLE = [[4.4, 52.4], [4.6, 52.4], [4.6, 52.6], [4.4, 52.6], [4.4, 52.4]]


def knmi_snapshot(color="yellow", status="active", area=None, phenomenon="wind"):
    return {"warnings": [{
        "phenomenon": phenomenon, "warning_type": "warning", "operational_status": "Actual",
        "texts": {"en": {"headline": "Strong gusts.", "description": "Until midnight.", "detailed_description": "Around 90 km/h."}},
        "parts": [{
            "color": color, "status": status, "area": area or {"type": "Polygon", "coordinates": [SQUARE]},
            "guidance": {"en": {"impact": "Falling branches.", "instruction": "Avoid woods."}},
            "version_dt": "2026-12-26T13:11:00Z", "onset": "2026-12-26T20:00:00Z", "expires": "2026-12-26T23:00:00Z",
        }],
    }]}


class FakeWarnings:
    def __init__(self, snapshot):
        self.snapshot = snapshot
        self.asked = 0

    def latest_warnings(self):
        self.asked += 1
        if self.snapshot is None:
            raise urllib.error.URLError("offline")
        return "public_warnings_1.json"

    def warnings(self, name):
        return json.dumps(self.snapshot).encode()


class WarningsTest(unittest.TestCase):
    def ask(self, warnings, place):
        return server.answer([], f"/v1/warnings?lat={place[0]}&lon={place[1]}", warnings)

    def test_a_dutch_warning(self):
        status, body = self.ask(alerts.Warnings(FakeWarnings(knmi_snapshot())), (52.37, 4.9))
        self.assertEqual(200, status)
        [one] = body["warnings"]
        self.assertEqual(("KNMI", 1, "code yellow for wind"), (one["by"], one["level"], one["title"]))
        self.assertEqual(3 * 3600, one["end"] - one["start"])
        self.assertTrue(one["text"].startswith("Strong gusts.\n\nUntil midnight."))

    def test_only_inside_the_area(self):
        self.assertEqual([], alerts.from_knmi(knmi_snapshot(), 51.92, 4.48))
        with_hole = {"type": "MultiPolygon", "coordinates": [[SQUARE, HOLE]]}
        self.assertEqual([], alerts.from_knmi(knmi_snapshot(area=with_hole), 52.5, 4.5))
        self.assertEqual(1, len(alerts.from_knmi(knmi_snapshot(area=with_hole), 52.2, 4.5)))

    def test_amber_is_orange_and_road_ice_is_icy_roads(self):
        [one] = alerts.from_knmi(knmi_snapshot(color="amber", phenomenon="road-ice"), 52.37, 4.9)
        self.assertEqual((2, "code orange for icy roads"), (one["level"], one["title"]))

    def test_what_is_over_is_left_out(self):
        self.assertEqual([], alerts.from_knmi(knmi_snapshot(status="expired"), 52.37, 4.9))

    def test_unknown_is_not_the_same_as_no_warnings(self):
        self.assertEqual(503, self.ask(alerts.Warnings(FakeWarnings(None)), (52.37, 4.9))[0])
        self.assertEqual((200, {"warnings": []}), self.ask(alerts.Warnings(FakeWarnings({"warnings": []})), (52.37, 4.9)))

    def test_knmi_is_asked_once_in_five_minutes(self):
        knmi = FakeWarnings(knmi_snapshot())
        warnings = alerts.Warnings(knmi)
        for place in (52.37, 4.9), (52.1, 4.3), (51.9, 4.5):
            self.ask(warnings, place)
        self.assertEqual(1, knmi.asked)

    def test_germany(self):
        alert = {
            "severity": "severe", "category": "met", "headline_en": "Official SEVERE WEATHER WARNING of VIOLENT STORM GUSTS",
            "description_en": "Level 3 of 4.", "instruction_en": None, "effective": "2026-12-29T16:57:00+00:00",
            "onset": "2026-12-29T23:00:00+00:00", "expires": None,
        }
        [one] = alerts.from_dwd({"alerts": [alert, {**alert, "severity": "minor"}]})
        self.assertEqual(("severe weather warning of violent storm gusts", "Level 3 of 4.", None), (one["title"], one["text"], one["end"]))
        self.assertEqual([], alerts.from_dwd(None))
        [high] = alerts.from_dwd({"alerts": [{**alert, "description_en": "Height range: > 1000 m; Max. gusts: 100 km/h"}]})
        self.assertTrue(high["title"].endswith("gusts above 1000 m"))

    def test_the_united_states(self):
        alert = {
            "severity": "Severe", "category": "Met", "status": "Actual", "messageType": "Alert", "event": "High Wind Warning",
            "description": "* WHAT...Gusts up\nto 60 mph.\n\n* WHERE...Here.", "instruction": None, "sent": "2026-12-29T13:27:00-08:00",
            "onset": "2026-12-30T07:00:00-08:00", "ends": None, "expires": "2026-12-30T13:00:00-08:00",
        }
        found = alerts.from_nws({"features": [{"properties": alert}, {"properties": {**alert, "category": "Safety"}}]})
        self.assertEqual(["* WHAT...Gusts up to 60 mph.\n\n* WHERE...Here."], [one["text"] for one in found])

    def test_canada(self):
        alert = {
            "alert_type": "warning", "status_en": "issued", "risk_colour_en": "orange", "alert_name_en": "winter storm warning",
            "alert_text_en": "Snow.", "publication_datetime": "2026-12-29T19:38:35.814Z",
            "validity_datetime": "2026-12-30T02:00:00.000Z", "event_end_datetime": None, "expiration_datetime": "2026-12-30T11:38:35.814Z",
        }
        canada = alerts.Canada(lambda url: {"features": [{"properties": alert}, {"properties": {**alert, "status_en": "ended"}}]})
        [one] = canada(43.65, -79.38)
        self.assertEqual((2, "orange winter storm warning"), (one["level"], one["title"]))
        canada.asked = alerts.MOST_CANADA_PER_DAY
        self.assertRaises(Unavailable, canada, 43.65, -79.38)


CAPABILITIES = '<Layer><Dimension name="time" default="{}" units="ISO8601">'


def lightning_map(*places):
    pixels = np.zeros((950, 1750, 4), dtype=np.uint8)
    for latitude, longitude in places:
        pixels[int((72 - latitude) * 25), int((longitude + 25) * 25)] = (255, 200, 0, 255)
    buffer = io.BytesIO()
    Image.fromarray(pixels).save(buffer, "PNG")
    return buffer.getvalue()


class FakeSky:
    """maps has the places with lightning, the newest first."""

    def __init__(self, *maps, age=timedelta(minutes=8)):
        self.newest = (datetime.now(timezone.utc) - age).replace(microsecond=0)
        self.maps = maps
        self.asked = 0

    def __call__(self, query):
        self.asked += 1
        if query["request"] == "GetCapabilities":
            return CAPABILITIES.format(self.newest.strftime("%Y-%m-%dT%H:%M:%SZ")).encode()
        time = datetime.strptime(query["time"], "%Y-%m-%dT%H:%M:%S.000Z").replace(tzinfo=timezone.utc)
        i = (self.newest - time) // timedelta(minutes=5)
        return lightning_map(*(self.maps[i] if i < len(self.maps) else ()))


class FakeHail:
    def __init__(self, percent, age=timedelta(minutes=4)):
        self.time = datetime.now(timezone.utc) - age
        self.data = np.zeros((765, 700), dtype=np.uint8)
        self.data[AMSTERDAM[0] + 6, AMSTERDAM[1]] = round((percent + 0.393701) / 0.393701)

    def latest_hail(self):
        return f"RAD_NL25_HAW_NA_{self.time:%Y%m%d%H%M}.h5"

    def hail(self, name):
        data = radar_file([self.data], self.time, b"GEO = 0.393701 * PV + -0.393701")
        return data


def watching(watcher):
    try:
        watcher.update()
    except OSError:
        pass
    return watcher


class StormTest(unittest.TestCase):
    def test_lightning_says_how_far_and_when(self):
        sky = FakeSky([(52.37, 5.2), (48.8, 2.3)])
        found = watching(storm.Lightning(sky)).near(52.37, 4.9)
        self.assertAlmostEqual(20, found["km"], delta=2)
        self.assertEqual(int((sky.newest + timedelta(minutes=5)).timestamp()), found["at"])

    def test_an_earlier_map_counts_too(self):
        sky = FakeSky([], [(52.4, 4.9)])
        self.assertEqual(int(sky.newest.timestamp()), watching(storm.Lightning(sky)).near(52.37, 4.9)["at"])

    def test_no_lightning_when_far_away_or_long_ago(self):
        self.assertIsNone(watching(storm.Lightning(FakeSky([(53.3, 6.5)]))).near(52.37, 4.9))
        self.assertIsNone(watching(storm.Lightning(FakeSky([(52.4, 4.9)], age=timedelta(hours=1)))).near(52.37, 4.9))
        self.assertIsNone(watching(storm.Lightning(FakeSky([(40.7, -24.9)]))).near(40.7, -74))

    def test_only_new_maps_are_downloaded(self):
        sky = FakeSky([(52.4, 4.9)])
        lightning = storm.Lightning(sky)
        lightning.update()
        self.assertEqual(1 + storm.MAPS, sky.asked)
        lightning.update()
        self.assertEqual(2 + storm.MAPS, sky.asked)
        sky.newest += timedelta(minutes=5)
        lightning.update()
        self.assertEqual((4 + storm.MAPS, storm.MAPS), (sky.asked, len(lightning.maps)))

    def test_hail(self):
        self.assertEqual(26, watching(storm.Hail(FakeHail(26))).near(52.37, 4.9)["percent"])
        self.assertIsNone(watching(storm.Hail(FakeHail(12))).near(52.37, 4.9))
        self.assertIsNone(watching(storm.Hail(FakeHail(26))).near(52.1, 4.9))
        self.assertIsNone(watching(storm.Hail(FakeHail(26, age=timedelta(minutes=30)))).near(52.37, 4.9))
        self.assertIsNone(watching(storm.Hail(FakeHail(26))).near(52.52, 13.4))

    def test_the_answer_works_without_one_of_them(self):
        def broken(query):
            raise OSError
        path = "/v1/warnings?lat=52.37&lon=4.9"
        ask = lambda warnings, sky: server.answer([], path, alerts.Warnings(FakeWarnings(warnings)), {"lightning": watching(storm.Lightning(sky))})
        nothing = {"warnings": []}
        self.assertEqual((200, nothing), ask(nothing, broken))
        self.assertEqual((200, nothing), ask(nothing, FakeSky()))
        status, body = ask(None, FakeSky([(52.4, 4.9)]))
        self.assertEqual((200, ["lightning"]), (status, list(body)))
        self.assertEqual(503, ask(None, broken)[0])


if __name__ == "__main__":
    unittest.main()

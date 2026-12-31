"""Downloads radar files from the KNMI Data Platform."""

import json
import urllib.parse
import urllib.request

from agent import USER_AGENT

API = "https://api.dataplatform.knmi.nl/open-data/v1/datasets"
FORECAST = "radar_forecast/versions/2.0"
MEASURED = "nl_rdr_data_rtcor_5m/versions/1.0"
HAIL = "radar_hail_warning_5min/versions/1.0"
WARNINGS = "KNMI-public-weather-warnings/versions/1.0"


class Knmi:
    def __init__(self, key):
        self.key = key

    def _json(self, url):
        request = urllib.request.Request(url, headers={"Authorization": self.key, "User-Agent": USER_AGENT})
        with urllib.request.urlopen(request, timeout=30) as response:
            return json.load(response)

    def _latest(self, dataset):
        query = "orderBy=created&sorting=desc&maxKeys=1"
        return self._json(f"{API}/{dataset}/files?{query}")["files"][0]["filename"]

    def latest_forecast(self):
        return self._latest(FORECAST)

    def _download(self, dataset, name):
        url = self._json(f"{API}/{dataset}/files/{urllib.parse.quote(name)}/url")["temporaryDownloadUrl"]
        # this address is already signed, so the key stays out of it
        with urllib.request.urlopen(url, timeout=60) as response:
            return response.read()

    def forecast(self, name):
        return self._download(FORECAST, name)

    def latest_hail(self):
        return self._latest(HAIL)

    def hail(self, name):
        return self._download(HAIL, name)

    def latest_warnings(self):
        # the same warnings also come as XML, one file each
        files = self._json(f"{API}/{WARNINGS}/files?orderBy=created&sorting=desc&maxKeys=100")["files"]
        return next(file["filename"] for file in files if file["filename"].endswith(".json"))

    def warnings(self, name):
        return self._download(WARNINGS, name)

    def measured_for(self, forecast_name):
        return self._download(MEASURED, forecast_name.replace("RAC_FM", "RAC_RT"))

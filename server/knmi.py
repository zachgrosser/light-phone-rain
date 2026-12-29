"""Downloads radar files from the KNMI Data Platform."""

import json
import urllib.parse
import urllib.request

API = "https://api.dataplatform.knmi.nl/open-data/v1/datasets"
FORECAST = "radar_forecast/versions/2.0"
MEASURED = "nl_rdr_data_rtcor_5m/versions/1.0"
USER_AGENT = "DrizzleRadar/1.0 (https://github.com/zachgrosser/light-phone-rain)"


class Knmi:
    def __init__(self, key):
        self.key = key

    def _json(self, url):
        request = urllib.request.Request(url, headers={"Authorization": self.key, "User-Agent": USER_AGENT})
        with urllib.request.urlopen(request, timeout=30) as response:
            return json.load(response)

    def latest_forecast(self):
        query = "orderBy=created&sorting=desc&maxKeys=1"
        return self._json(f"{API}/{FORECAST}/files?{query}")["files"][0]["filename"]

    def _download(self, dataset, name):
        url = self._json(f"{API}/{dataset}/files/{urllib.parse.quote(name)}/url")["temporaryDownloadUrl"]
        # this address is already signed, so the key stays out of it
        with urllib.request.urlopen(url, timeout=60) as response:
            return response.read()

    def forecast(self, name):
        return self._download(FORECAST, name)

    def measured_for(self, forecast_name):
        return self._download(MEASURED, forecast_name.replace("RAC_FM", "RAC_RT"))

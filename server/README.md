# Rainmate's radar server

A small server that tells Rainmate how much rain is coming at one place in the next hour or two, from weather services' radar. It runs on a Raspberry Pi. Rainmate used to be called Drizzle, and the services on the Pi still are.

The phone can't do this itself. KNMI doesn't allow API keys inside apps, and KNMI and DWD only have files for the whole country.

## Where the radar comes from

| Where | From | How |
| --- | --- | --- |
| The Netherlands and most of Belgium | KNMI's [`radar_forecast` 2.0](https://dataplatform.knmi.nl/dataset/radar-forecast-2-0) (CC BY 4.0) | Downloaded every 5 minutes |
| Germany | DWD's [RV composite](https://opendata.dwd.de/weather/radar/composite/rv/) (CC BY 4.0) | Downloaded about every 10 minutes, but only while somebody there is asking. A file is 6 MB. |
| The United States and Canada | [Radar extrapolation](https://eccc-msc.github.io/open-data/en/msc-data/obs_radar/readme_radar_geomet/) by Environment and Climate Change Canada ([license](https://eccc-msc.github.io/open-data/en/licence/)) | One place at a time |

The first one that sees the place answers. So DWD also fills in for KNMI in the east of the Netherlands.

- **KNMI:** a second file, `nl_rdr_data_rtcor_5m` 1.0, has the rain just measured. Only that one marks where the radar can't see; the forecast says "no rain" there.
- **DWD:** nobody waits for the download, because it can take minutes. Until the first one is in, the answer is 503 and the phone uses Open-Meteo.
- **Canada:** [their rules](https://eccc-msc.github.io/open-data/en/usage-policy/) don't allow downloading the whole map, and ask to be contacted above 86,400 requests a day. One answer takes 7 requests, and the first one for a place 4 more. Answers are remembered for 5 minutes. After 40,000 requests in a day it stops until midnight UTC, and phones use Open-Meteo. That's enough for roughly 60 phones that check every 15 minutes.

```
GET /v1/nowcast?lat=52.37&lon=4.90

{"source": "KNMI", "issued": 1798583700, "start": 1798583400, "stepSeconds": 300, "mm": [0.0, 0.02, ...]}
```

`mm` is the rain in each step, starting at `start`. For KNMI and DWD it's the average of the 3 by 3 km around the place.

| Status | Meaning |
| --- | --- |
| 404 `out of range` | Not covered, or too close to the edge of what the radar sees (100 km, or 80 km in North America) |
| 503 | There should be radar here, but there's nothing recent |

## Warnings

```
GET /v1/warnings?lat=52.37&lon=4.90

{"warnings": [{"by": "KNMI", "level": 1, "title": "code yellow for wind", "text": "...", "issued": 1798319460, "start": 1798344000, "end": 1798354800}]}
```

`level` goes from 1 to 3 (yellow, orange, red). `text` is what the weather service wrote. An empty list means there are no warnings; 503 means they couldn't be looked up.

| Where | From | Left out |
| --- | --- | --- |
| The Netherlands | KNMI's [public weather warnings](https://dataplatform.knmi.nl/dataset/knmi-public-weather-warnings-1-0) (CC BY 4.0), checked at most every 5 minutes | "Potentially dangerous weather" without a color |
| Germany | DWD's warnings through [Bright Sky](https://brightsky.dev), one place at a time | DWD's lowest level, for ordinary wind and frost |
| The United States | [api.weather.gov](https://www.weather.gov/documentation/services-web-api), one place at a time | Minor ones, and anything that isn't weather |
| Canada | [Weather alerts](https://eccc-msc.github.io/open-data/en/msc-data/alerts/readme_alerts-geomet/), one place at a time, at most 20,000 a day | Statements |

The same answer has lightning and hail, when there are any. Neither is a forecast.

```
{"warnings": [], "lightning": {"km": 1, "at": 1798716600}, "hail": {"percent": 26, "at": 1798716600}}
```

| What | From | When |
| --- | --- | --- |
| Lightning in Europe | EUMETSAT's [Accumulated Flash Area](https://user.eumetsat.int/catalogue/EO:EUM:DAT:0687) (CC BY 4.0), drawn by EUMETView. A map of Europe every 5 minutes, about 10 minutes late. | Within 40 km, on the last four maps |
| Hail in the Netherlands | KNMI's [`radar_hail_warning_5min` 1.0](https://dataplatform.knmi.nl/dataset/radar-hail-warning-5min-1-0) (CC BY 4.0) | A chance of 20% or more within 10 km |

The server checks for new maps every minute. If they're missing, the answer just doesn't mention lightning or hail.

`GET /health` says whether KNMI's radar is recent.

## Privacy

Requests hold a rounded location. The server never logs them or writes them down. For warnings outside the Netherlands, and for radar in North America, it asks the weather service or Bright Sky about that location, from the Pi's own address, and remembers the answer for 5 minutes and whether the radar sees the place for a day, in memory only. With the tunnel, requests pass through Cloudflare, which can see the address and the location in them.

## Try it on a computer

```bash
python3 -m venv venv && venv/bin/pip install -r requirements.txt
venv/bin/python -m unittest
KNMI_API_KEY=... venv/bin/python server.py
```

## Install on the Pi

```bash
./deploy.sh pi@pi.hole
```

This copies the server to the Pi and installs it there. Run it again to update. The KNMI key comes from `~/.config/drizzle/knmi.env` on your computer (`KNMI_API_KEY=...`), or the installer asks for it. On the Pi it's kept in `/etc/drizzle-radar.env`, which only root can read.

It runs as a systemd service, `drizzle-radar`, that starts with the Pi. It only listens on the Pi itself, so nothing on the network can reach it without a tunnel. If the Pi runs out of memory, this stops before Pi-hole does.

```bash
journalctl -u drizzle-radar -n 20
```

## Give it a public address

The domain has to be on Cloudflare (the free plan is enough). Then:

```bash
./deploy.sh --tunnel rain.example.com
```

It prints a link to approve in a browser once. This sets up a [Cloudflare Tunnel](https://developers.cloudflare.com/cloudflare-one/connections/connect-networks/) as a second service, `drizzle-tunnel`. The Pi connects out to Cloudflare, so no port is opened on the router and the home's IP address stays hidden. Only `/v1/nowcast` and `/health` can be reached.

Radar data: Source KNMI, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

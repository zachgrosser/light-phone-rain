# Drizzle's radar server

A small server that gives Drizzle KNMI's radar forecast: the rain at one place, in 5-minute steps, for the next 2 hours. It runs on a Raspberry Pi.

The phone can't get this from KNMI itself. KNMI doesn't allow API keys inside apps, and the forecast only comes as a file for the whole country.

## What it does

Every 5 minutes it downloads two files from the [KNMI Data Platform](https://dataplatform.knmi.nl) and keeps them in memory:

- [`radar_forecast` 2.0](https://dataplatform.knmi.nl/dataset/radar-forecast-2-0), the forecast.
- `nl_rdr_data_rtcor_5m` 1.0, the rain just measured. Only this one marks where the radar can't see; the forecast says "no rain" there.

It checks once when a new file should be out, and once a minute after that if it's late.

```
GET /v1/nowcast?lat=52.37&lon=4.90

{"source": "KNMI", "issued": 1798583700, "start": 1798583400, "stepSeconds": 300, "mm": [0.0, 0.02, ...]}
```

`mm` is the rain in each 5 minutes, starting at `start`. It's the average of the 3 by 3 km around the place.

| Status | Meaning |
| --- | --- |
| 404 `out of range` | Not covered, or within 100 km of the edge of what the radar sees. All of the Netherlands and nearly all of Belgium are covered. |
| 503 | No radar from the last 20 minutes |

`GET /health` says whether it has recent radar.

## Privacy

Requests hold a rounded location. They're answered from memory and the server never logs or saves them. With the tunnel, they pass through Cloudflare, which can see the address and the location in a request.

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

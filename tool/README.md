# Rainmate

A Light Phone tool that tells you when rain is on the way.

- **The main screen** is one sentence, like "Light rain at 14:20. For half an hour. Dry until then." Rain, snow or lightning falls on the words for a few seconds, more when there's more of it.
- **Looking back:** a line at the bottom compares now with 6 hours ago, and today with yesterday. "6 hours ago" is left out when that was at night. Tap it for yesterday's weather.
- **The next hours:** tap the sentence to see them in one of four ways. The icon at the top right switches to the next one, and Rainmate remembers it. Tapping the screen goes through them too, and then back to the main screen. Turn the wheel or drag to look up to 18 hours further.
  - **The dog:** a child and a big dog walk through the coming hours. The dog carries the umbrella, and holds it up when it's needed. The lower the cloud, the heavier the rain.
  - **The heron:** the same walk with a heron, which lifts its wing when it rains. Play, next to the icon, walks both of them through the hours in about half a minute. The street behind them suits the place: canal houses in Amsterdam and other old Dutch cities, towers in big cities, and cottages everywhere else.
  - **The clock:** the next 12 hours where they are on a clock, so rain at four is at the 4. Longer strokes are heavier rain, dots are snow. Turn the hand with a finger; a dotted line stays where now is.
  - **The window:** the next 6 hours as a chart. Rain falls into it like water, snow piles up, and lightning strikes at the worst of a thunderstorm. The moon is the shape it really is that night.

  Rainmate always opens on the main screen, and a tap opens the way you saw last.

  Anything fainter is a few drops at most, or rain that's unlikely.
- **Places:** search for other places and switch between them. The list button opens them; "Here" is always first.
- **Rain alerts:** a notification when rain is less than an hour away, at most once every 4 hours. The morning forecast counts too. Only for where you are, not for saved places.
- **Morning forecast:** at a time you choose, a notification on days when rain is possible.

Opening Rainmate clears the notification and says once what it was for, like "Morning forecast: might need an umbrella today". One that's never opened goes away after 12 hours.

Tool id `com.zachgrosser.rain`, shown as Rainmate.

## How it works

In some countries, the next hour or two comes from rain radar, through Rainmate's own server (see [`server/`](../server/README.md)):

- **The Netherlands and most of Belgium:** KNMI, 2 hours in 5-minute steps.
- **Germany:** DWD, 2 hours in 5-minute steps.
- **The United States and Canada:** Environment and Climate Change Canada, about an hour in 12-minute steps.

If there's no radar, or the server can't be reached, Rainmate uses Open-Meteo instead. Only places in and near those countries are ever sent to the server.

The main screen also mentions:

- **Wind,** when gusts of 75 km/h or more are expected.
- **Thunder,** as "Maybe thunder between 14:00 and 17:00", in and around Germany. It comes from DWD's ICON-D2 model through Open-Meteo, because KNMI's never has any.
- **Lightning,** when a satellite saw it within 40 km in the last half hour, in Europe.
- **Hail,** when KNMI's radar gives it a chance of 20% or more within 10 km, in the Netherlands.
- **Official warnings,** for the Netherlands (KNMI), Germany (DWD), the United States (NWS) and Canada. They come through the same server, in the words of the service that issued them. Tap one to read all of it. There are no notifications for them.

Everything else comes from [Open-Meteo](https://open-meteo.com) (CC BY 4.0), which uses national weather services' models and picks the most detailed one for each place. Location comes from the Light dashboard, or the phone's location if there isn't one, rounded to two decimals (about a kilometer) before it's sent. Place search is Open-Meteo's too, with names from [GeoNames](https://www.geonames.org) (CC BY 4.0).

Yesterday comes from the same weather models as the forecast, so it's an estimate, not a measurement. Rainmate leaves the week ahead, wind, UV and sunrise to Light's own Weather tool.

The street is chosen on the phone, from a list of cities with 200,000 people or more in `Cities.kt`. It comes from [Wikidata](https://www.wikidata.org) (CC0), so nothing extra is sent anywhere.

Alerts come from a `LightWork` job that runs about every 15 minutes. Android decides exactly when, so an alert can be late. There's no push.

| File | What it does |
| --- | --- |
| `Forecast.kt` | Open-Meteo's response, turned into periods of time with rain in mm |
| `Rain.kt` | Rain logic and wording: next 2 hours, rest of today, when to alert |
| `Words.kt` | The sentences on the main screen, in notifications and with the four views |
| `Curve.kt` | The chart's height scale and smooth line |
| `Track.kt` | The forecast as the four views use it, in hours from now |
| `WalkView.kt`, `Mates.kt`, `ClockView.kt`, `WindowView.kt` | The four views |
| `Moon.kt` | The phase of the moon, worked out from the date |
| `Street.kt`, `Cities.kt` | The streets behind the walkers, and which one suits a place |
| `Sketch.kt`, `Pens.kt`, `ViewIcons.kt` | Drawing: shapes and labels, many lines at once, and the icons |
| `RainOnWords.kt` | Rain, snow and lightning landing on the text |
| `Yesterday.kt` | Yesterday's rain and temperature, and the comparison with today |
| `Places.kt` | Saved places and search results |
| `OpenMeteo.kt` | The requests to Open-Meteo |
| `Storm.kt` | Thunder, lightning and hail |
| `Warnings.kt`, `WarningsScreen.kt` | Extreme wind, and official weather warnings |
| `Radar.kt`, `RadarServer.kt` | The radar, where there is any, and how it's combined with Open-Meteo |
| `Store.kt` | Settings, places, location and the last forecast, in the SDK's DataStore |
| `RainCheck.kt` | The background job that sends alerts |
| `HomeScreen.kt`, `ChartScreen.kt`, `YesterdayScreen.kt`, `PlacesScreen.kt`, `SettingsScreen.kt` | Screens |

`Rain.kt`, `Words.kt`, `Curve.kt`, `Track.kt`, `Radar.kt`, `Yesterday.kt` and `Places.kt` have no Android code, so their tests run on the JVM.

The emulator can't send the wheel's key codes (317 and 318), so the wheel only works on a real phone. Dragging works in both.

## Build and test

```bash
./gradlew :tool:testDebugUnitTest -DlightSdk.toolOnly=true
./gradlew :tool:assembleRelease -DlightSdk.toolOnly=true -DlightSdk.abiFilters=arm64-v8a
```

To try it in the LightOS emulator, set `serverPackage = "com.thelightphone.sdk.emulator"` in `lighttool.toml` for that build only, install with `-DlightSdk.allowAltServerPackage=true`, and set a location from your computer:

```bash
curl -X POST "http://localhost:8090/location/default?latitude=52.37&longitude=4.90"
```

(`adb forward tcp:8090 tcp:8090` first.) Put `serverPackage` back to `com.lightos` before committing.

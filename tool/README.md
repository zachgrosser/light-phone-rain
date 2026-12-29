# Drizzle

A Light Phone tool that tells you when rain is on the way.

- **Next 2 hours:** rain in 5 or 15-minute steps, as a line like "Dry until 14:15, then light rain until 14:45".
- **Rest of today:** the hours when rain is likely, and how likely.
- **Yesterday:** when it rained, how much, the temperature, and how today compares.
- **Places:** search for other places and switch between them. The list button opens them; "Here" is always first.
- **Rain alerts:** a notification when rain is less than an hour away, once per spell of rain. Only for where you are, not for saved places.
- **Morning forecast:** at a time you choose, a notification on days when rain is possible.

Tool id `com.zachgrosser.rain`, shown as Drizzle.

## How it works

In the Netherlands and most of Belgium, the next 2 hours come from KNMI's rain radar in 5-minute steps, through Drizzle's own server (see [`server/`](../server/README.md)). If that can't be reached, Drizzle uses Open-Meteo instead. Only places in and near those countries are ever sent to it.

Everything else comes from [Open-Meteo](https://open-meteo.com) (CC BY 4.0), which uses national weather services' models and picks the most detailed one for each place. Location comes from the Light dashboard, or the phone's location if there isn't one, rounded to two decimals (about a kilometre) before it's sent. Place search is Open-Meteo's too, with names from [GeoNames](https://www.geonames.org) (CC BY 4.0).

Yesterday comes from the same weather models as the forecast, so it's an estimate, not a measurement. Drizzle leaves the week ahead, wind, UV and sunrise to Light's own Weather tool.

Alerts come from a `LightWork` job that runs about every 15 minutes. Android decides exactly when, so an alert can be late. There's no push.

| File | What it does |
| --- | --- |
| `Forecast.kt` | Open-Meteo's response, turned into periods of time with rain in mm |
| `Rain.kt` | Rain logic and wording: next 2 hours, rest of today, when to alert |
| `Yesterday.kt` | Yesterday's rain and temperature, and the comparison with today |
| `Places.kt` | Saved places and search results |
| `OpenMeteo.kt` | The requests to Open-Meteo |
| `Radar.kt`, `RadarServer.kt` | KNMI's radar, and how it's combined with Open-Meteo |
| `Store.kt` | Settings, places, location and the last forecast, in the SDK's DataStore |
| `RainCheck.kt` | The background job that sends alerts |
| `HomeScreen.kt`, `YesterdayScreen.kt`, `PlacesScreen.kt`, `SettingsScreen.kt` | Screens |

`Rain.kt`, `Radar.kt`, `Yesterday.kt` and `Places.kt` have no Android code, so their tests run on the JVM.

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

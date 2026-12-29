# Drizzle

A Light Phone tool that tells you when rain is on the way.

- **Next 2 hours:** rain in 15-minute steps, as a line like "Dry until 14:15, then light rain until 14:45".
- **Rest of today:** the hours when rain is likely, and how likely.
- **Rain alerts:** a notification when rain is less than an hour away, once per spell of rain.
- **Morning forecast:** at a time you choose, a notification on days when rain is possible.

Tool id `com.zachgrosser.rain`, shown as Drizzle.

## How it works

Forecasts come from [Open-Meteo](https://open-meteo.com) (CC BY 4.0), which uses national weather services' models and picks the most detailed one for each place. Location comes from the Light dashboard, or the phone's location if there isn't one, rounded to two decimals (about a kilometre) before it's sent.

Alerts come from a `LightWork` job that runs about every 15 minutes. Android decides exactly when, so an alert can be late. There's no server and no push.

| File | What it does |
| --- | --- |
| `Forecast.kt` | Open-Meteo's response, turned into periods of time with rain in mm |
| `Rain.kt` | Rain logic and wording: next 2 hours, rest of today, when to alert |
| `OpenMeteo.kt` | The request to Open-Meteo |
| `Store.kt` | Settings, location and the last forecast, in the SDK's DataStore |
| `RainCheck.kt` | The background job that sends alerts |
| `HomeScreen.kt`, `SettingsScreen.kt` | Screens |

`Rain.kt` has no Android code, so its tests run on the JVM.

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

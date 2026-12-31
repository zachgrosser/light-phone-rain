package com.zachgrosser.rain

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.thelightphone.sdk.callRemoteServiceMethod
import com.thelightphone.sdk.shared.LightServiceMethod
import com.thelightphone.sdk.shared.getOrNull
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

data class Settings(val rainAlerts: Boolean, val morningTime: LocalTime?, val imperial: Boolean, val view: ChartView) {
    val anyAlerts get() = rainAlerts || morningTime != null
}

val MORNING_CHOICES: List<LocalTime?> = listOf(null) +
    (12..19).map { LocalTime.of(it / 2, (it % 2) * 30) }

val UNIT_CHOICES = listOf("°C and mm", "°F and inches")

fun morningLabel(time: LocalTime?): String = time?.toString() ?: "Off"

private val DEFAULT_MORNING: LocalTime = LocalTime.of(7, 30)
private const val MORNING_OFF = -1

class Store(private val dataStore: DataStore<Preferences>) {
    private object Keys {
        val latitude = doublePreferencesKey("latitude")
        val longitude = doublePreferencesKey("longitude")
        val forecast = stringPreferencesKey("forecast")
        val alertState = stringPreferencesKey("alert_state")
        val rainAlerts = booleanPreferencesKey("rain_alerts")
        val morningMinutes = intPreferencesKey("morning_minutes")
        val imperial = booleanPreferencesKey("imperial")
        val view = stringPreferencesKey("chart_view")
        val places = stringPreferencesKey("places")
        val told = stringPreferencesKey("told")
        val lastMorning = stringPreferencesKey("last_morning")
    }

    private val json = Json { ignoreUnknownKeys = true }

    val settings: Flow<Settings> = dataStore.data.map { prefs ->
        val minutes = prefs[Keys.morningMinutes]
        Settings(
            rainAlerts = prefs[Keys.rainAlerts] ?: true,
            morningTime = when (minutes) {
                null -> DEFAULT_MORNING
                MORNING_OFF -> null
                else -> LocalTime.of(minutes / 60, minutes % 60)
            },
            imperial = prefs[Keys.imperial] ?: false,
            view = ChartView.entries.firstOrNull { it.name == prefs[Keys.view] } ?: ChartView.Dog,
        )
    }

    suspend fun setRainAlerts(on: Boolean) = dataStore.edit { it[Keys.rainAlerts] = on }

    suspend fun setImperial(on: Boolean) = dataStore.edit { it[Keys.imperial] = on }

    suspend fun setView(view: ChartView) = dataStore.edit { it[Keys.view] = view.name }

    val places: Flow<List<Place>> = dataStore.data.map(::readPlaces)

    private fun readPlaces(prefs: Preferences): List<Place> =
        prefs[Keys.places]?.let { runCatching { json.decodeFromString<List<Place>>(it) }.getOrNull() }.orEmpty()

    suspend fun addPlace(place: Place) =
        dataStore.edit { it[Keys.places] = json.encodeToString(readPlaces(it).plusPlace(place)) }

    suspend fun removePlace(place: Place) =
        dataStore.edit { it[Keys.places] = json.encodeToString(readPlaces(it).minusPlace(place)) }

    suspend fun setMorningTime(time: LocalTime?) =
        dataStore.edit { it[Keys.morningMinutes] = time?.let { t -> t.hour * 60 + t.minute } ?: MORNING_OFF }

    suspend fun savedLocation(): Pair<Double, Double>? {
        val prefs = dataStore.data.first()
        val lat = prefs[Keys.latitude] ?: return null
        val lon = prefs[Keys.longitude] ?: return null
        return lat to lon
    }

    private suspend fun saveLocation(lat: Double, lon: Double) = dataStore.edit {
        it[Keys.latitude] = lat
        it[Keys.longitude] = lon
    }

    // The Light dashboard's location first, then the phone's own, then the last one that worked.
    suspend fun findLocation(): Pair<Double, Double>? {
        val default = callRemoteServiceMethod(LightServiceMethod.GetDefaultLocation, Unit).getOrNull()
        val found = default?.latitude?.let { lat -> default.longitude?.let { lat to it } }
            ?: callRemoteServiceMethod(LightServiceMethod.GetCurrentLocation, Unit).getOrNull()
                ?.let { cur -> cur.latitude?.let { lat -> cur.longitude?.let { lat to it } } }
        if (found != null) {
            saveLocation(found.first, found.second)
            return found
        }
        return savedLocation()
    }

    suspend fun forecast(): Forecast? =
        dataStore.data.first()[Keys.forecast]?.let { runCatching { json.decodeFromString<Forecast>(it) }.getOrNull() }

    suspend fun saveForecast(forecast: Forecast) =
        dataStore.edit { it[Keys.forecast] = json.encodeToString(forecast) }

    suspend fun alertState(): AlertState =
        dataStore.data.first()[Keys.alertState]
            ?.let { runCatching { json.decodeFromString<AlertState>(it) }.getOrNull() }
            ?: AlertState()

    suspend fun saveAlertState(state: AlertState) =
        dataStore.edit { it[Keys.alertState] = json.encodeToString(state) }

    suspend fun saveTold(told: Told) = dataStore.edit { it[Keys.told] = told.name }

    // What the last notification was for, if it hasn't been seen yet.
    suspend fun takeTold(): Told? {
        var told: Told? = null
        dataStore.edit { prefs ->
            told = Told.entries.firstOrNull { it.name == prefs[Keys.told] }
            prefs.remove(Keys.told)
        }
        return told
    }

    suspend fun lastMorning(): LocalDate? =
        dataStore.data.first()[Keys.lastMorning]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    suspend fun saveLastMorning(date: LocalDate) = dataStore.edit { it[Keys.lastMorning] = date.toString() }
}

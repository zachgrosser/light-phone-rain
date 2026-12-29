package com.zachgrosser.rain

import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.checkPermission
import com.thelightphone.sdk.rememberPermissionRequestLauncher
import com.thelightphone.sdk.shared.LightServiceMethod
import com.thelightphone.sdk.shared.getOrNull
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val REFRESH_AFTER_MS = 5 * 60_000L

data class HomeState(
    // null is wherever the user is
    val place: Place? = null,
    val forecast: Forecast? = null,
    val loading: Boolean = true,
    val problem: String? = null,
)

class HomeViewModel(private val store: Store) : LightViewModel<Unit>() {
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state

    // so a "no" isn't asked again every time the screen shows
    var askedForNotifications = false

    private var refreshing: Job? = null

    init {
        viewModelScope.launch {
            val saved = store.forecast()
            _state.update { if (it.place == null && it.forecast == null) it.copy(forecast = saved) else it }
        }
    }

    // The screen refreshes whenever it shows, so this only has to switch.
    fun select(place: Place?) {
        if (place != _state.value.place) _state.value = HomeState(place = place)
    }

    fun refresh() {
        refreshing?.cancel()
        refreshing = viewModelScope.launch {
            val chosen = _state.value.place
            if (chosen != null && chosen !in store.places.first()) select(null)
            val place = _state.value.place
            _state.update { it.copy(loading = true, problem = null) }
            val location = if (place == null) store.findLocation() else place.latitude to place.longitude
            val cached = _state.value.forecast
            val samePlace = cached != null && location != null &&
                cached.latitude == OpenMeteo.round(location.first) &&
                cached.longitude == OpenMeteo.round(location.second)
            if (samePlace && System.currentTimeMillis() - cached.fetchedAtMs < REFRESH_AFTER_MS) {
                _state.update { it.copy(loading = false) }
                return@launch
            }
            if (!samePlace) _state.update { it.copy(forecast = null) }
            if (location == null) {
                _state.update {
                    it.copy(
                        loading = false,
                        problem = "Drizzle needs a location. Set one on your Light dashboard, " +
                            "or allow Drizzle to use the phone's location.",
                    )
                }
                return@launch
            }
            val result = OpenMeteo.fetch(location.first, location.second)
            ensureActive()
            result
                .onSuccess { forecast ->
                    if (place == null) store.saveForecast(forecast)
                    _state.value = HomeState(place = place, forecast = forecast, loading = false)
                }
                .onFailure { error -> _state.update { it.copy(loading = false, problem = problemText(error)) } }
        }
    }
}

@InitialScreen
class HomeScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, HomeViewModel>(sealedActivity) {
    override val viewModelClass = HomeViewModel::class.java

    override fun createViewModel() = HomeViewModel(Store(lightContext.dataStore))

    private var shows by mutableIntStateOf(0)

    override fun willShow() {
        shows++
    }

    @Composable
    override fun Content() {
        val state by viewModel.state.collectAsState()
        val store = remember { Store(lightContext.dataStore) }
        val settings by store.settings.collectAsState(initial = null)
        val askLocation = rememberPermissionRequestLauncher(Manifest.permission.ACCESS_COARSE_LOCATION)
        val askNotifications = rememberPermissionRequestLauncher(Manifest.permission.POST_NOTIFICATIONS)

        LaunchedEffect(shows) {
            if (!granted(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                askLocation?.launch()
            } else if (!viewModel.askedForNotifications && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
                viewModel.askedForNotifications = true
                askNotifications?.launch()
            }
            viewModel.refresh()
        }
        LaunchedEffect(settings) {
            settings?.let { scheduleRainCheck(lightContext, it) }
        }

        DrizzleTheme {
            val imperial = settings?.imperial ?: false
            HomeContent(
                state = state,
                imperial = imperial,
                onPlaces = { navigateTo({ PlacesScreen(it) }) { choice -> viewModel.select(choice.place) } },
                onYesterday = { yesterday, offset ->
                    navigateTo({ YesterdayScreen(it, yesterday, offset, imperial) })
                },
                onSettings = { navigateTo({ SettingsScreen(it) }) },
            )
        }
    }
}

private suspend fun granted(permission: String): Boolean =
    checkPermission(permission).getOrNull()?.permissionResult == LightServiceMethod.GetPermission.Result.Granted

@Composable
fun HomeContent(
    state: HomeState,
    imperial: Boolean,
    onPlaces: () -> Unit,
    onYesterday: (Yesterday, Int) -> Unit,
    onSettings: () -> Unit,
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            nowMs = System.currentTimeMillis()
        }
    }
    val unit = 1f.gridUnitsAsDp()
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.LIST,
                onClick = onPlaces,
                contentDescription = "Places",
            ),
            center = LightTopBarCenter.Text(state.place?.name ?: "Here", onClick = onPlaces),
            rightButton = LightBarButton.LightIcon(
                icon = LightIcons.SETTINGS,
                onClick = onSettings,
                contentDescription = "Settings",
            ),
        )
        val forecast = state.forecast
        if (forecast == null) {
            Message(if (state.loading) "Checking for rain…" else state.problem.orEmpty())
            return@Column
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = unit),
        ) {
            val offset = forecast.utcOffsetSeconds
            val soon = nowcast(forecast, nowMs).summary(nowMs, offset)
            LightText(text = "Next 2 hours", variant = LightTextVariant.Detail, lighten = true)
            LightText(text = soon.headline, variant = LightTextVariant.Heading)
            soon.detail?.let { LightText(text = it, variant = LightTextVariant.Copy) }
            val slots = forecast.quarterHours
                .filter { it.endMs > nowMs }
                .sortedBy { it.startMs }
                .take((NOWCAST_WINDOW_MS / (15 * 60_000)).toInt())
            if (slots.isNotEmpty()) {
                RainBars(
                    mmPerHour = slots.map { it.mm * 4 },
                    from = "Now",
                    to = formatTime(slots.last().endMs, offset),
                    modifier = Modifier.padding(top = unit),
                )
            }

            val today = dayOutlook(forecast, nowMs).summary(offset)
            LightText(
                text = "Rest of today",
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(top = 1.5f.gridUnitsAsDp()),
            )
            LightText(text = today.headline, variant = LightTextVariant.Copy)
            today.detail?.let { LightText(text = it, variant = LightTextVariant.Detail) }

            yesterday(forecast, nowMs)?.let { yesterday ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .lightClickable { onYesterday(yesterday, offset) }
                        .padding(top = unit),
                ) {
                    LightText(text = "Yesterday", variant = LightTextVariant.Detail, lighten = true)
                    LightText(
                        text = yesterday.day.rainSummary(offset, imperial).headline,
                        variant = LightTextVariant.Copy,
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))
            val phoneOffset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(nowMs)).totalSeconds
            val footer = when {
                state.problem != null -> state.problem
                state.loading -> "Updating…"
                state.place != null && offset != phoneOffset -> "It's ${formatTime(nowMs, offset)} there"
                else -> "Updated ${formatTime(forecast.fetchedAtMs, offset)}"
            }
            LightText(
                text = footer,
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(bottom = unit),
            )
        }
    }
}

// A full bar is heavy rain.
@Composable
fun RainBars(mmPerHour: List<Double>, from: String, to: String, modifier: Modifier = Modifier) {
    val color = LightThemeTokens.colors.content
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            horizontalArrangement = Arrangement.spacedBy(if (mmPerHour.size > 12) 2.dp else 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            mmPerHour.forEach { mm ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight((mm / 8.0).coerceIn(0.0, 1.0).toFloat())
                        .background(color),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(color),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            LightText(text = from, variant = LightTextVariant.Detail, lighten = true)
            LightText(text = to, variant = LightTextVariant.Detail, lighten = true)
        }
    }
}

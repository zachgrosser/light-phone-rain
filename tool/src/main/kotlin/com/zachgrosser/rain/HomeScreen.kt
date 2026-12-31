package com.zachgrosser.rain

import android.Manifest
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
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
import com.thelightphone.sdk.ui.designVerticalPxToSp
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
private const val STALE_AFTER_MS = 30 * 60_000L

// between LightOS's subtitle (52) and title (115)
private const val HEADLINE_SIZE = 62f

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

    // apart from the state above, which starts over for every place
    private val _told = MutableStateFlow<Told?>(null)
    val told: StateFlow<Told?> = _told

    // so a "no" isn't asked again every time the screen shows
    var askedForNotifications = false

    private var refreshing: Job? = null

    init {
        viewModelScope.launch {
            val saved = store.forecast()
            _state.update { if (it.place == null && it.forecast == null) it.copy(forecast = saved) else it }
        }
    }

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        viewModelScope.launch { store.takeTold()?.let { _told.value = it } }
    }

    override fun onScreenHide(screen: SimpleLightScreen<Unit>) {
        _told.value = null
    }

    override fun onAppPause() {
        _told.value = null
        viewModelScope.launch { store.takeTold() }
    }

    // The screen refreshes whenever it shows, so this only has to switch.
    fun select(place: Place?) {
        if (place != _state.value.place) _state.value = HomeState(place = place)
    }

    fun setView(view: ChartView) {
        viewModelScope.launch { store.setView(view) }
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
                        problem = "Rainmate needs a location. Set one on your Light dashboard, " +
                            "or allow Rainmate to use the phone's location.",
                    )
                }
                return@launch
            }
            val result = fetchForecast(location.first, location.second)
            ensureActive()
            result
                .onSuccess { fetched ->
                    val known = cached?.warnings.takeIf { samePlace }
                    val forecast = if (fetched.warnings == null) fetched.copy(warnings = known) else fetched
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
        lightContext.notifications.cancel()
        shows++
    }

    // one that came in while the app was open has been seen too
    override fun onAppPause() = lightContext.notifications.cancel()

    @Composable
    override fun Content() {
        val state by viewModel.state.collectAsState()
        val told by viewModel.told.collectAsState()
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

        RainTheme {
            val imperial = settings?.imperial ?: false
            HomeContent(
                state = state,
                told = told,
                imperial = imperial,
                shows = shows,
                onChart = { forecast, nowMs -> navigateTo({ ChartScreen(it, forecast, nowMs, imperial, settings?.view ?: ChartView.Dog, viewModel::setView) }) },
                onPlaces = { navigateTo({ PlacesScreen(it) }) { choice -> viewModel.select(choice.place) } },
                onYesterday = { yesterday, offset ->
                    navigateTo({ YesterdayScreen(it, yesterday, offset, imperial) })
                },
                onWarnings = { warnings, nowMs, offset ->
                    navigateTo({ WarningsScreen(it, warnings, nowMs, offset) })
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
    told: Told?,
    imperial: Boolean,
    // goes up each time the screen shows, so the rain starts again
    shows: Int,
    onChart: (Forecast, Long) -> Unit,
    onPlaces: () -> Unit,
    onYesterday: (Yesterday, Int) -> Unit,
    onWarnings: (List<Warning>, Long, Int) -> Unit,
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
        val offset = forecast.utcOffsetSeconds
        val outlook = outlook(forecast, nowMs, imperial)
        val lookBack = lookBack(forecast, nowMs, imperial)
        val phoneOffset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(nowMs)).totalSeconds
        val status = when {
            state.problem != null -> state.problem
            state.loading && nowMs - forecast.fetchedAtMs > STALE_AFTER_MS -> "Updating…"
            state.place != null && offset != phoneOffset -> "It's ${formatTime(nowMs, offset)} there"
            // notifications are only for where the user is
            state.place == null && told != null -> toldLine(told, forecast, nowMs)
            else -> null
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            RainOnWords(
                falling = falling(forecast, nowMs),
                key = shows to outlook,
                modifier = Modifier.fillMaxSize(),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // centered, a touch high, so one line and four lines both look right
                    Box(
                        contentAlignment = BiasAlignment(-1f, -0.12f),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .lightClickable(onClickLabel = "Show the next hours") { onChart(forecast, nowMs) }
                            .padding(horizontal = unit),
                    ) {
                        Column {
                            BasicText(
                                text = outlook.headline,
                                style = LightThemeTokens.typography.subtitle.copy(
                                    color = LightThemeTokens.colors.content,
                                    fontSize = HEADLINE_SIZE.designVerticalPxToSp(),
                                    lineHeight = (HEADLINE_SIZE * 1.12f).designVerticalPxToSp(),
                                ),
                            )
                            LightText(
                                text = outlook.detail,
                                variant = LightTextVariant.Copy,
                                lighten = true,
                                modifier = Modifier.padding(top = 0.5f.gridUnitsAsDp()),
                            )
                        }
                    }
                    warningLine(forecast, nowMs)?.let {
                        LightText(
                            text = it,
                            variant = LightTextVariant.Copy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .lightClickable(onClickLabel = "Read the warning") {
                                    onWarnings(forecast.warningsAt(nowMs), nowMs, offset)
                                }
                                .padding(start = unit, end = unit, top = unit * 0.75f),
                        )
                    }
                    listOfNotNull(stormLine(forecast, nowMs, imperial), windLine(forecast, nowMs, imperial)).forEach {
                        LightText(
                            text = it,
                            variant = LightTextVariant.Copy,
                            modifier = Modifier.padding(start = unit, end = unit, top = unit * 0.75f),
                        )
                    }
                    lookBack?.let {
                        val yesterday = yesterday(forecast, nowMs)
                        LightText(
                            text = it,
                            variant = LightTextVariant.Detail,
                            lighten = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .lightClickable(enabled = yesterday != null, onClickLabel = "Show yesterday") {
                                    yesterday?.let { day -> onYesterday(day, offset) }
                                }
                                .padding(start = unit, end = unit, top = unit, bottom = unit),
                        )
                    }
                }
            }
            // kept apart from the words, so snow doesn't cover it
            status?.let {
                LightText(
                    text = it,
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    modifier = Modifier.padding(horizontal = unit),
                )
            }
        }
    }
}

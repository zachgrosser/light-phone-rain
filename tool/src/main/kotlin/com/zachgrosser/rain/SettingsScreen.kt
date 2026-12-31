package com.zachgrosser.rain

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import java.time.LocalTime
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Composable
fun RainTheme(content: @Composable () -> Unit) {
    val colors by LightThemeController.colors.collectAsState()
    LightTheme(colors = colors) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(LightThemeTokens.colors.background),
        ) {
            content()
        }
    }
}

fun backButton(onClick: () -> Unit) = LightBarButton.LightIcon(
    icon = LightIcons.BACK,
    onClick = onClick,
    contentDescription = "Back",
)

@Composable
fun Message(text: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 1f.gridUnitsAsDp()),
        contentAlignment = Alignment.Center,
    ) {
        LightText(text = text, variant = LightTextVariant.Copy, align = TextAlign.Center)
    }
}

class SettingsViewModel(private val store: Store) : LightViewModel<Unit>() {
    val settings: StateFlow<Settings?> = store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setRainAlerts(on: Boolean) {
        viewModelScope.launch { store.setRainAlerts(on) }
    }

    fun setImperial(on: Boolean) {
        viewModelScope.launch { store.setImperial(on) }
    }

    fun setMorningTime(time: LocalTime?) {
        viewModelScope.launch { store.setMorningTime(time) }
    }
}

class SettingsScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, SettingsViewModel>(sealedActivity) {
    override val viewModelClass = SettingsViewModel::class.java

    override fun createViewModel() = SettingsViewModel(Store(lightContext.dataStore))

    @Composable
    override fun Content() {
        val settings by viewModel.settings.collectAsState()
        RainTheme {
            val current = settings ?: return@RainTheme
            SettingsContent(
                settings = current,
                onBack = { goBack() },
                onRainAlerts = {
                    navigateTo({ ChoiceScreen(it, "Rain alerts", listOf("On", "Off")) }) { choice ->
                        choice?.let { viewModel.setRainAlerts(it == 0) }
                    }
                },
                onMorning = {
                    navigateTo({ ChoiceScreen(it, "Morning forecast", MORNING_CHOICES.map(::morningLabel)) }) { choice ->
                        choice?.let { viewModel.setMorningTime(MORNING_CHOICES[it]) }
                    }
                },
                onUnits = {
                    navigateTo({ ChoiceScreen(it, "Units", UNIT_CHOICES) }) { choice ->
                        choice?.let { viewModel.setImperial(it == 1) }
                    }
                },
                onAbout = { navigateTo({ AboutScreen(it) }) },
            )
        }
    }
}

@Composable
fun SettingsContent(
    settings: Settings,
    onBack: () -> Unit,
    onRainAlerts: () -> Unit,
    onMorning: () -> Unit,
    onUnits: () -> Unit,
    onAbout: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = backButton(onBack),
            center = LightTopBarCenter.Text("Settings"),
            modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()),
        )
        Column(modifier = Modifier.padding(horizontal = 1f.gridUnitsAsDp())) {
            SettingRow("Rain alerts", if (settings.rainAlerts) "On" else "Off", onRainAlerts)
            SettingRow("Morning forecast", morningLabel(settings.morningTime), onMorning)
            SettingRow("Units", UNIT_CHOICES[if (settings.imperial) 1 else 0], onUnits)
            SettingRow(null, "About", onAbout)
        }
    }
}

// Like LightOS's own Settings rows: a small label over the current value.
@Composable
private fun SettingRow(label: String?, value: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(vertical = 0.75f.gridUnitsAsDp()),
    ) {
        label?.let { LightText(text = it, variant = LightTextVariant.Detail) }
        LightText(text = value, variant = LightTextVariant.Copy)
    }
}

class ChoiceScreen(
    sealedActivity: SealedLightActivity,
    private val title: String,
    private val options: List<String>,
) : SimpleLightScreen<Int?>(sealedActivity) {
    @Composable
    override fun Content() {
        RainTheme {
            Column(modifier = Modifier.fillMaxSize()) {
                LightTopBar(
                    leftButton = backButton { goBack() },
                    center = LightTopBarCenter.Text(title),
                    modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()),
                )
                LightScrollView(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = 1f.gridUnitsAsDp()),
                ) {
                    options.forEachIndexed { index, option ->
                        LightText(
                            text = option,
                            variant = LightTextVariant.Copy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .lightClickable { goBack(index) }
                                .padding(vertical = 0.75f.gridUnitsAsDp()),
                        )
                    }
                }
            }
        }
    }
}

class AboutScreen(sealedActivity: SealedLightActivity) : SimpleLightScreen<Unit>(sealedActivity) {
    @Composable
    override fun Content() {
        RainTheme { AboutContent(onBack = { goBack() }) }
    }
}

@Composable
fun AboutContent(onBack: () -> Unit) {
    val unit = 1f.gridUnitsAsDp()
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(leftButton = backButton(onBack), center = LightTopBarCenter.Text("About"))
        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = unit),
        ) {
            ABOUT.forEach { (heading, body) ->
                heading?.let {
                    LightText(text = it, variant = LightTextVariant.Detail, modifier = Modifier.padding(top = unit))
                }
                LightText(text = body, variant = LightTextVariant.Copy)
            }
            LightText(
                text = "Rainmate $APP_VERSION",
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(vertical = unit),
            )
        }
    }
}

private val ABOUT: List<Pair<String?, String>> = listOf(
    null to "Rainmate tells you when rain is on the way, and what the weather did yesterday.",
    "Forecasts" to "Weather data by Open-Meteo.com (https://open-meteo.com), under the Creative Commons " +
        "Attribution 4.0 license (CC BY 4.0). Open-Meteo uses forecasts from national weather services, " +
        "such as KNMI in the Netherlands and DWD in Germany, and picks the most detailed one for where you are.\n\n" +
        "The 15-minute forecast is most detailed in Europe and North America. Elsewhere it's worked out " +
        "from hourly forecasts.",
    "Radar" to "In some countries the next hour or two comes from rain radar. If there's none, or it can't be " +
        "reached, Rainmate uses Open-Meteo.\n\n" +
        "The Netherlands and most of Belgium: KNMI (https://dataplatform.knmi.nl), under CC BY 4.0, averaged " +
        "over 3 by 3 km.\n\n" +
        "Germany: Deutscher Wetterdienst (https://www.dwd.de), under CC BY 4.0, averaged over 3 by 3 km.\n\n" +
        "The United States and Canada: Data Source: Environment and Climate Change Canada " +
        "(https://eccc-msc.github.io/open-data/en/licence/), turned from mm per hour into mm.",
    "Thunder and hail" to "\"Maybe thunder\" comes from Deutscher Wetterdienst's model, through Open-Meteo, for " +
        "Germany and the countries around it. It misses some storms and sometimes there's none.\n\n" +
        "Lightning in Europe is seen by satellite, about 10 minutes later: contains modified EUMETSAT Meteosat " +
        "data 2026, under CC BY 4.0. Hail in the Netherlands comes from KNMI's radar, under CC BY 4.0.",
    "Wind" to "Rainmate mentions wind when gusts of 75 km/h (47 mph) or more are expected.",
    "Warnings" to "Official weather warnings are shown for the Netherlands, Germany, the United States and Canada, " +
        "in the words of the service that issued them: KNMI, Deutscher Wetterdienst (through Bright Sky), the US " +
        "National Weather Service, and Environment and Climate Change Canada. They can be late or missing, so " +
        "don't rely on Rainmate for your safety. Check with your weather service.",
    "Yesterday" to "Yesterday's weather is worked out by the same weather models, so it's a close estimate, " +
        "not a measurement.",
    "Places" to "Place names come from GeoNames (https://www.geonames.org), under CC BY 4.0, through Open-Meteo. " +
        "What you search for is sent to Open-Meteo. Your places are saved on this phone. Alerts are only for " +
        "where you are.",
    "Location" to "Rainmate uses the location set on your Light dashboard, or the phone's location if " +
        "there isn't one. It's rounded to about a kilometer and sent to " +
        "Open-Meteo. In Europe, the United States and Canada it's also " +
        "sent to Rainmate's own radar server, through Cloudflare. That server never writes it down. For " +
        "warnings, and for radar in North America, it asks the weather service or Bright Sky about the place, " +
        "without saying who's asking, and remembers the answer for a few minutes.",
    "Alerts" to "Rainmate checks about every 15 minutes, and the phone may wait longer to save battery, " +
        "so an alert can come late. A rain alert comes when rain is less than an hour away, and at most once every 4 hours. The morning " +
        "forecast only comes on days when rain is possible.\n\nForecasts can be wrong.",
)

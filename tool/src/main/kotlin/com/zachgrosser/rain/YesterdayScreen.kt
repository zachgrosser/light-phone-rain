package com.zachgrosser.rain

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp

class YesterdayScreen(
    sealedActivity: SealedLightActivity,
    private val yesterday: Yesterday,
    private val utcOffsetSeconds: Int,
    private val imperial: Boolean,
) : SimpleLightScreen<Unit>(sealedActivity) {
    @Composable
    override fun Content() {
        DrizzleTheme { YesterdayContent(yesterday, utcOffsetSeconds, imperial, onBack = { goBack() }) }
    }
}

@Composable
fun YesterdayContent(yesterday: Yesterday, utcOffsetSeconds: Int, imperial: Boolean, onBack: () -> Unit) {
    val unit = 1f.gridUnitsAsDp()
    val day = yesterday.day
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(leftButton = backButton(onBack), center = LightTopBarCenter.Text("Yesterday"))
        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = unit),
        ) {
            val rain = day.rainSummary(utcOffsetSeconds, imperial)
            LightText(text = rain.headline, variant = LightTextVariant.Heading)
            rain.detail?.let { LightText(text = it, variant = LightTextVariant.Copy) }
            RainBars(
                bars = day.hours.map { Bar(it.mmPerHour, it.endMs - it.startMs) },
                from = "00:00",
                to = "24:00",
                modifier = Modifier.padding(top = unit),
            )
            Section("Temperature", day.temperatureRange(imperial))
            yesterday.comparison(imperial)?.let { Section("Today", it) }
        }
    }
}

@Composable
private fun Section(label: String, text: String) {
    LightText(
        text = label,
        variant = LightTextVariant.Detail,
        lighten = true,
        modifier = Modifier.padding(top = 1f.gridUnitsAsDp()),
    )
    LightText(text = text, variant = LightTextVariant.Copy)
}

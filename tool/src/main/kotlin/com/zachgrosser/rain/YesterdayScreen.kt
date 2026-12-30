package com.zachgrosser.rain

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp

class YesterdayScreen(
    sealedActivity: SealedLightActivity,
    private val yesterday: Yesterday,
    private val utcOffsetSeconds: Int,
    private val imperial: Boolean,
) : SimpleLightScreen<Unit>(sealedActivity) {
    // Rainmate always opens on the main screen
    override fun onAppPause() = goBack()

    @Composable
    override fun Content() {
        RainTheme { YesterdayContent(yesterday, utcOffsetSeconds, imperial, onBack = { goBack() }) }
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
            val degrees = day.temperatureRange(imperial)
            LightText(
                text = degrees,
                // longer ones don't fit on a line that big
                variant = if (degrees.length <= 10) LightTextVariant.Title else LightTextVariant.Subtitle,
                maxLines = 1,
            )
            yesterday.comparison(imperial)?.let { Section("Today", it) }
            val rain = day.rainSummary(utcOffsetSeconds, imperial)
            Section("Rain", rain.headline)
            rain.detail?.let { LightText(text = it, variant = LightTextVariant.Detail, lighten = true) }
            if (day.spells.isNotEmpty()) {
                RainBars(
                    mmPerHour = day.hours.map { it.mmPerHour },
                    modifier = Modifier.padding(top = unit / 2),
                )
            }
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

// A full bar is heavy rain.
@Composable
private fun RainBars(mmPerHour: List<Double>, modifier: Modifier = Modifier) {
    val color = LightThemeTokens.colors.content
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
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
            LightText(text = "00:00", variant = LightTextVariant.Detail, lighten = true)
            LightText(text = "24:00", variant = LightTextVariant.Detail, lighten = true)
        }
    }
}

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

class WarningsScreen(
    sealedActivity: SealedLightActivity,
    private val warnings: List<Warning>,
    private val nowMs: Long,
    private val utcOffsetSeconds: Int,
) : SimpleLightScreen<Unit>(sealedActivity) {
    // Rainmate always opens on the main screen
    override fun onAppPause() = goBack()

    @Composable
    override fun Content() {
        RainTheme { WarningsContent(warnings, nowMs, utcOffsetSeconds, onBack = { goBack() }) }
    }
}

@Composable
fun WarningsContent(warnings: List<Warning>, nowMs: Long, utcOffsetSeconds: Int, onBack: () -> Unit) {
    val unit = 1f.gridUnitsAsDp()
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = backButton(onBack),
            center = LightTopBarCenter.Text(if (warnings.size == 1) "Warning" else "Warnings"),
        )
        LightScrollView(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = unit)) {
            warnings.forEach { warning ->
                LightText(text = warning.title.replaceFirstChar(Char::uppercase), variant = LightTextVariant.Subtitle)
                val from = "From ${dayAndTime(warning.startMs, nowMs, utcOffsetSeconds)}"
                val until = warning.endMs?.let { " until ${dayAndTime(it, nowMs, utcOffsetSeconds)}" }.orEmpty()
                LightText(text = from + until, variant = LightTextVariant.Detail, lighten = true)
                LightText(text = warning.text, variant = LightTextVariant.Copy, modifier = Modifier.padding(top = unit / 2))
                LightText(
                    text = "Issued by ${warning.by}, ${dayAndTime(warning.issuedMs, nowMs, utcOffsetSeconds)}",
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    modifier = Modifier.padding(top = unit / 2, bottom = unit * 2),
                )
            }
        }
    }
}

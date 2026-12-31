package com.zachgrosser.rain

import android.annotation.SuppressLint
import android.util.Log
import com.thelightphone.sdk.LightJob
import com.thelightphone.sdk.LightJobHandler
import com.thelightphone.sdk.LightJobResult
import com.thelightphone.sdk.LightNotifications
import com.thelightphone.sdk.LightWork
import com.thelightphone.sdk.SealedLightContext
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first

const val RAIN_CHECK_JOB = "rain-check"
private const val TAG = "Rainmate"

fun scheduleRainCheck(context: SealedLightContext, settings: Settings) {
    if (settings.anyAlerts) {
        LightWork.enqueuePeriodic(context, RAIN_CHECK_JOB, repeatInterval = 15.minutes)
    } else {
        LightWork.cancel(context, RAIN_CHECK_JOB)
    }
}

// Failures wait for the next run instead of retrying, so a rate limit isn't made worse.
@LightJob(RAIN_CHECK_JOB)
val rainCheck: LightJobHandler = { context, _ ->
    runCatching { checkRain(context) }.onFailure { Log.w(TAG, "Rain check failed", it) }
    LightJobResult.Success(outputFilePath = null, message = null)
}

private suspend fun checkRain(context: SealedLightContext) {
    val store = Store(context.dataStore)
    val settings = store.settings.first()
    if (!settings.anyAlerts) return
    val notifications = context.notifications
    if (!notifications.canPostNotifications()) return
    val (lat, lon) = store.findLocation() ?: return
    val nowMs = System.currentTimeMillis()
    val forecast = fetchForecast(lat, lon, nowMs).getOrThrow()
    store.saveForecast(forecast)
    val outlook = outlook(forecast, nowMs, settings.imperial)
    val notice = Notice(outlook.headline, outlook.detail)

    if (!store.alertState().toldWithin(OLD_NEWS_MS, nowMs)) {
        notifications.cancel()
        store.takeTold()
    }

    if (settings.rainAlerts) {
        when (val action = decideRainAlert(nowcast(forecast, nowMs), nowMs, store.alertState(), notice)) {
            is AlertAction.Post -> {
                store.saveTold(Told.Rain)
                notifications.show(action.notice)
                store.saveAlertState(action.state)
            }
            is AlertAction.Save -> store.saveAlertState(action.state)
            is AlertAction.Clear -> {
                notifications.cancel()
                store.takeTold()
                store.saveAlertState(action.state)
            }
            AlertAction.None -> Unit
        }
    }

    val now = LocalDateTime.now(ZoneId.systemDefault())
    if (morningDue(now, settings.morningTime, store.lastMorning())) {
        store.saveLastMorning(now.toLocalDate())
        val state = store.alertState()
        // a rain alert from just now says enough
        if (outlook.rainPossible && !state.toldWithin(ALERT_LEAD_MS, nowMs)) {
            store.saveTold(Told.Morning)
            notifications.show(notice)
            store.saveAlertState(state.copy(toldMs = nowMs))
        }
    }
}

// Only called after canPostNotifications().
@SuppressLint("MissingPermission")
private fun LightNotifications.show(notice: Notice) = post(notice.title, notice.text)

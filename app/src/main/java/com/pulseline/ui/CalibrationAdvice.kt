package com.pulseline.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pulseline.core.BpModel
import com.pulseline.core.CalibrationPlan
import kotlinx.coroutines.delay
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes

fun calibrationAdvice(state: UiState, nowSec: Long): CalibrationPlan.Advice =
    CalibrationPlan.advise(
        cleanPairTimes = state.pairs.filter { it.usable }.map { it.pair.timeSec },
        modelUsable = state.model?.usable == true,
        nowSec = nowSec,
        zone = ZoneId.systemDefault(),
    )

/** Current time in seconds, refreshed every minute so "due" updates while the app is open. */
@Composable
fun rememberNowSec(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) { while (true) { delay(1.minutes); now = System.currentTimeMillis() / 1000 } }
    return now
}

/** Counts calendar days, so 7 AM tomorrow is "tomorrow" however early it is now. */
private fun inDays(dueSec: Long, nowSec: Long): String {
    val days = java.time.temporal.ChronoUnit.DAYS.between(Fmt.date(nowSec), Fmt.date(dueSec))
    return when {
        days <= 0 -> "later today"
        days == 1L -> "tomorrow"
        days < 14 -> "in $days days"
        else -> "in ${days / 7} weeks"
    }
}

fun phaseText(a: CalibrationPlan.Advice): String = when (a.phase) {
    CalibrationPlan.Phase.BUILDING -> {
        val left = (BpModel.MIN_DAYS - a.daysWithReadings).coerceAtLeast(0)
        "Building: readings on ${a.daysWithReadings} of ${BpModel.MIN_DAYS} days. Two readings a day" +
            if (left > 0) " means the model can be tested in $left more day${if (left == 1) "" else "s"}." else " until the model passes its test."
    }
    CalibrationPlan.Phase.CONFIRMING ->
        "Confirming: the model is passing. Two readings every ${CalibrationPlan.CONFIRM_INTERVAL_DAYS} days until you have " +
            "${CalibrationPlan.FULL_DAYS} days (${a.daysWithReadings} so far), then monthly."
    CalibrationPlan.Phase.MAINTAINING ->
        "Fully calibrated: a quick check-in about every ${CalibrationPlan.MAINTAIN_INTERVAL_DAYS / 7} weeks keeps it current."
    CalibrationPlan.Phase.RECHECKING ->
        "The model isn't passing its test, so two readings every ${CalibrationPlan.RECHECK_INTERVAL_DAYS} days at varied times give it more to learn from."
}

/** Shows whether a calibration session is due, and when the next one is. */
@Composable
fun CalibrationAdviceBlock(state: UiState, onCalibrate: () -> Unit, showButton: Boolean = true) {
    val now = rememberNowSec()
    val a = calibrationAdvice(state, now)
    Column {
        if (a.isDue) {
            val remaining = a.readingsThisSession - a.readingsDoneThisSession
            Notice(
                if (a.readingsDoneThisSession > 0)
                    "Session in progress: $remaining more paired reading${if (remaining == 1) "" else "s"} to go."
                else
                    "Calibration due: take ${a.readingsThisSession} paired readings, ideally in the ${a.suggestedSlot.label}.",
                Icons.Rounded.NotificationsActive,
                MaterialTheme.colorScheme.tertiary,
            )
            if (showButton) {
                Spacer(Modifier.height(10.dp))
                Button(onClick = onCalibrate) { Text("Calibrate now") }
            }
        } else {
            Notice(
                "Next calibration ${inDays(a.dueAtSec, now)} (${Fmt.day(Fmt.date(a.dueAtSec))}), ideally in the ${a.suggestedSlot.label}.",
                Icons.Rounded.Event,
            )
            if (showButton) {
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(onClick = onCalibrate) { Text("Calibrate anyway") }
            }
        }
    }
}

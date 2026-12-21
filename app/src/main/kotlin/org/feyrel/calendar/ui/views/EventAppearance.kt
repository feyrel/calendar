package org.feyrel.calendar.ui.views

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.EventOccurrence
import org.feyrel.calendar.ui.theme.ensureReadableAccent
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal fun EventOccurrence.hasEnded(now: Instant, today: LocalDate): Boolean =
    if (allDay) endDateInclusive < today else !endZoned.toInstant().isAfter(now)

// Search displays the stored event's dates. Calendar views use the individual occurrence.
internal fun CalendarEvent.hasEnded(now: Instant, today: LocalDate): Boolean =
    if (allDay) LocalDate.parse(endDateIso) < today else endEpochMillis <= now.toEpochMilli()

@Composable
internal fun pastEventGray(background: Color): Color =
    remember(background) { ensureReadableAccent(Color(0xFF808080), background, minRatio = 4.5f) }

@Composable
internal fun rememberEventClock(): State<Instant> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val time = remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(lifecycle) {
        var firstTick = true
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = Instant.now()
                // The initial composition already sampled this minute. Refresh immediately on resume.
                if (!firstTick || now.truncatedTo(ChronoUnit.MINUTES) != time.value.truncatedTo(ChronoUnit.MINUTES)) {
                    time.value = now
                }
                firstTick = false
                delay(60_000L - Math.floorMod(now.toEpochMilli(), 60_000L))
            }
        }
    }
    return time
}

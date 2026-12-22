package org.feyrel.calendar.ui.views

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import org.feyrel.calendar.ui.icons.Icons
import org.feyrel.calendar.ui.icons.Add
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import org.feyrel.calendar.R
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.EventOccurrence
import org.feyrel.calendar.rememberActiveLocale
import org.feyrel.calendar.ui.capitalizeFirst
import org.feyrel.calendar.ui.formatGutterTime
import org.feyrel.calendar.ui.formatTimeRange
import org.feyrel.calendar.ui.localizedDisplayName
import org.feyrel.calendar.ui.localizedShortLabel
import org.feyrel.calendar.ui.localizedSummary
import org.feyrel.calendar.ui.theme.CalendarTokens
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private const val TIMELINE_PAGER_CENTER = 100_000
private const val TIMELINE_PAGER_COUNT = TIMELINE_PAGER_CENTER * 2 + 1
private const val MINUTES_PER_DAY = 24 * 60
private val DEFAULT_HOUR_HEIGHT = 56.dp
private val MAX_HOUR_HEIGHT = 184.dp
private val TIMELINE_BOTTOM_SPACE = 72.dp
private const val FIT_DAY = 0f
private val TIME_GUTTER_WIDTH = 44.dp
private val TIME_GUTTER_WIDTH_12H = 50.dp

data class PositionedTimelineBlock(
    val occurrence: EventOccurrence,
    val day: LocalDate,
    val startMinute: Int, // 0..1439
    val endMinute: Int,   // 1..1440
    val column: Int,
    val totalColumns: Int,
)

data class TimelineSlot(val date: LocalDate, val startMinute: Int, val endMinute: Int) {
    val startTime: LocalTime get() = LocalTime.ofSecondOfDay(startMinute * 60L)
    val endTime: LocalTime get() = LocalTime.ofSecondOfDay((endMinute % MINUTES_PER_DAY) * 60L)
    val durationMinutes: Int get() = endMinute - startMinute
}

internal fun freeTimelineSlot(
    day: LocalDate,
    minute: Int,
    blocks: List<PositionedTimelineBlock>,
    intervalMinutes: Int = 60,
): TimelineSlot? {
    if (minute !in 0 until MINUTES_PER_DAY) return null
    var start = minute / intervalMinutes * intervalMinutes
    var end = start + intervalMinutes
    for (block in blocks) {
        when {
            minute in block.startMinute until block.endMinute -> return null
            block.endMinute <= minute -> start = maxOf(start, block.endMinute)
            block.startMinute > minute -> end = minOf(end, block.startMinute)
        }
    }
    return TimelineSlot(day, start, end)
}

/**
 * Pure timeline layout algorithm:
 * - Splits timed occurrences cleanly across midnight boundaries.
 * - Groups overlapping events in each day into connected clusters and assigns side-by-side columns
 *   so no overlapping event is ever hidden.
 */
object TimelineLayout {

    fun splitAllDayAndTimed(
        occurrences: List<EventOccurrence>,
        days: List<LocalDate>,
        zone: ZoneId,
    ): Pair<Map<LocalDate, List<EventOccurrence>>, Map<LocalDate, List<PositionedTimelineBlock>>> {
        val allDayByDay = days.associateWith { mutableListOf<EventOccurrence>() }
        val timedByDay = days.associateWith { mutableListOf<Triple<EventOccurrence, Int, Int>>() }
        val dayBounds = days.map { day ->
            Triple(day, day.atStartOfDay(zone).toInstant(), day.plusDays(1).atStartOfDay(zone).toInstant())
        }

        for (occ in occurrences) {
            val isBanner = occ.allDay || ChronoUnit.DAYS.between(occ.startDate, occ.endDateInclusive) >= 2
            if (isBanner) {
                for (day in days) {
                    if (occ.spansDate(day)) allDayByDay[day]?.add(occ)
                }
                continue
            }

            val evStart = occ.startZoned.toInstant()
            val evEnd = occ.endZoned.toInstant()
            for ((day, dayStartInstant, dayEndInstant) in dayBounds) {
                if (!evEnd.isAfter(dayStartInstant) || !evStart.isBefore(dayEndInstant)) continue

                val clippedStart = if (evStart.isBefore(dayStartInstant)) dayStartInstant else evStart
                val clippedEnd = if (evEnd.isAfter(dayEndInstant)) dayEndInstant else evEnd
                val startMin = clippedStart.atZone(zone).toLocalTime().toSecondOfDay() / 60
                val endMinuteOfDay = if (clippedEnd == dayEndInstant) MINUTES_PER_DAY
                    else (clippedEnd.atZone(zone).toLocalTime().toSecondOfDay() + 59) / 60
                val endMin = endMinuteOfDay.coerceIn(startMin + 1, MINUTES_PER_DAY)
                timedByDay[day]?.add(Triple(occ, startMin, endMin))
            }
        }

        val positioned = days.associateWith { day ->
            layoutDayEvents(day, timedByDay[day].orEmpty())
        }
        return allDayByDay to positioned
    }

    fun layoutDayEvents(
        day: LocalDate,
        slices: List<Triple<EventOccurrence, Int, Int>>,
    ): List<PositionedTimelineBlock> {
        if (slices.isEmpty()) return emptyList()
        val sorted = slices.sortedWith(compareBy<Triple<EventOccurrence, Int, Int>> { it.second }.thenByDescending { it.third })

        // Partition into connected overlap clusters
        val clusters = mutableListOf<MutableList<Triple<EventOccurrence, Int, Int>>>()
        var currentCluster = mutableListOf<Triple<EventOccurrence, Int, Int>>()
        var clusterMaxEnd = -1

        for (slice in sorted) {
            if (currentCluster.isEmpty() || slice.second < clusterMaxEnd) {
                currentCluster.add(slice)
                clusterMaxEnd = maxOf(clusterMaxEnd, slice.third)
            } else {
                clusters.add(currentCluster)
                currentCluster = mutableListOf(slice)
                clusterMaxEnd = slice.third
            }
        }
        if (currentCluster.isNotEmpty()) clusters.add(currentCluster)

        val result = mutableListOf<PositionedTimelineBlock>()
        for (cluster in clusters) {
            val columnEndTimes = mutableListOf<Int>()
            val assigned = mutableListOf<Pair<Triple<EventOccurrence, Int, Int>, Int>>()

            for (slice in cluster) {
                var colIdx = columnEndTimes.indexOfFirst { it <= slice.second }
                if (colIdx == -1) {
                    colIdx = columnEndTimes.size
                    columnEndTimes.add(slice.third)
                } else {
                    columnEndTimes[colIdx] = slice.third
                }
                assigned.add(slice to colIdx)
            }
            val totalCols = columnEndTimes.size.coerceAtLeast(1)
            for ((slice, col) in assigned) {
                result.add(
                    PositionedTimelineBlock(
                        occurrence = slice.first,
                        day = day,
                        startMinute = slice.second,
                        endMinute = slice.third,
                        column = col,
                        totalColumns = totalCols,
                    )
                )
            }
        }
        return result
    }
}

private class PinchScrollAnchor {
    var target: Float? = null
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun TimeGridCalendarView(
    dayCount: Int,
    today: LocalDate,
    selectedDate: LocalDate,
    weekStartDay: DayOfWeek,
    events: List<CalendarEvent> = emptyList(),
    calendarsById: Map<String, CalendarAccount>,
    onSelectDate: (LocalDate) -> Unit,
    onCreateAtSlot: (LocalDate, TimelineSlot?) -> Unit,
    onSelectOccurrence: (EventOccurrence) -> Unit,
    todayJumpTick: Int = 0,
    scrollState: ScrollState? = null,
    modifier: Modifier = Modifier,
    now: Instant = Instant.now(),
    zone: ZoneId = ZoneId.systemDefault(),
    nowTime: LocalTime = now.atZone(zone).toLocalTime(),
    headerTrailingContent: (@Composable () -> Unit)? = null,
    isActive: () -> Boolean = { true },
    rangeSource: CalendarRangeSource? = null,
    use24HourTime: Boolean = true,
) {
    val density = LocalDensity.current
    val baseGutterWidth = if (use24HourTime) TIME_GUTTER_WIDTH else TIME_GUTTER_WIDTH_12H
    val timeGutterWidth = maxOf(baseGutterWidth, (baseGutterWidth.value * density.fontScale.coerceIn(1f, 1.45f)).dp)
    val dayCircleSize = (28f * density.fontScale.coerceIn(1f, 1.35f)).dp
    val pageStep = if (dayCount == 1) 1L else 7L
    fun pageAnchorFor(date: LocalDate): LocalDate {
        if (dayCount == 1) return date
        val daysFromWeekStart = (date.dayOfWeek.value - weekStartDay.value + 7) % 7
        return date.minusDays(daysFromWeekStart.toLong())
    }

    val baseAnchor = pageAnchorFor(today)
    val selectedAnchor = pageAnchorFor(selectedDate)
    val selectedWeekday = ChronoUnit.DAYS.between(selectedAnchor, selectedDate).toInt()
    var threeDayOffset by rememberSaveable(weekStartDay) {
        mutableIntStateOf(selectedWeekday.coerceAtMost(4))
    }
    LaunchedEffect(dayCount, selectedWeekday) {
        if (dayCount == 3 && selectedWeekday !in threeDayOffset until threeDayOffset + 3) {
            threeDayOffset = selectedWeekday.coerceAtMost(4)
        }
    }
    val startOffset = if (dayCount == 3) threeDayOffset.toLong() else 0L
    val targetPage = (TIMELINE_PAGER_CENTER +
        ChronoUnit.DAYS.between(baseAnchor, selectedAnchor) / pageStep)
        .coerceIn(0, (TIMELINE_PAGER_COUNT - 1).toLong()).toInt()
    val pagerState = rememberPagerState(initialPage = targetPage) { TIMELINE_PAGER_COUNT }
    var neighborsWarmed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        delay(NEIGHBOR_WARMUP_DELAY_MS)
        neighborsWarmed = true
    }
    val selectDate by rememberUpdatedState(onSelectDate)
    val latestWeekday by rememberUpdatedState(selectedWeekday)

    var previewSlot by remember(dayCount, selectedDate, todayJumpTick) {
        mutableStateOf<TimelineSlot?>(null)
    }
    // Observe tab changes in the pager effect without recomposing the whole time grid.
    LaunchedEffect(pagerState, baseAnchor, pageStep, targetPage, todayJumpTick, isActive) {
        snapshotFlow { isActive() }.collectLatest { active ->
            if (!active) {
                previewSlot = null
                return@collectLatest
            }
            if (pagerState.settledPage != targetPage) pagerState.scrollToPage(targetPage)
            snapshotFlow { pagerState.settledPage }.collect { page ->
                if (page != targetPage && isActive()) {
                    val newAnchor = baseAnchor.plusDays((page - TIMELINE_PAGER_CENTER) * pageStep)
                    selectDate(newAnchor.plusDays(latestWeekday.toLong()))
                }
            }
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { previewSlot = null }
    }

    fun openQuickAdd(slot: TimelineSlot) {
        previewSlot = null
        onSelectDate(slot.date)
        onCreateAtSlot(slot.date, slot)
    }
    val onGridTap by rememberUpdatedState<(LocalDate, Int, Float, List<PositionedTimelineBlock>, Int) -> Unit>(
        { day, minute, horizontalFraction, blocks, intervalMinutes ->
            val tappedSlot = freeTimelineSlot(day, minute, blocks, intervalMinutes)
            if (tappedSlot != null) {
                if (previewSlot == tappedSlot) openQuickAdd(tappedSlot) else previewSlot = tappedSlot
            } else {
                previewSlot = null
                blocks.firstOrNull { block ->
                    minute in block.startMinute until block.endMinute &&
                        (horizontalFraction * block.totalColumns).toInt() == block.column
                }?.let { onSelectOccurrence(it.occurrence) }
            }
        },
    )

    val context = LocalContext.current
    val locale = rememberActiveLocale()
    val rangeFmt = remember(locale) { DateTimeFormatter.ofPattern("d MMM", locale) }
    val rangeYearFmt = remember(locale) { DateTimeFormatter.ofPattern("d MMM yyyy", locale) }
    val dayTitleFmt = remember(locale) { DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", locale) }
    val dayHeaderA11yFmt = remember(locale) { DateTimeFormatter.ofPattern("EEEE d MMM", locale) }
    val todayLabel = stringResource(R.string.label_today)
    val selectedLabel = stringResource(R.string.label_selected)
    val pastEventLabel = stringResource(R.string.label_past_event)
    val openEventLabel = stringResource(R.string.timeline_open_event)

    val initialScrollY = remember(density) { with(density) { (DEFAULT_HOUR_HEIGHT * 7).roundToPx() } }
    val effectiveScrollState = scrollState ?: rememberScrollState(initial = initialScrollY)
    var zoomedHourHeight by rememberSaveable { mutableFloatStateOf(DEFAULT_HOUR_HEIGHT.value) }
    val requestedScroll = remember { PinchScrollAnchor() }
    val colors = MaterialTheme.colorScheme
    val gridLineColor = colors.outlineVariant
    val pastAccent = pastEventGray(colors.background)
    val pastFill = pastAccent.copy(alpha = 0.14f)
    val pastText = pastEventGray(pastFill.compositeOver(colors.background))
    val gutterTextMeasurer = rememberTextMeasurer(cacheSize = 96)
    val gutterTextStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp)
    val gutterColor = colors.onSurfaceVariant
    val compactEventTextStyle = MaterialTheme.typography.bodySmall.copy(
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.Both,
        ),
    )

    Column(modifier = modifier.fillMaxSize()) {
        // Compact informational range header + optional trailing mode pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = CalendarTokens.ScreenHorizontalPadding,
                    end = CalendarTokens.ScreenHorizontalPadding,
                    top = 10.dp,
                    bottom = 6.dp,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimelineRangeHeading(
                pagerState = pagerState,
                baseAnchor = baseAnchor,
                pageStep = pageStep,
                startOffset = startOffset,
                dayCount = dayCount,
                dayTitleFmt = dayTitleFmt,
                rangeFmt = rangeFmt,
                rangeYearFmt = rangeYearFmt,
                locale = locale,
                modifier = Modifier.weight(1f, fill = false),
            )
            headerTrailingContent?.invoke()
        }

        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = if (neighborsWarmed) 1 else 0,
            modifier = Modifier.weight(1f).testTag("time_grid_pager"),
        ) { page ->
            val pStart = baseAnchor.plusDays((page - TIMELINE_PAGER_CENTER) * pageStep + startOffset)
            val days = remember(pStart, dayCount) { List(dayCount) { pStart.plusDays(it.toLong()) } }

            val pageEvents = eventsForPage(
                rangeSource, events, pStart.minusDays(1), pStart.plusDays(dayCount.toLong()), zone,
            )
            val projection = if (pageEvents == null) null else {
                val cachedProjection = EventProjectionCache.peekTimelinePage(pageEvents, pStart, dayCount, zone)
                rememberCalendarProjection(
                    pageEvents, pStart, dayCount, zone,
                    cached = cachedProjection,
                    retainKey = Triple(pStart, dayCount, zone),
                ) {
                    EventProjectionCache.getOrComputeTimelinePage(pageEvents, pStart, dayCount, zone)
                }
            }
            val isSettledPage by remember(page, pagerState) {
                derivedStateOf { page == pagerState.settledPage }
            }
            val pageAccessibility = if (isSettledPage) Modifier
                else Modifier.clearAndSetSemantics { invisibleToUser() }
            var allDayExpanded by remember(pStart, dayCount) { mutableStateOf(false) }
            Column(modifier = Modifier.fillMaxSize().then(pageAccessibility)) {
                if (dayCount > 1) {
                    // Day column header strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Spacer(Modifier.width(timeGutterWidth))
                        days.forEach { day ->
                            val isToday = day == today
                            val isSelected = day == (previewSlot?.date ?: selectedDate)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .combinedClickable(
                                        onClick = {
                                            previewSlot = null
                                            onSelectDate(day)
                                        },
                                        onLongClick = {
                                            onSelectDate(day)
                                            onCreateAtSlot(day, null)
                                        },
                                    )
                                    .padding(vertical = 4.dp)
                                    .semantics {
                                        contentDescription = buildString {
                                            append(day.format(dayHeaderA11yFmt).capitalizeFirst(locale))
                                            if (isToday) append(", $todayLabel")
                                            if (isSelected) append(", $selectedLabel")
                                        }
                                    },
                            ) {
                                Text(
                                    text = day.dayOfWeek.localizedShortLabel(locale),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                                Spacer(Modifier.height(2.dp))
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(dayCircleSize)
                                        .clip(CircleShape)
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent
                                        )
                                        .then(
                                            if (isToday && !isSelected) {
                                                Modifier.border(1.25.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                            } else Modifier
                                        ),
                                ) {
                                    Text(
                                        text = day.dayOfMonth.toString(),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = when {
                                            isToday && isSelected -> FontWeight.Bold
                                            isToday || isSelected -> FontWeight.SemiBold
                                            else -> FontWeight.Normal
                                        },
                                        color = when {
                                            isSelected -> colors.onPrimary
                                            isToday || day.dayOfWeek.isWeekend -> colors.primary
                                            else -> colors.onSurface
                                        },
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }

                // Empty time slots become interactive once their event hit targets are known.
                if (projection == null) return@Column
                val allDayByDay = projection.allDayByDay
                val positionedByDay = projection.positionedByDay
                // All-day / multi-day strip
                if (projection.hasAnyAllDay) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 3.dp, bottom = 3.dp, end = 4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier.width(timeGutterWidth),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.label_all_short),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp,
                            )
                        }
                        days.forEach { day ->
                            val dayAllDays = allDayByDay[day].orEmpty()
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 1.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                val visibleAllDays = if (allDayExpanded) dayAllDays else dayAllDays.take(2)
                                visibleAllDays.forEach { occ ->
                                    val isPast = occ.hasEnded(now, today)
                                    val accent = if (isPast) pastAccent
                                        else Color(calendarsById[occ.event.calendarId]?.colorArgb ?: 0xFF7AA2F7)
                                    val foreground = if (isPast) pastText else colors.onSurface
                                    Text(
                                        text = occ.title,
                                        fontSize = 10.sp,
                                        lineHeight = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = foreground,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(if (isPast) pastFill else accent.copy(alpha = 0.24f))
                                            .border(0.75.dp, accent.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                                            .clickable { onSelectOccurrence(occ) }
                                            .padding(horizontal = 3.dp, vertical = 2.dp)
                                            .semantics {
                                                if (isPast) stateDescription = pastEventLabel
                                                contentDescription = buildString {
                                                    append(context.getString(R.string.timeline_all_day_cd, occ.title, day.format(rangeFmt)))
                                                    if (occ.reminders.isNotEmpty()) {
                                                        append(", ")
                                                        append(context.getString(R.string.agenda_reminders_cd, occ.reminders.localizedSummary(context)))
                                                    }
                                                }
                                            },
                                    )
                                }
                                if (dayAllDays.size > 2) {
                                    Text(
                                        text = if (allDayExpanded) "−" else "+${dayAllDays.size - 2}",
                                        fontSize = 9.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .clickable { allDayExpanded = !allDayExpanded }
                                            .padding(horizontal = 3.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().testTag("timeline_viewport")) {
                    val bottomSpace = minOf(TIMELINE_BOTTOM_SPACE, maxHeight / 4)
                    // Use whole pixels so the complete day fits without a residual scroll range.
                    val fitHeightPx = with(density) { maxHeight.roundToPx() - bottomSpace.roundToPx() }
                    val fitHourHeight = with(density) { (fitHeightPx / 24f).coerceAtLeast(1f).toDp() }
                    val maxHourHeight = maxOf(MAX_HOUR_HEIGHT, fitHourHeight)
                    val hourHeight = if (zoomedHourHeight == FIT_DAY) fitHourHeight
                        else zoomedHourHeight.dp.coerceIn(fitHourHeight, maxHourHeight)
                    val hourHeightPx = with(density) { hourHeight.toPx() }
                    val intervalMinutes = timelineIntervalMinutes(hourHeight)
                    val onPinch by rememberUpdatedState<(Float, Float, Float) -> Unit>(
                        { zoom, previousY, currentY ->
                            val oldHeight = if (zoomedHourHeight == FIT_DAY) fitHourHeight
                                else zoomedHourHeight.dp.coerceIn(fitHourHeight, maxHourHeight)
                            val newHeight = (oldHeight * zoom).coerceIn(fitHourHeight, maxHourHeight)
                            val oldScroll = requestedScroll.target ?: effectiveScrollState.value.toFloat()
                            val focusedHour = with(density) { (oldScroll + previousY) / oldHeight.toPx() }
                            requestedScroll.target = if (newHeight == fitHourHeight) 0f
                                else with(density) { focusedHour * newHeight.toPx() - currentY }
                            if (newHeight != oldHeight) previewSlot = null
                            zoomedHourHeight = if (newHeight == fitHourHeight) FIT_DAY else newHeight.value
                        },
                    )
                    Box(
                        Modifier
                            .fillMaxSize()
                            .timelinePinch { zoom, previousY, currentY -> onPinch(zoom, previousY, currentY) }
                            .layout { measurable, constraints ->
                                val grid = measurable.measure(constraints)
                                // The scroller has measured its new range before applying the pinch anchor.
                                requestedScroll.target?.takeIf { page == pagerState.currentPage }?.let { target ->
                                    effectiveScrollState.dispatchRawDelta(target - effectiveScrollState.value)
                                    requestedScroll.target = null
                                }
                                layout(grid.width, grid.height) { grid.placeRelative(0, 0) }
                            }
                            .verticalScroll(effectiveScrollState)
                            .padding(bottom = bottomSpace),
                    ) {
                        val totalHeight = hourHeight * 24
                        val gutterLabels = remember(intervalMinutes, use24HourTime, locale) {
                            (0 until MINUTES_PER_DAY step intervalMinutes).map { minute ->
                                minute to formatGutterTime(LocalTime.ofSecondOfDay(minute * 60L), use24HourTime, locale)
                            }
                        }
                        val measuredGutterLabels = remember(gutterTextMeasurer, gutterLabels, gutterTextStyle) {
                            gutterLabels.map { (minute, label) ->
                                minute to gutterTextMeasurer.measure(AnnotatedString(label), style = gutterTextStyle, maxLines = 1)
                            }
                        }
                        val gutterSemanticTexts = remember(gutterLabels) {
                            gutterLabels.map { AnnotatedString(it.second) }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(totalHeight)
                                .padding(end = 4.dp),
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .width(timeGutterWidth)
                                    .fillMaxHeight()
                                    .semantics { this[SemanticsProperties.Text] = gutterSemanticTexts },
                            ) {
                                val rightPad = 6.dp.toPx()
                                for ((minute, layoutResult) in measuredGutterLabels) {
                                    val y = minute / 60f * hourHeightPx
                                    drawText(
                                        layoutResult,
                                        color = gutterColor,
                                        topLeft = Offset(size.width - rightPad - layoutResult.size.width, y),
                                    )
                                }
                            }

                            // Single Canvas draws all horizontal hour rules & vertical column separators
                            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val stroke = 1.dp.toPx()
                                    for (minute in 0 until MINUTES_PER_DAY step intervalMinutes) {
                                        val y = minute / 60f * hourHeightPx
                                        drawLine(
                                            color = gridLineColor,
                                            start = Offset(0f, y),
                                            end = Offset(size.width, y),
                                            strokeWidth = stroke,
                                        )
                                    }
                                    val colW = size.width / dayCount
                                    for (c in 0..dayCount) {
                                        val x = c * colW
                                        drawLine(
                                            color = gridLineColor,
                                            start = Offset(x, 0f),
                                            end = Offset(x, size.height),
                                            strokeWidth = stroke,
                                        )
                                    }
                                }

                                Row(modifier = Modifier.fillMaxSize()) {
                                    val latestHourHeightPx by rememberUpdatedState(hourHeightPx)
                                    val latestIntervalMinutes by rememberUpdatedState(intervalMinutes)
                                    val createEventActionLabel = stringResource(R.string.fab_quick_add)
                                    days.forEach { day ->
                                        val isToday = day == today
                                        val blocks = positionedByDay[day].orEmpty()
                                        val latestBlocks by rememberUpdatedState(blocks)
                                        BoxWithConstraints(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .pointerInput(day) {
                                                    detectTapGestures(
                                                        onTap = { pos ->
                                                            val minute = (pos.y * 60 / latestHourHeightPx).toInt()
                                                            onGridTap(day, minute, pos.x / size.width, latestBlocks, latestIntervalMinutes)
                                                        },
                                                    )
                                                }
                                                .semantics {
                                                    val countText = context.resources.getQuantityString(
                                                        R.plurals.timeline_timed_event_count,
                                                        blocks.size,
                                                        blocks.size,
                                                    )
                                                    contentDescription = context.getString(
                                                        R.string.timeline_column_a11y,
                                                        day.format(rangeFmt),
                                                        countText,
                                                    )
                                                    customActions = listOf(
                                                        CustomAccessibilityAction(createEventActionLabel) {
                                                            onSelectDate(day)
                                                            onCreateAtSlot(day, null)
                                                            true
                                                        }
                                                    )
                                                },
                                        ) {
                                            val colWidth = maxWidth

                                            // Timed event blocks positioned by startMinute & duration
                                            blocks.forEach { block ->
                                                val topDp = hourHeight * (block.startMinute / 60f)
                                                val heightDp = hourHeight * ((block.endMinute - block.startMinute) / 60f)
                                                val slotW = colWidth / block.totalColumns
                                                val leftDp = slotW * block.column
                                                val isPast = block.occurrence.hasEnded(now, today)
                                                val accent = if (isPast) pastAccent
                                                    else Color(calendarsById[block.occurrence.event.calendarId]?.colorArgb ?: 0xFF7AA2F7)
                                                val foreground = if (isPast) pastText else colors.onSurface
                                                val metadataColor = if (isPast) pastText else colors.onSurfaceVariant
                                                val calName = calendarsById[block.occurrence.event.calendarId]?.localizedDisplayName(context)
                                                val timeDesc = formatTimeRange(block.occurrence.startZoned, block.occurrence.endZoned, use24HourTime, locale = locale)
                                                val blockStyle = timelineBlockStyle(
                                                    heightDp = heightDp.value,
                                                    dayCount = dayCount,
                                                    fontScale = density.fontScale,
                                                )
                                                val horizontalPadding = if (slotW < 30.dp) 2.dp else 3.dp

                                                Box(
                                                    contentAlignment = if (blockStyle.centerVertically) Alignment.CenterStart else Alignment.TopStart,
                                                    modifier = Modifier
                                                        .offset(x = leftDp + 1.dp, y = topDp)
                                                        .width((slotW - 2.dp).coerceAtLeast(12.dp))
                                                        .height(heightDp)
                                                        .clip(RoundedCornerShape(5.dp))
                                                        .background(if (isPast) pastFill else accent.copy(alpha = 0.25f))
                                                        .border(blockStyle.borderWidthDp.dp, accent.copy(alpha = 0.85f), RoundedCornerShape(5.dp))
                                                        .padding(
                                                            horizontal = horizontalPadding,
                                                            vertical = blockStyle.verticalPaddingDp.dp,
                                                        )
                                                        .semantics(mergeDescendants = true) {
                                                            if (isPast) stateDescription = pastEventLabel
                                                            onClick(label = openEventLabel) {
                                                                previewSlot = null
                                                                onSelectOccurrence(block.occurrence)
                                                                true
                                                            }
                                                            contentDescription = buildString {
                                                                append("${block.occurrence.title}, $timeDesc")
                                                                calName?.let { append(", $it") }
                                                                if (block.occurrence.reminders.isNotEmpty()) {
                                                                    append(", ")
                                                                    append(
                                                                        context.getString(
                                                                            R.string.agenda_reminders_cd,
                                                                            block.occurrence.reminders.localizedSummary(context),
                                                                        )
                                                                    )
                                                                }
                                                            }
                                                        },
                                                ) {
                                                    if (blockStyle.showTitle) {
                                                        Column {
                                                            Text(
                                                                text = block.occurrence.title,
                                                                style = compactEventTextStyle.copy(
                                                                    fontSize = blockStyle.titleFontSizeSp.sp,
                                                                    lineHeight = blockStyle.titleLineHeightSp.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                ),
                                                                color = foreground,
                                                                maxLines = blockStyle.titleMaxLines,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                            if (blockStyle.showTime) {
                                                                Text(
                                                                    text = timeDesc,
                                                                    style = compactEventTextStyle.copy(
                                                                        fontSize = blockStyle.timeFontSizeSp.sp,
                                                                        lineHeight = blockStyle.timeLineHeightSp.sp,
                                                                    ),
                                                                    color = metadataColor,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis,
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            previewSlot?.takeIf { it.date == day }?.let { slot ->
                                                SlotPreview(slot, hourHeight, use24HourTime, onClick = { openQuickAdd(slot) })
                                            }

                                            // Current-time indicator line on today's column
                                            if (isToday) {
                                                val nowMinutes = nowTime.hour * 60 + nowTime.minute
                                                val nowY = hourHeight * (nowMinutes / 60f)
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier
                                                        .offset(y = nowY - 3.dp)
                                                        .fillMaxWidth(),
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(6.dp)
                                                            .clip(CircleShape)
                                                            .background(MaterialTheme.colorScheme.error)
                                                    )
                                                    Box(
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .height(1.5.dp)
                                                            .background(MaterialTheme.colorScheme.error)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun timelineIntervalMinutes(hourHeight: Dp): Int = when {
    hourHeight >= 120.dp -> 15
    hourHeight >= 72.dp -> 30
    hourHeight >= 38.dp -> 60
    hourHeight >= 20.dp -> 120
    else -> 180
}

private fun Modifier.timelinePinch(onPinch: (Float, Float, Float) -> Unit): Modifier =
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var pinching = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } >= 2) pinching = true
                if (pinching) {
                    if (event.changes.count { it.pressed && it.previousPressed } >= 2) {
                        onPinch(
                            event.calculateZoom(),
                            event.calculateCentroid(useCurrent = false).y,
                            event.calculateCentroid().y,
                        )
                    }
                    // Capture only multi-touch gestures so one finger can still scroll, page, or tap.
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }

@Composable
private fun SlotPreview(slot: TimelineSlot, hourHeight: Dp, use24HourTime: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(5.dp)
    val colors = MaterialTheme.colorScheme
    val locale = rememberActiveLocale()
    val timeRange = formatTimeRange(slot.startTime, slot.endTime, use24HourTime, locale = locale)
    val slotCd = stringResource(R.string.timeline_selected_slot_cd, timeRange)
    val createLabel = stringResource(R.string.timeline_create_event)
    Box(
        modifier = Modifier
            .offset(y = hourHeight * (slot.startMinute / 60f))
            .fillMaxWidth()
            .height(hourHeight * (slot.durationMinutes / 60f))
            .padding(horizontal = 1.dp)
            .clip(shape)
            .background(colors.primary)
            .semantics {
                contentDescription = slotCd
                onClick(label = createLabel) {
                    onClick()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Add, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(20.dp))
    }
}

internal data class TimelineBlockStyle(
    val showTitle: Boolean,
    val titleFontSizeSp: Float,
    val titleLineHeightSp: Float,
    val titleMaxLines: Int,
    val showTime: Boolean,
    val timeFontSizeSp: Float,
    val timeLineHeightSp: Float,
    val verticalPaddingDp: Float,
    val borderWidthDp: Float,
    val centerVertically: Boolean,
)

internal fun timelineBlockStyle(
    heightDp: Float,
    dayCount: Int,
    fontScale: Float = 1f,
): TimelineBlockStyle {
    val safeFontScale = fontScale.coerceAtLeast(0.5f)
    val isWide = dayCount <= 3
    val baseTitleSp = if (isWide) 12f else 10f
    val baseTitleLineSp = if (isWide) 14f else 12f
    val baseTimeSp = if (isWide) 10f else 9f
    val baseTimeLineSp = if (isWide) 12f else 11f
    val lineHeightRatio = baseTitleLineSp / baseTitleSp

    val borderWidthDp = if (heightDp < 12f) 0.5f else 0.75f
    val verticalPaddingDp = when {
        heightDp >= 24f -> 2f
        heightDp <= 14f -> 0f
        else -> ((heightDp - 14f) / 10f) * 2f
    }
    val availableHeightDp = (heightDp - verticalPaddingDp * 2f - borderWidthDp * 2f).coerceAtLeast(0f)

    val minTitleLineDp = 7.5f
    if (availableHeightDp < minTitleLineDp) {
        return TimelineBlockStyle(
            showTitle = false,
            titleFontSizeSp = 0f,
            titleLineHeightSp = 0f,
            titleMaxLines = 0,
            showTime = false,
            timeFontSizeSp = baseTimeSp,
            timeLineHeightSp = baseTimeLineSp,
            verticalPaddingDp = verticalPaddingDp,
            borderWidthDp = borderWidthDp,
            centerVertically = true,
        )
    }

    val baseTitleLineDp = baseTitleLineSp * safeFontScale
    val baseTimeLineDp = baseTimeLineSp * safeFontScale

    val titleFontSizeSp: Float
    val titleLineHeightSp: Float
    val actualTitleLineDp: Float
    if (availableHeightDp >= baseTitleLineDp) {
        titleFontSizeSp = baseTitleSp
        titleLineHeightSp = baseTitleLineSp
        actualTitleLineDp = baseTitleLineDp
    } else {
        actualTitleLineDp = availableHeightDp
        titleLineHeightSp = actualTitleLineDp / safeFontScale
        titleFontSizeSp = (titleLineHeightSp / lineHeightRatio).coerceAtLeast(6f / safeFontScale)
    }

    val showTime = availableHeightDp >= baseTitleLineDp + baseTimeLineDp
    val remainingForTitleDp = if (showTime) availableHeightDp - baseTimeLineDp else availableHeightDp
    val titleMaxLines = (remainingForTitleDp / actualTitleLineDp).toInt().coerceIn(1, 3)

    val centerVertically = !showTime && titleMaxLines == 1

    return TimelineBlockStyle(
        showTitle = true,
        titleFontSizeSp = titleFontSizeSp,
        titleLineHeightSp = titleLineHeightSp,
        titleMaxLines = titleMaxLines,
        showTime = showTime,
        timeFontSizeSp = baseTimeSp,
        timeLineHeightSp = baseTimeLineSp,
        verticalPaddingDp = verticalPaddingDp,
        borderWidthDp = borderWidthDp,
        centerVertically = centerVertically,
    )
}

@Composable
private fun TimelineRangeHeading(
    pagerState: androidx.compose.foundation.pager.PagerState,
    baseAnchor: LocalDate,
    pageStep: Long,
    startOffset: Long,
    dayCount: Int,
    dayTitleFmt: DateTimeFormatter,
    rangeFmt: DateTimeFormatter,
    rangeYearFmt: DateTimeFormatter,
    locale: java.util.Locale,
    modifier: Modifier = Modifier,
) {
    val displayedStart = baseAnchor.plusDays((pagerState.currentPage - TIMELINE_PAGER_CENTER) * pageStep + startOffset)
    val displayedEnd = displayedStart.plusDays((dayCount - 1).toLong())
    val colors = MaterialTheme.colorScheme
    Text(
        text = if (dayCount == 1) {
            AnnotatedString(displayedStart.format(dayTitleFmt).capitalizeFirst(locale))
        } else buildAnnotatedString {
            appendDateWithWeekendHighlight(displayedStart, rangeFmt, colors.primary)
            append(" – ")
            appendDateWithWeekendHighlight(displayedEnd, rangeYearFmt, colors.primary)
        },
        style = MaterialTheme.typography.titleLarge,
        fontSize = 20.sp,
        fontWeight = FontWeight.SemiBold,
        color = colors.onBackground,
        maxLines = if (dayCount == 1) 2 else 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

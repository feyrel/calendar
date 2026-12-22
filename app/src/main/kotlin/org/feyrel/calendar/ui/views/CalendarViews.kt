package org.feyrel.calendar.ui.views

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import org.feyrel.calendar.ui.icons.Icons
import org.feyrel.calendar.ui.icons.Notifications
import org.feyrel.calendar.ui.icons.Repeat
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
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
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.annotation.StringRes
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.util.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.feyrel.calendar.R
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.EventOccurrence
import org.feyrel.calendar.model.RecurrenceEngine
import org.feyrel.calendar.model.RecurrenceExceptionType
import org.feyrel.calendar.model.ReminderSpec
import org.feyrel.calendar.rememberActiveLocale
import org.feyrel.calendar.ui.capitalizeFirst
import org.feyrel.calendar.ui.formatTimeRange
import org.feyrel.calendar.ui.localizedDisplayName
import org.feyrel.calendar.ui.localizedLabel
import org.feyrel.calendar.ui.localizedShortLabel
import org.feyrel.calendar.ui.localizedSummary
import org.feyrel.calendar.ui.theme.CalendarTokens
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

private const val PAGER_CENTER = 5_000
private const val PAGER_COUNT = PAGER_CENTER * 2 + 1

// Time after the first frame before the launch month's swipe destinations are composed.
internal const val NEIGHBOR_WARMUP_DELAY_MS = 600L

// Keep the grid's short, gesture-driven settle visible on devices with animator scale zero.
private object MonthResizeDurationScale : MotionDurationScale {
    override val scaleFactor = 1f
}

private val MONTH_WEEK_HEIGHT = 48.dp
private val MONTH_FLING_VELOCITY = 240.dp
private const val MONTH_GRID_ROWS = 6

private data class MonthGridHeights(val strip: Float, val standard: Float) {
    fun heightAt(progress: Float): Float = lerp(strip, standard, progress)

    fun progressAt(height: Float): Float = (height - strip) / (standard - strip)
}

private fun monthResizeStep(distance: Float, velocity: Float, dragThreshold: Float, flingThreshold: Float): Int =
    when {
        velocity >= flingThreshold -> 1
        velocity <= -flingThreshold -> -1
        distance >= dragThreshold -> 1
        distance <= -dragThreshold -> -1
        else -> 0
    }

private fun Modifier.recordShortVerticalSwipes(releaseVelocity: MutableFloatState): Modifier = pointerInput(releaseVelocity) {
    awaitEachGesture {
        // The drag velocity tracker can miss short swipes with very few move samples.
        // Observe the original down and up before either scrollable handles the release.
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        releaseVelocity.floatValue = 0f
        var up = down
        while (up.pressed) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull()
            if (change == null || change.id != down.id) return@awaitEachGesture
            up = change
        }
        val duration = up.uptimeMillis - down.uptimeMillis
        val travel = up.position - down.position
        if (duration in 1L..150L && abs(travel.y) > abs(travel.x)) {
            releaseVelocity.floatValue = travel.y * 1_000f / duration
        }
    }
}

enum class MonthGridSize(val handleLabel: String, @StringRes val handleLabelRes: Int) {
    WEEK_STRIP("Expand month grid", R.string.month_expand_grid),
    MONTH("Collapse month grid to week strip", R.string.month_collapse_grid),
    // Keep the enum entry so saved activity state from older versions can still deserialize.
    @Deprecated("The oversized grid has been removed. Use MONTH.")
    LARGE_MONTH("Collapse month grid to week strip", R.string.month_collapse_grid),
}

private val MonthGridSize.expansionProgress: Float
    get() = if (this == MonthGridSize.WEEK_STRIP) 0f else 1f

private val MonthGridSize.toggled: MonthGridSize
    get() = if (this == MonthGridSize.WEEK_STRIP) MonthGridSize.MONTH else MonthGridSize.WEEK_STRIP

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun MonthCalendarView(
    today: LocalDate,
    selectedDate: LocalDate,
    weekStartDay: DayOfWeek,
    events: List<CalendarEvent> = emptyList(),
    calendarsById: Map<String, CalendarAccount>,
    onSelectDate: (LocalDate) -> Unit,
    onLongPressDate: (LocalDate) -> Unit,
    onSelectOccurrence: (EventOccurrence) -> Unit,
    todayJumpTick: Int = 0,
    agendaListState: LazyListState? = null,
    monthOpenTick: Int = 0,
    now: Instant = Instant.now(),
    gridSize: MonthGridSize? = null,
    onGridSizeChange: ((MonthGridSize) -> Unit)? = null,
    agendaLoader: (List<CalendarEvent>, LocalDate, LocalDate, ZoneId) -> List<AgendaDaySection> =
        EventProjectionCache::getOrComputeAgendaSections,
    modifier: Modifier = Modifier,
    rangeSource: CalendarRangeSource? = null,
    use24HourTime: Boolean = true,
    showPastEvents: Boolean = true,
) {
    val density = LocalDensity.current
    val dateTextMeasurer = rememberTextMeasurer(cacheSize = 96)

    var internalSize by rememberSaveable { mutableStateOf(MonthGridSize.MONTH) }
    val effectiveSize = if ((gridSize ?: internalSize) == MonthGridSize.WEEK_STRIP) {
        MonthGridSize.WEEK_STRIP
    } else MonthGridSize.MONTH
    val setGridSize: (MonthGridSize) -> Unit = onGridSizeChange ?: { internalSize = it }
    val latestGridSize by rememberUpdatedState(effectiveSize)
    val latestSetGridSize by rememberUpdatedState(setGridSize)
    val latestSelectedDate by rememberUpdatedState(selectedDate)
    val latestOnSelectDate by rememberUpdatedState(onSelectDate)
    val latestOnLongPressDate by rememberUpdatedState(onLongPressDate)
    val onCellClick: (LocalDate) -> Unit = remember {
        { cellDate ->
            if (cellDate == latestSelectedDate) latestOnLongPressDate(cellDate)
            else latestOnSelectDate(cellDate)
        }
    }
    val onCellLongClick: (LocalDate) -> Unit = remember {
        { cellDate ->
            latestOnSelectDate(cellDate)
            latestOnLongPressDate(cellDate)
        }
    }

    val animatedProgress = remember { Animatable(effectiveSize.expansionProgress) }
    var draggedProgress by remember { mutableStateOf<Float?>(null) }
    var resizeDragging by remember { mutableStateOf(false) }
    var dragRevision by remember { mutableIntStateOf(0) }
    var releaseCount by remember { mutableIntStateOf(0) }
    var fastRelease by remember { mutableStateOf(false) }
    LaunchedEffect(effectiveSize, releaseCount) {
        if (resizeDragging) return@LaunchedEffect
        val revision = dragRevision
        val settleQuickly = fastRelease
        fastRelease = false
        draggedProgress?.let {
            animatedProgress.snapTo(it)
            if (revision != dragRevision) return@LaunchedEffect
            draggedProgress = null
        }
        val target = effectiveSize.expansionProgress
        if (animatedProgress.value != target) {
            val scale = coroutineContext[MotionDurationScale]
            val spec = if (settleQuickly) tween<Float>(110, easing = LinearOutSlowInEasing) else tween(210)
            withContext(if (scale == null || scale.scaleFactor == 0f) MonthResizeDurationScale else scale) {
                animatedProgress.animateTo(target, spec)
            }
        }
    }
    val progress = remember { { draggedProgress ?: animatedProgress.value } }
    val beginGridDrag: () -> Unit = remember {
        {
            resizeDragging = true
            dragRevision++
        }
    }
    val settleGrid: (MonthGridSize, Boolean) -> Unit = remember {
        { size, isFlick ->
            resizeDragging = false
            fastRelease = isFlick
            latestSetGridSize(size)
            releaseCount++
        }
    }
    val stripOnly by remember { derivedStateOf { progress() <= 0.001f } }

    val baseMonth = remember(today) { YearMonth.from(today) }
    val targetMonthPage = remember(baseMonth, selectedDate) {
        val diff = ChronoUnit.MONTHS.between(baseMonth, YearMonth.from(selectedDate))
        (PAGER_CENTER + diff).toInt().coerceIn(0, PAGER_COUNT - 1)
    }
    val monthPagerState = rememberPagerState(initialPage = targetMonthPage, pageCount = { PAGER_COUNT })
    // Launch draws the visible month on its own. Composing a page mid-gesture stalls the swipe for
    // its whole duration, so build the neighbors once the first frame and the initial data are in.
    var neighborsWarmed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        delay(NEIGHBOR_WARMUP_DELAY_MS)
        neighborsWarmed = true
    }

    LaunchedEffect(baseMonth, selectedDate, todayJumpTick, monthOpenTick) {
        if (monthPagerState.currentPage != targetMonthPage || monthPagerState.isScrollInProgress) {
            monthPagerState.scrollToPage(targetMonthPage)
        }
    }

    val orderedDays = remember(weekStartDay) {
        List(7) { offset -> weekStartDay.plus(offset.toLong()) }
    }

    // Continuous chronological agenda state (preserves scroll across tab switches when hoisted)
    var retryTick by remember { mutableIntStateOf(0) }
    val effectiveAgendaListState = agendaListState ?: rememberLazyListState()

    var lastAnchoredDate by rememberSaveable { mutableStateOf(selectedDate.toString()) }
    var lastHandledTodayTick by rememberSaveable { mutableIntStateOf(todayJumpTick) }
    LaunchedEffect(selectedDate, todayJumpTick) {
        val dateChanged = lastAnchoredDate != selectedDate.toString()
        val todayTriggered = lastHandledTodayTick != todayJumpTick
        if (dateChanged || todayTriggered) {
            lastAnchoredDate = selectedDate.toString()
            lastHandledTodayTick = todayJumpTick
            effectiveAgendaListState.scrollToItem(0)
        }
    }

    val gestureThreshold = with(density) { 32.dp.toPx() }
    val flingThreshold = with(density) { MONTH_FLING_VELOCITY.toPx() }
    val shortSwipeVelocity = remember { mutableFloatStateOf(0f) }
    fun releaseVelocity(tracked: Float): Float = if (abs(tracked) >= flingThreshold) tracked else shortSwipeVelocity.floatValue
    val toggleGrid = { setGridSize(effectiveSize.toggled) }
    Box(modifier.fillMaxSize()) {
        val stripPx = with(density) { MONTH_WEEK_HEIGHT.roundToPx().toFloat() }
        val heights = MonthGridHeights(stripPx, stripPx * MONTH_GRID_ROWS)

        val agendaNestedScroll = remember(heights, gestureThreshold, flingThreshold, effectiveAgendaListState) {
            object : NestedScrollConnection {
                private var dragStartSize: MonthGridSize? = null
                private var dragStartHeight = 0f

                private fun resizeBy(delta: Float): Offset {
                    val current = heights.heightAt(progress())
                    val next = (current + delta).coerceIn(heights.strip, heights.standard)
                    if (next != current) {
                        if (dragStartSize == null) {
                            beginGridDrag()
                            dragStartSize = latestGridSize
                            dragStartHeight = current
                        }
                        draggedProgress = heights.progressAt(next)
                    }
                    return Offset(0f, next - current)
                }

                private fun canExpand(): Boolean = !effectiveAgendaListState.canScrollBackward &&
                    (dragStartSize != null || latestGridSize == MonthGridSize.WEEK_STRIP)

                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput || abs(available.x) > abs(available.y)) return Offset.Zero
                    val canCollapse = dragStartSize != null || latestGridSize != MonthGridSize.WEEK_STRIP
                    return when {
                        available.y < 0 && canCollapse -> resizeBy(available.y)
                        available.y > 0 && canExpand() -> resizeBy(available.y)
                        else -> Offset.Zero
                    }
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    // A downward drag can reach the top partway through a single scroll delta.
                    return if (source == NestedScrollSource.UserInput && available.y > 0 && canExpand()) {
                        resizeBy(available.y)
                    } else Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    val start = dragStartSize ?: return Velocity.Zero
                    dragStartSize = null
                    val height = heights.heightAt(progress())
                    val direction = if (start == MonthGridSize.WEEK_STRIP) 1 else -1
                    val neighbor = start.toggled
                    val neighborHeight = heights.heightAt(neighbor.expansionProgress)
                    val velocity = releaseVelocity(available.y)
                    val step = monthResizeStep(height - dragStartHeight, velocity, gestureThreshold, flingThreshold)
                    val target = if (step == direction || abs(height - neighborHeight) < 0.5f) neighbor else start
                    settleGrid(target, abs(velocity) >= flingThreshold)
                    val needsSettle = abs(height - heights.heightAt(target.expansionProgress)) >= 0.5f
                    return if (needsSettle) Velocity(0f, available.y) else Velocity.Zero
                }
            }
        }

        var dragStartHeight by remember { mutableFloatStateOf(0f) }
        var gridDragY by remember { mutableFloatStateOf(0f) }
        var dragStartSize by remember { mutableStateOf(effectiveSize) }

        val gridDrag = Modifier.draggable(
            state = rememberDraggableState { delta ->
                gridDragY += delta
                val height = (dragStartHeight + gridDragY).coerceIn(heights.strip, heights.standard)
                draggedProgress = heights.progressAt(height)
            },
            orientation = Orientation.Vertical,
            onDragStarted = {
                // Take over the displayed height immediately when a swipe interrupts a settle.
                draggedProgress = progress()
                beginGridDrag()
                dragStartSize = latestGridSize
                dragStartHeight = heights.heightAt(progress())
                gridDragY = 0f
            },
            onDragStopped = { trackedVelocity ->
                val velocity = releaseVelocity(trackedVelocity)
                val step = monthResizeStep(gridDragY, velocity, gestureThreshold, flingThreshold)
                val nextSize = when (step) {
                    1 -> MonthGridSize.MONTH
                    -1 -> MonthGridSize.WEEK_STRIP
                    else -> dragStartSize
                }
                settleGrid(nextSize, abs(velocity) >= flingThreshold)
            },
        )

        Column(Modifier.fillMaxSize().recordShortVerticalSwipes(shortSwipeVelocity)) {
            Column(Modifier.fillMaxWidth().then(gridDrag)) {
                // Compact informational month header with accessible expand/collapse semantic action
                val locale = rememberActiveLocale()
                val collapseActionLabel = stringResource(effectiveSize.handleLabelRes)
                MonthGridHeading(baseMonth, monthPagerState, collapseActionLabel, toggleGrid)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = CalendarTokens.GridHorizontalPadding, vertical = 2.dp),
                ) {
                    orderedDays.forEach { dow ->
                        Text(
                            text = dow.localizedShortLabel(locale),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                HorizontalPager(
                    state = monthPagerState,
                    // Keep the adjacent page slots ready for a swipe.
                    beyondViewportPageCount = 1,
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("month_grid")
                        .clipToBounds()
                        .layout { measurable, constraints ->
                            // Keep the pager constraints stable while the visible grid and agenda resize.
                            val pagerHeight = constraints.constrainHeight(heights.standard.roundToInt())
                            val height = constraints.constrainHeight(heights.heightAt(progress()).roundToInt())
                            val pager = measurable.measure(constraints.copy(minHeight = pagerHeight, maxHeight = pagerHeight))
                            layout(pager.width, height) { pager.placeRelative(0, 0) }
                        },
                ) { page ->
                    val isSettled by remember(page, monthPagerState) {
                        derivedStateOf { page == monthPagerState.settledPage }
                    }
                    val isVisible by remember(page, monthPagerState) {
                        derivedStateOf {
                            abs(page - monthPagerState.currentPage - monthPagerState.currentPageOffsetFraction) < 1f
                        }
                    }
                    val preparePage by remember(page, monthPagerState) {
                        derivedStateOf {
                            // A swipe that starts before the neighbors are warm still builds its
                            // destination as it enters the viewport.
                            isVisible || (neighborsWarmed && abs(page - monthPagerState.settledPage) <= 1)
                        }
                    }
                    if (!preparePage) {
                        Spacer(Modifier.fillMaxWidth())
                        return@HorizontalPager
                    }

                    val month = baseMonth.plusMonths((page - PAGER_CENTER).toLong())
                    val layout = remember(month, weekStartDay) { MonthGridLayout.compute(month, weekStartDay) }
                    val zone = ZoneId.systemDefault()
                    val pageEvents = eventsForPage(rangeSource, events, layout.gridStart, layout.gridEnd, zone)
                    val indexed = if (pageEvents.isNullOrEmpty()) null else {
                        val cachedIndex = EventProjectionCache.peekDayIndex(pageEvents, layout.gridStart, layout.gridEnd, zone)
                        rememberCalendarProjection(
                            pageEvents, layout.gridStart, layout.gridEnd, zone,
                            cached = cachedIndex,
                            retainKey = Triple(layout.gridStart, layout.gridEnd, zone),
                        ) {
                            EventProjectionCache.getOrComputeDayIndex(pageEvents, layout.gridStart, layout.gridEnd, zone)
                        }
                    }
                    val anchor = month.atDay(selectedDate.dayOfMonth.coerceAtMost(month.lengthOfMonth()))
                    val anchorWeek = layout.weeks.indexOfFirst { anchor in it }
                    val accessibility = if (isSettled) Modifier
                        else Modifier.clearAndSetSemantics { invisibleToUser() }

                    Layout(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(accessibility)
                            .padding(horizontal = CalendarTokens.GridHorizontalPadding),
                        content = {
                            layout.weeks.forEachIndexed { index, weekDays ->
                                val hiddenInStrip = isSettled && index != anchorWeek && stripOnly
                                Row(if (hiddenInStrip) Modifier.clearAndSetSemantics {} else Modifier) {
                                    weekDays.forEach { cellDate ->
                                        MonthDayCell(
                                            date = cellDate,
                                            textMeasurer = dateTextMeasurer,
                                            inCurrentMonth = cellDate.month == month.month,
                                            isToday = cellDate == today,
                                            isSelected = cellDate == selectedDate,
                                            occurrences = indexed?.byDay?.get(cellDate).orEmpty(),
                                            now = now,
                                            today = today,
                                            calendarsById = calendarsById,
                                            onClick = onCellClick,
                                            onLongClick = onCellLongClick,
                                            modifier = Modifier.weight(1f).fillMaxHeight(),
                                        )
                                    }
                                }
                            }
                        },
                    ) { weeks, constraints ->
                        val pageProgress = if (isVisible) progress() else MonthGridSize.MONTH.expansionProgress
                        val height = constraints.constrainHeight(heights.heightAt(pageProgress).roundToInt())
                        // Reserve part of the strip for the anchor until the grid is fully expanded.
                        val collapseFraction = 1f - pageProgress.coerceIn(0f, 1f)
                        val anchorExtra = (stripPx * collapseFraction).roundToInt().coerceAtMost(height)
                        val sharedHeight = height - anchorExtra
                        var sharedTop = 0
                        val rows = weeks.mapIndexed { index, week ->
                            // Divide at row boundaries so every pixel is accounted for.
                            val sharedBottom = (index + 1) * sharedHeight / weeks.size
                            val rowHeight = sharedBottom - sharedTop + if (index == anchorWeek) anchorExtra else 0
                            sharedTop = sharedBottom
                            week.measure(Constraints.fixed(constraints.maxWidth, rowHeight))
                        }
                        layout(constraints.maxWidth, height) {
                            var y = 0
                            for (row in rows) {
                                if (row.height > 0) row.placeRelative(0, y)
                                y += row.height
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(width = 64.dp, height = 28.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = toggleGrid)
                        .semantics { contentDescription = collapseActionLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 24.dp, height = 3.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)),
                    )
                }
            }

            val zone = ZoneId.systemDefault()
            val agendaStart = if (showPastEvents) selectedDate else maxOf(selectedDate, today)
            val rawAgendaEvents = eventsForPage(
                rangeSource, events, agendaStart, agendaStart.plusDays(MAX_SPARSE_LOOKAHEAD_DAYS.toLong()), zone,
                includeFollowing = true,
            )
            // Keep the last loaded event list while a new date-range query loads so switching days
            // or moving an event's date doesn't briefly unmount and blank out the agenda.
            var lastAgendaEvents by remember { mutableStateOf<List<CalendarEvent>?>(null) }
            if (rawAgendaEvents != null) lastAgendaEvents = rawAgendaEvents
            val agendaEvents = rawAgendaEvents ?: lastAgendaEvents
            val agenda = if (agendaEvents == null) AgendaLoadState() else {
                rememberAgendaWindow(
                    events = agendaEvents,
                    selectedDate = selectedDate,
                    today = today,
                    now = now,
                    zone = zone,
                    retry = retryTick,
                    listState = effectiveAgendaListState,
                    loader = agendaLoader,
                    showPastEvents = showPastEvents,
                )
            }
            val agendaWindow = agenda.window
            val agendaSections = agendaWindow?.sections.orEmpty()

            LazyColumn(
                state = effectiveAgendaListState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("month_agenda_list")
                    .nestedScroll(agendaNestedScroll),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 124.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val noEventsInLoadedRange = agendaSections.all { it.occurrences.isEmpty() }
                agendaSections.forEach { section ->
                    item(key = "ag_hdr_${section.date}", contentType = AgendaItemType.DATE) {
                        AgendaDateHeader(
                            date = section.date,
                            isToday = section.date == today,
                            isFirst = section.date == selectedDate,
                        )
                    }

                    if (section.occurrences.isEmpty()) {
                        item(key = "ag_empty_${section.date}", contentType = AgendaItemType.EMPTY) {
                            val emptyMessage = if (noEventsInLoadedRange && agendaWindow?.hasEventsBeyondHorizon == true) {
                                stringResource(R.string.month_no_events_in_range)
                            } else {
                                stringResource(R.string.month_no_events)
                            }
                            Text(
                                text = emptyMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                            )
                        }
                    } else {
                        items(
                            items = section.occurrences,
                            key = { "${section.date}_${it.event.id}_${it.occurrenceDateIso}" },
                            contentType = { AgendaItemType.EVENT },
                        ) { occ ->
                            CompactAgendaRow(
                                occurrence = occ,
                                calendar = calendarsById[occ.event.calendarId],
                                onClick = { onSelectOccurrence(occ) },
                                now = now,
                                today = today,
                                use24HourTime = use24HourTime,
                            )
                        }
                    }
                }
                if (agenda.hasError) {
                    item(key = "ag_error", contentType = AgendaItemType.RETRY) { AgendaErrorRetryRow(onRetry = { retryTick++ }) }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MonthGridHeading(
    baseMonth: YearMonth,
    pagerState: PagerState,
    collapseActionLabel: String,
    toggleGrid: () -> Unit,
) {
    val locale = rememberActiveLocale()
    val monthHeaderFmt = remember(locale) { DateTimeFormatter.ofPattern("LLLL yyyy", locale) }
    val displayedMonth = baseMonth.plusMonths((pagerState.settledPage - PAGER_CENTER).toLong())
    Text(
        text = displayedMonth.format(monthHeaderFmt).capitalizeFirst(locale),
        style = MaterialTheme.typography.titleLarge,
        fontSize = 20.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onBackground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = CalendarTokens.ScreenHorizontalPadding, end = CalendarTokens.ScreenHorizontalPadding, top = 10.dp, bottom = 6.dp)
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(collapseActionLabel) {
                        toggleGrid()
                        true
                    },
                )
            },
    )
}

private const val INITIAL_AGENDA_WINDOW_DAYS = 60
private const val AGENDA_PAGE_STEP_DAYS = 90
internal const val MAX_AUTO_SCROLL_AGENDA_DAYS = 730
internal const val MAX_SPARSE_LOOKAHEAD_DAYS = 1825

private enum class AgendaItemType { DATE, EMPTY, EVENT, RETRY }

internal data class AgendaWindowResult(
    val sections: List<AgendaDaySection>,
    val coveredEndDate: LocalDate,
    val hasMorePossible: Boolean,
    val hasEventsBeyondHorizon: Boolean,
)

private data class AgendaLoadState(
    val window: AgendaWindowResult? = null,
    val hasError: Boolean = false,
)

@Composable
private fun rememberAgendaWindow(
    events: List<CalendarEvent>,
    selectedDate: LocalDate,
    today: LocalDate,
    now: Instant,
    zone: ZoneId,
    retry: Int,
    listState: LazyListState,
    loader: (List<CalendarEvent>, LocalDate, LocalDate, ZoneId) -> List<AgendaDaySection>,
    showPastEvents: Boolean = true,
): AgendaLoadState {
    val start = if (showPastEvents) selectedDate else maxOf(selectedDate, today)
    // Retain the previous agenda window while recomputing for updated events or selectedDate
    // so edits and date shifts don't flash blank.
    val state = remember(zone, loader, showPastEvents) {
        mutableStateOf(AgendaLoadState())
    }
    val latestNow by rememberUpdatedState(now)
    val visibleSections = remember(state, selectedDate, today, showPastEvents) {
        derivedStateOf(structuralEqualityPolicy()) {
            val window = state.value.window ?: return@derivedStateOf emptyList()
            buildList {
                if (selectedDate < start) add(AgendaDaySection(selectedDate, emptyList()))
                for (section in window.sections) {
                    // When past events are hidden, the query starts at today or later, so only today's occurrences can expire.
                    if (!showPastEvents && section.date == today) {
                        val upcoming = section.occurrences.filterNot { it.hasEnded(latestNow, today) }
                        if (section.date == selectedDate || upcoming.isNotEmpty()) {
                            add(section.copy(occurrences = upcoming))
                        }
                    } else add(section)
                }
            }
        }
    }
    val rowCount by remember(visibleSections) {
        derivedStateOf { visibleSections.value.sumOf { 1 + maxOf(1, it.occurrences.size) } }
    }
    LaunchedEffect(events, start, state, listState, retry, selectedDate, today, showPastEvents) {
        var window: AgendaWindowResult? = null
        while (true) {
            if (window != null && !window.hasMorePossible) break
            if (window != null) {
                snapshotFlow {
                    val layout = listState.layoutInfo
                    val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
                    // Wait until layout includes the appended rows before scheduling another page.
                    layout.totalItemsCount >= rowCount && lastVisible >= maxOf(0, rowCount - 3)
                }.first { it }
            }

            try {
                val loadTime = latestNow
                val next = withContext(Dispatchers.Default) {
                    computeContinuousAgendaWindow(
                        events, start, if (window == null) INITIAL_AGENDA_WINDOW_DAYS else AGENDA_PAGE_STEP_DAYS,
                        zone, loader = loader, previous = window,
                        isUpcoming = if (showPastEvents) { { true } } else { { !it.hasEnded(loadTime, today) } },
                    )
                }
                window = next
                state.value = AgendaLoadState(window = next)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                state.value = state.value.copy(hasError = true)
                break
            }
        }
    }
    val current = state.value
    return current.copy(window = current.window?.copy(sections = visibleSections.value))
}

internal fun computeContinuousAgendaWindow(
    events: List<CalendarEvent>,
    startDate: LocalDate,
    requestedWindowDays: Int,
    zone: ZoneId,
    includeEmptyAnchor: Boolean = true,
    maxScrollHorizonDays: Int = MAX_AUTO_SCROLL_AGENDA_DAYS,
    maxSparseLookaheadDays: Int = MAX_SPARSE_LOOKAHEAD_DAYS,
    loader: (List<CalendarEvent>, LocalDate, LocalDate, ZoneId) -> List<AgendaDaySection> =
        EventProjectionCache::getOrComputeAgendaSections,
    previous: AgendaWindowResult? = null,
    isUpcoming: (EventOccurrence) -> Boolean = { true },
): AgendaWindowResult {
    if (previous != null && !previous.hasMorePossible) return previous

    val added = mutableListOf<AgendaDaySection>()
    if (previous == null && includeEmptyAnchor) added += AgendaDaySection(startDate, emptyList())

    val scrollEnd = startDate.plusDays(maxScrollHorizonDays.toLong())
    var coveredEnd = previous?.coveredEndDate ?: startDate.minusDays(1)
    val pageEnd = if (previous == null) {
        startDate.plusDays(requestedWindowDays.coerceAtLeast(1).toLong())
    } else {
        minOf(coveredEnd.plusDays(requestedWindowDays.coerceAtLeast(1).toLong()), scrollEnd)
    }

    fun loadThrough(end: LocalDate) {
        if (events.isNotEmpty()) {
            loader(events, coveredEnd.plusDays(1), end, zone)
                .filter { it.occurrences.isNotEmpty() }
                .forEach { section ->
                    if (added.firstOrNull()?.date == section.date) added[0] = section
                    else added += section
                }
        }
        coveredEnd = end
    }

    fun hasUpcomingEvents() = added.any { it.occurrences.any(isUpcoming) }

    loadThrough(pageEnd)
    if (!hasUpcomingEvents() && hasCandidateAfter(events, coveredEnd, zone)) {
        // Skip empty ranges without recomputing the dates that were already scanned.
        val lookaheadLimit = if (previous == null) startDate.plusDays(maxSparseLookaheadDays.toLong()) else scrollEnd
        val nextEvent = earliestNonRecurringDateOnOrAfter(events, coveredEnd.plusDays(1))
        val targets = buildList {
            if (nextEvent != null && !nextEvent.isAfter(lookaheadLimit)) {
                add(minOf(nextEvent.plusDays(INITIAL_AGENDA_WINDOW_DAYS.toLong()), lookaheadLimit))
            }
            listOf(180L, 365L, 730L).mapTo(this, startDate::plusDays)
            add(lookaheadLimit)
        }.distinct().filter { it.isAfter(coveredEnd) && !it.isAfter(lookaheadLimit) }.sorted()
        for (target in targets) {
            loadThrough(target)
            if (hasUpcomingEvents() || !hasCandidateAfter(events, coveredEnd, zone)) break
        }
    }

    val candidateBeyondEnd = hasCandidateAfter(events, coveredEnd, zone)
    val sections = if (previous == null) added else previous.sections + added
    return AgendaWindowResult(
        sections = sections,
        coveredEndDate = coveredEnd,
        hasMorePossible = candidateBeyondEnd && coveredEnd.isBefore(scrollEnd),
        hasEventsBeyondHorizon = candidateBeyondEnd,
    )
}

private fun hasCandidateAfter(
    events: List<CalendarEvent>,
    afterDateExclusive: LocalDate,
    zone: ZoneId,
): Boolean {
    for (event in events) {
        if (event.deleted) continue
        val rule = event.recurrenceRule
        if (rule == null && !event.allDay) {
            val end = Instant.ofEpochMilli(event.endEpochMillis).atZone(zone)
            val lastDay = if (end.toLocalTime() == LocalTime.MIDNIGHT) {
                val start = Instant.ofEpochMilli(event.startEpochMillis).atZone(zone).toLocalDate()
                maxOf(start, end.toLocalDate().minusDays(1))
            } else end.toLocalDate()
            if (lastDay.isAfter(afterDateExclusive)) return true
            continue
        }
        val endDate = runCatching { LocalDate.parse(event.endDateIso) }.getOrNull() ?: continue
        if (rule == null) {
            if (endDate.isAfter(afterDateExclusive)) return true
            continue
        }
        val untilDate = rule.untilDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return true
        val startDate = runCatching { LocalDate.parse(event.startDateIso) }.getOrNull() ?: return true
        val spanDays = ChronoUnit.DAYS.between(startDate, endDate).coerceAtLeast(0)
        val zoneMargin = if (!event.allDay && event.zoneId != zone.id) 2L else 0L
        if (untilDate.plusDays(spanDays + zoneMargin).isAfter(afterDateExclusive)) return true
        if (event.exceptions.any { exception ->
                if (exception.type != RecurrenceExceptionType.MODIFIED) return@any false
                val end = if (exception.overrideAllDay ?: event.allDay) {
                    exception.overrideEndDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                        ?: exception.overrideStartDateIso?.let {
                            runCatching { LocalDate.parse(it).plusDays(spanDays) }.getOrNull()
                        }
                } else {
                    exception.overrideEndEpochMillis?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
                }
                end?.isAfter(afterDateExclusive) == true
            }
        ) return true
    }
    return false
}

private fun earliestNonRecurringDateOnOrAfter(
    events: List<CalendarEvent>,
    fromDateInclusive: LocalDate,
): LocalDate? {
    var earliest: LocalDate? = null
    for (event in events) {
        if (event.deleted || event.recurrenceRule != null) continue
        val startDate = runCatching { LocalDate.parse(event.startDateIso) }.getOrNull() ?: continue
        val endDate = runCatching { LocalDate.parse(event.endDateIso) }.getOrNull() ?: startDate
        if (endDate.isBefore(fromDateInclusive)) continue
        val candidate = if (startDate.isBefore(fromDateInclusive)) fromDateInclusive else startDate
        if (earliest == null || candidate.isBefore(earliest)) {
            earliest = candidate
        }
    }
    return earliest
}

@Composable
private fun AgendaDateHeader(
    date: LocalDate,
    isToday: Boolean,
    isFirst: Boolean,
) {
    val locale = rememberActiveLocale()
    val dayHeaderFmt = remember(locale) { DateTimeFormatter.ofPattern("EEEE, d MMM", locale) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (isFirst) 2.dp else 12.dp, bottom = 4.dp),
    ) {
        Text(
            text = date.format(dayHeaderFmt).capitalizeFirst(locale),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (isToday) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (isToday) {
            Text(
                text = stringResource(R.string.label_today),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun AgendaErrorRetryRow(onRetry: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    ) {
        Text(
            text = stringResource(R.string.month_agenda_load_error),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.action_retry))
        }
    }
}

data class AgendaDaySection(
    val date: LocalDate,
    val occurrences: List<EventOccurrence>,
)

internal fun buildContinuousAgendaSections(
    events: List<CalendarEvent>,
    startDate: LocalDate,
    endDate: LocalDate,
    zone: ZoneId,
): List<AgendaDaySection> {
    val expanded = RecurrenceEngine.expandEvents(events, startDate, endDate, zone)
    val byDay = linkedMapOf<LocalDate, MutableList<EventOccurrence>>()
    // Always include the anchored startDate even when empty
    byDay[startDate] = mutableListOf()

    for (occ in expanded) {
        val firstDay = maxOf(startDate, occ.startDate)
        val lastDay = minOf(endDate, occ.endDateInclusive)
        var d = firstDay
        while (!d.isAfter(lastDay)) {
            byDay.getOrPut(d) { mutableListOf() }.add(occ)
            d = d.plusDays(1)
        }
    }

    return byDay.entries
        .sortedBy { it.key }
        .filter { (day, list) -> day == startDate || list.isNotEmpty() }
        .map { (day, list) -> AgendaDaySection(day, list) }
}

@Composable
internal fun CompactAgendaRow(
    occurrence: EventOccurrence,
    calendar: CalendarAccount?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    now: Instant = Instant.now(),
    today: LocalDate = now.atZone(ZoneId.systemDefault()).toLocalDate(),
    use24HourTime: Boolean = true,
) {
    val context = LocalContext.current
    val locale = rememberActiveLocale()
    val eventDayFmt = remember(locale) { DateTimeFormatter.ofPattern("d MMM", locale) }
    val colors = MaterialTheme.colorScheme
    val isPast = occurrence.hasEnded(now, today)
    val gray = pastEventGray(colors.background)
    val barColor = if (isPast) gray else Color(calendar?.colorArgb ?: 0xFF7AA2F7)
    val titleColor = if (isPast) gray else colors.onSurface
    val metadataColor = if (isPast) gray else colors.onSurfaceVariant
    val pastEventDesc = stringResource(R.string.label_past_event)
    val timeLabel = if (occurrence.allDay) {
        stringResource(R.string.label_all_day)
    } else {
        formatTimeRange(occurrence.startZoned, occurrence.endZoned, use24HourTime, locale = locale)
    }
    val dayRange = if (occurrence.allDay && occurrence.endDateInclusive.isAfter(occurrence.startDate)) {
        "${occurrence.startDate.format(eventDayFmt)}–${occurrence.endDateInclusive.format(eventDayFmt)}"
    } else null

    val reminders = occurrence.reminders
    val reminderLabel = remember(reminders, locale) {
        reminders.sortedBy { it.minutesBefore }.joinToString(", ") {
            it.localizedLabel(context, compact = true)
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp)
            .semantics {
                if (isPast) stateDescription = pastEventDesc
                contentDescription = buildString {
                    append("${occurrence.title}, $timeLabel")
                    dayRange?.let { append(", $it") }
                    if (occurrence.location.isNotBlank()) append(", ${occurrence.location}")
                    if (reminders.isNotEmpty()) {
                        append(", ")
                        append(context.getString(R.string.agenda_reminders_cd, reminders.localizedSummary(context)))
                    }
                    calendar?.let { append(", ${it.localizedDisplayName(context)}") }
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(1.5.dp))
                .background(barColor)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = occurrence.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = titleColor,
                textDecoration = if (isPast) TextDecoration.LineThrough else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
            val metadataStyle = MaterialTheme.typography.bodySmall
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = timeLabel,
                    style = metadataStyle,
                    color = metadataColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (dayRange != null) {
                    EventMetadataDot(metadataColor)
                    Text(dayRange, style = metadataStyle, color = metadataColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (occurrence.isRecurringInstance) {
                    Icon(
                        imageVector = Icons.Default.Repeat,
                        contentDescription = stringResource(R.string.label_recurring),
                        tint = metadataColor,
                        modifier = Modifier.size(12.dp),
                    )
                }
                if (occurrence.location.isNotBlank()) {
                    // Let the location use the width left after measuring the time and reminders.
                    Row(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        EventMetadataDot(metadataColor)
                        Text(
                            text = occurrence.location,
                            style = metadataStyle,
                            color = metadataColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (reminderLabel.isNotEmpty()) {
                    EventMetadataDot(metadataColor)
                    Icon(
                        imageVector = Icons.Default.Notifications,
                        contentDescription = null,
                        tint = metadataColor,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = reminderLabel,
                        style = metadataStyle,
                        color = metadataColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun EventMetadataDot(color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Box(Modifier.size(4.dp).background(color, CircleShape))
}

@Composable
internal fun EventReminderLine(
    reminders: List<ReminderSpec>,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    if (reminders.isEmpty()) return
    val context = LocalContext.current
    val locale = rememberActiveLocale()
    val summary = remember(reminders, locale) { reminders.localizedSummary(context) }
    Row(
        modifier = Modifier.padding(top = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.Notifications,
            contentDescription = stringResource(R.string.label_reminders),
            tint = color,
            modifier = Modifier.size(12.dp),
        )
        Text(summary, style = MaterialTheme.typography.bodySmall, color = color)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MonthDayCell(
    date: LocalDate,
    textMeasurer: TextMeasurer,
    inCurrentMonth: Boolean,
    isToday: Boolean,
    isSelected: Boolean,
    occurrences: List<EventOccurrence>,
    calendarsById: Map<String, CalendarAccount>,
    onClick: (LocalDate) -> Unit,
    onLongClick: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    now: Instant = Instant.now(),
    today: LocalDate = now.atZone(ZoneId.systemDefault()).toLocalDate(),
) {
    val context = LocalContext.current
    val locale = rememberActiveLocale()
    val dayHeaderFmt = remember(locale) { DateTimeFormatter.ofPattern("EEEE, d MMM", locale) }
    val maxDots = 3
    val overflowCount = (occurrences.size - maxDots).coerceAtLeast(0)
    val stateLabel = remember(date, isToday, isSelected, occurrences.size, locale) {
        buildString {
            append(date.format(dayHeaderFmt).capitalizeFirst(locale))
            if (isToday) append(", ${context.getString(R.string.label_today)}")
            if (isSelected) append(", ${context.getString(R.string.label_selected)}")
            append(", ")
            append(
                if (occurrences.isEmpty()) {
                    context.getString(R.string.month_day_no_events)
                } else {
                    context.resources.getQuantityString(
                        R.plurals.month_day_event_count,
                        occurrences.size,
                        occurrences.size,
                    )
                }
            )
        }
    }

    val colors = MaterialTheme.colorScheme
    val dateLabel = remember(date) { AnnotatedString(date.dayOfMonth.toString()) }
    val overflowLabel = remember(overflowCount) {
        if (overflowCount > 0) AnnotatedString("+$overflowCount") else null
    }
    val labels = remember(dateLabel, overflowLabel) { listOfNotNull(dateLabel, overflowLabel) }
    val numberColor = when {
        isSelected -> colors.onPrimary
        isToday -> colors.primary
        date.dayOfWeek.isWeekend -> if (inCurrentMonth) colors.primary else colors.primary.copy(alpha = 0.38f)
        inCurrentMonth -> colors.onSurface
        else -> colors.onSurfaceVariant.copy(alpha = 0.38f)
    }
    val numberWeight = when {
        isToday && isSelected -> FontWeight.Bold
        isSelected || isToday -> FontWeight.SemiBold
        else -> FontWeight.Normal
    }

    val dateStyle = MaterialTheme.typography.bodyMedium.copy(fontWeight = numberWeight)
    val overflowStyle = MaterialTheme.typography.bodySmall.copy(
        fontSize = 8.sp, lineHeight = 8.sp, fontWeight = FontWeight.SemiBold,
    )
    val density = LocalDensity.current
    val dateLabelWidth = with(density) { (30.dp * fontScale.coerceIn(1f, 1.6f)).roundToPx() }
    // The text stays the same size as the week rows move, so share its layout across resize frames.
    val dateText = remember(textMeasurer, dateLabel, dateStyle, dateLabelWidth) {
        textMeasurer.measure(
            text = dateLabel, style = dateStyle, maxLines = 1,
            constraints = Constraints(maxWidth = dateLabelWidth),
        )
    }
    val overflowText = remember(textMeasurer, overflowLabel, overflowStyle) {
        overflowLabel?.let { textMeasurer.measure(it, overflowStyle, maxLines = 1) }
    }
    val pastDotColor = pastEventGray(colors.background)
    val dotNowKey = if (date == today && occurrences.isNotEmpty()) now else null
    val dots = remember(occurrences, dotNowKey, today, calendarsById, pastDotColor, density) {
        occurrences.take(maxDots).map { occurrence ->
            val color = if (occurrence.hasEnded(dotNowKey ?: now, today)) pastDotColor
                else Color(calendarsById[occurrence.event.calendarId]?.colorArgb ?: 0xFF7AA2F7)
            val width = if (occurrence.allDay || occurrence.endDateInclusive.isAfter(occurrence.startDate)) 7.dp else 4.dp
            with(density) { width.toPx() } to color
        }
    }
    val cellClick = remember(date, onClick) { { onClick(date) } }
    val cellLongClick = remember(date, onLongClick) { { onLongClick(date) } }
    val gap = with(density) { 2.5.dp.toPx() }
    val indicatorCount = dots.size + if (overflowText == null) 0 else 1
    val indicatorWidth = dots.sumOf { it.first.toDouble() }.toFloat() +
        gap * (indicatorCount - 1).coerceAtLeast(0) + (overflowText?.size?.width ?: 0)

    // One layout node per date. Keep the labels and tap actions available to accessibility.
    Spacer(
        modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics {
                selected = isSelected
                contentDescription = stateLabel
                this[SemanticsProperties.Text] = labels
            }
            .combinedClickable(onClick = cellClick, onLongClick = cellLongClick)
            .drawBehind {
                val markerRadius = 15.dp.toPx()
                val dotHeight = 4.dp.toPx()
                val markerCenter = Offset(size.width / 2f, size.height / 2f - 5.dp.toPx())
                val indicatorY = size.height / 2f + 16.dp.toPx()
                val outlineWidth = 1.25.dp.toPx()
                // Clip shrinking rows in the draw pass, without a graphics layer per date.
                clipRect {
                    if (isSelected) {
                        drawCircle(colors.primary, markerRadius, markerCenter)
                    } else if (isToday) {
                        drawCircle(
                            colors.primary, markerRadius - outlineWidth / 2f, markerCenter,
                            style = Stroke(outlineWidth),
                        )
                    }
                    drawText(
                        dateText,
                        color = numberColor,
                        topLeft = markerCenter - Offset(dateText.size.width / 2f, dateText.size.height / 2f),
                    )
                    var x = (size.width - indicatorWidth) / 2f
                    for ((width, color) in dots) {
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(x, indicatorY - dotHeight / 2f),
                            size = Size(width, dotHeight),
                            cornerRadius = CornerRadius(dotHeight / 2f),
                        )
                        x += width + gap
                    }
                    overflowText?.let {
                        drawText(it, color = colors.onSurfaceVariant, topLeft = Offset(x, indicatorY - it.size.height / 2f))
                    }
                }
            },
    )
}

@Composable
fun WeekCalendarView(
    timelineMode: org.feyrel.calendar.data.prefs.TimelineMode,
    today: LocalDate,
    selectedDate: LocalDate,
    weekStartDay: DayOfWeek,
    events: List<CalendarEvent> = emptyList(),
    calendarsById: Map<String, CalendarAccount>,
    onSelectDate: (LocalDate) -> Unit,
    onSelectTimelineMode: (org.feyrel.calendar.data.prefs.TimelineMode) -> Unit,
    onCreateAtSlot: (LocalDate, TimelineSlot?) -> Unit,
    onSelectOccurrence: (EventOccurrence) -> Unit,
    todayJumpTick: Int = 0,
    scrollState: ScrollState? = null,
    modifier: Modifier = Modifier,
    isActive: () -> Boolean = { true },
    now: Instant = Instant.now(),
    rangeSource: CalendarRangeSource? = null,
    use24HourTime: Boolean = true,
    showPastEvents: Boolean = true,
) {
    val context = LocalContext.current
    Box(modifier = modifier.fillMaxSize()) {
        TimeGridCalendarView(
            dayCount = timelineMode.days,
            today = today,
            now = now,
            selectedDate = selectedDate,
            weekStartDay = weekStartDay,
            events = events,
            rangeSource = rangeSource,
            calendarsById = calendarsById,
            onSelectDate = onSelectDate,
            onCreateAtSlot = onCreateAtSlot,
            onSelectOccurrence = onSelectOccurrence,
            todayJumpTick = todayJumpTick,
            scrollState = scrollState,
            modifier = Modifier.fillMaxSize(),
            isActive = isActive,
            use24HourTime = use24HourTime,
        )

        // Bottom-reachable compact 3D / 7D selector anchored opposite the bottom-right FABs
        Surface(
            shape = RoundedCornerShape(13.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 0.dp,
            shadowElevation = 1.dp,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 8.dp, bottom = 14.dp)
                .border(
                    width = 0.75.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(13.dp),
                ),
        ) {
            Row(
                modifier = Modifier.padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                org.feyrel.calendar.data.prefs.TimelineMode.entries.forEach { mode ->
                    val active = mode == timelineMode
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 44.dp, minHeight = 36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (active) MaterialTheme.colorScheme.primary else Color.Transparent
                            )
                            .clickable { onSelectTimelineMode(mode) }
                            .padding(horizontal = 10.dp)
                            .semantics {
                                selected = active
                                contentDescription = if (mode == org.feyrel.calendar.data.prefs.TimelineMode.THREE_DAY) {
                                    context.getString(R.string.timeline_3d_cd)
                                } else {
                                    context.getString(R.string.timeline_7d_cd)
                                }
                            },
                    ) {
                        Text(
                            text = if (mode == org.feyrel.calendar.data.prefs.TimelineMode.THREE_DAY) {
                                stringResource(R.string.timeline_3d_short)
                            } else {
                                stringResource(R.string.timeline_7d_short)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

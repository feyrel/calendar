package org.feyrel.calendar.ui.views

import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.feyrel.calendar.R
import org.feyrel.calendar.rememberActiveLocale
import org.feyrel.calendar.ui.capitalizeFirst
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle

private const val YEAR_CENTER = 200

@Composable
fun YearCalendarView(
    today: LocalDate,
    selectedDate: LocalDate,
    weekStartDay: DayOfWeek,
    todayJumpTick: Int,
    onOpenMonth: (YearMonth) -> Unit,
) {
    val targetPage = (YEAR_CENTER + selectedDate.year - today.year).coerceIn(0, YEAR_CENTER * 2)
    val pagerState = rememberPagerState(initialPage = targetPage) { YEAR_CENTER * 2 + 1 }

    LaunchedEffect(targetPage, todayJumpTick) {
        if (pagerState.settledPage != targetPage) pagerState.scrollToPage(targetPage)
    }

    var warmAdjacentPages by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos {}
        // Present the first year before composing the neighboring pages for swipes.
        delay(180)
        warmAdjacentPages = true
    }

    val locale = rememberActiveLocale()
    val days = remember(weekStartDay) { List(7) { weekStartDay.plus(it.toLong()) } }
    val density = LocalDensity.current
    val dateSize = with(density) { 14.sp.toPx() }
    val weekdaySize = with(density) { 11.sp.toPx() }
    // Date numbers and weekday initials can share one paint per font size across every year.
    val dateLabels = remember(dateSize) { CalendarGridText(dateSize, (1..31).map(Int::toString)) }
    val weekdayLabels = remember(weekdaySize, days, locale) {
        CalendarGridText(weekdaySize, days.map { it.getDisplayName(TextStyle.NARROW_STANDALONE, locale).uppercase(locale) })
    }
    val monthNames = remember(locale) {
        Month.entries.map { it.getDisplayName(TextStyle.FULL_STANDALONE, locale).capitalizeFirst(locale) }
    }
    val cellHeight = with(density) { (dateLabels.lineHeight.toDp() + 4.dp).coerceAtLeast(22.dp) }
    val currentMonth = YearMonth.from(today)

    Column(Modifier.fillMaxSize()) {
        YearCalendarHeading(baseYear = today.year, pagerState = pagerState)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val dateWidth = with(density) { dateLabels.maxWidth.toDp() }
            val minCardWidth = (dateWidth + 2.dp) * 7 + 16.dp
            val columns = when {
                maxWidth >= 660.dp -> 3
                maxWidth >= minCardWidth * 2 + 32.dp -> 2
                else -> 1
            }
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = if (warmAdjacentPages) 1 else 0,
                modifier = Modifier.fillMaxSize().testTag("year_pager"),
            ) { page ->
                val year = today.year + page - YEAR_CENTER
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 76.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(12 / columns) { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            repeat(columns) { column ->
                                val month = YearMonth.of(year, row * columns + column + 1)
                                YearMonthCard(
                                    month = month,
                                    todayDate = today.dayOfMonth.takeIf { month == currentMonth },
                                    days = days,
                                    weekdayLabels = weekdayLabels,
                                    dateLabels = dateLabels,
                                    cellHeight = cellHeight,
                                    name = monthNames[month.monthValue - 1],
                                    onClick = { onOpenMonth(month) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YearCalendarHeading(
    baseYear: Int,
    pagerState: androidx.compose.foundation.pager.PagerState,
) {
    val displayedYear = baseYear + pagerState.currentPage - YEAR_CENTER
    Text(
        text = displayedYear.toString(),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 8.dp),
    )
}

@Composable
private fun YearMonthCard(
    month: YearMonth,
    todayDate: Int?,
    days: List<DayOfWeek>,
    weekdayLabels: CalendarGridText,
    dateLabels: CalendarGridText,
    cellHeight: Dp,
    name: String,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val currentMonth = todayDate != null
    val shape = RoundedCornerShape(10.dp)

    val openMonthLabel = stringResource(R.string.year_open_month)
    val cardDescription = if (currentMonth) {
        stringResource(R.string.year_current_month_cd, name, month.year)
    } else {
        stringResource(R.string.year_month_cd, name, month.year)
    }

    Column(
        modifier
            .clip(shape)
            .background(if (currentMonth) colors.primary.copy(alpha = 0.10f) else colors.surface)
            .then(if (currentMonth) Modifier.border(1.dp, colors.primary.copy(alpha = 0.65f), shape) else Modifier)
            .clickable(role = Role.Button, onClickLabel = openMonthLabel, onClick = onClick)
            .semantics {
                contentDescription = cardDescription
            }
            .padding(horizontal = 8.dp, vertical = 7.dp),
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.titleSmall,
            color = if (currentMonth) colors.primary else colors.onSurface,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(cellHeight * 7)
                .drawWithCache {
                    val cellWidth = size.width / 7
                    val rowHeight = size.height / 7
                    val leading = (month.atDay(1).dayOfWeek.value - days.first().value + 7) % 7
                    val weekendColumns = days.map { it.isWeekend }
                    val highlightRadius = minOf(cellWidth, rowHeight) * 0.47f
                    val weekendColor = colors.primary.toArgb()
                    val weekdayColor = colors.onSurfaceVariant.toArgb()
                    val dateColor = colors.onSurface.toArgb()
                    val todayColor = colors.onPrimary.toArgb()
                    val lastDay = month.lengthOfMonth()
                    onDrawBehind {
                        if (todayDate != null) {
                            val index = leading + todayDate - 1
                            drawCircle(
                                colors.primary,
                                highlightRadius,
                                Offset(cellWidth * (index % 7 + 0.5f), rowHeight * (index / 7 + 1.5f)),
                            )
                        }
                        drawIntoCanvas { canvas ->
                            val native = canvas.nativeCanvas
                            for (column in days.indices) {
                                weekdayLabels.draw(
                                    native, column, cellWidth * (column + 0.5f), rowHeight * 0.5f,
                                    weekdayColor,
                                )
                            }
                            for (day in 1..lastDay) {
                                val index = leading + day - 1
                                val column = index % 7
                                val color = when {
                                    day == todayDate -> todayColor
                                    weekendColumns[column] -> weekendColor
                                    else -> dateColor
                                }
                                dateLabels.draw(
                                    native, day - 1, cellWidth * (column + 0.5f),
                                    rowHeight * (index / 7 + 1.5f), color,
                                )
                            }
                        }
                    }
                },
        )
    }
}

private class CalendarGridText(textSize: Float, private val labels: List<String>) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.textSize = textSize
        textAlign = Paint.Align.CENTER
    }
    private val baselineOffset = -(paint.ascent() + paint.descent()) / 2f
    val lineHeight = paint.descent() - paint.ascent()
    val maxWidth = labels.maxOf(paint::measureText)

    fun draw(canvas: AndroidCanvas, label: Int, x: Float, centerY: Float, color: Int) {
        paint.color = color
        canvas.drawText(labels[label], x, centerY + baselineOffset, paint)
    }
}

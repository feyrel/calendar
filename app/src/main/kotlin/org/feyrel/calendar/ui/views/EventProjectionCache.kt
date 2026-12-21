package org.feyrel.calendar.ui.views

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.EventOccurrence
import org.feyrel.calendar.model.RecurrenceEngine
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections

typealias CalendarRangeSource = (LocalDate, LocalDate, ZoneId, Boolean) -> Flow<List<CalendarEvent>>

@Composable
internal fun eventsForPage(
    source: CalendarRangeSource?, supplied: List<CalendarEvent>, first: LocalDate, last: LocalDate,
    zone: ZoneId, includeFollowing: Boolean = false,
): List<CalendarEvent>? {
    if (source == null) return supplied
    val flow = remember(source, first, last, zone, includeFollowing) { source(first, last, zone, includeFollowing) }
    return androidx.compose.runtime.key(flow) { flow.collectAsStateWithLifecycle(initialValue = null).value }
}

/**
 * Publish only results for the current page and event snapshot.
 * Returns warm cache hits synchronously on frame 0 and retains the previous projection for the
 * same [retainKey] while recomputing on [Dispatchers.Default] so edits don't flash blank.
 */
@Composable
internal fun <T> rememberCalendarProjection(
    vararg inputs: Any?,
    cached: T? = null,
    retainKey: Any? = null,
    calculate: () -> T,
): T? {
    val result = remember(retainKey) { mutableStateOf(cached) }
    val current = cached ?: result.value
    if (cached != null && result.value !== cached) {
        result.value = cached
    }
    LaunchedEffect(*inputs) {
        if (cached == null) {
            result.value = withContext(Dispatchers.Default) { calculate() }
        }
    }
    return current
}

data class DayIndexedOccurrences(
    val occurrences: List<EventOccurrence>,
    val byDay: Map<LocalDate, List<EventOccurrence>>,
)

data class TimelinePageProjection(
    val allDayByDay: Map<LocalDate, List<EventOccurrence>>,
    val positionedByDay: Map<LocalDate, List<PositionedTimelineBlock>>,
    val hasAnyAllDay: Boolean,
)

/**
 * Bounded, thread-safe LRU cache for calendar event projections.
 *
 * Keys use a 128-bit structural fingerprint of [events] (cached by list instance identity via
 * weak references for O(1) repeated lookups) plus range and [ZoneId], so edits, deletions,
 * calendar filter toggles, sync merges, and timezone changes invalidate automatically without
 * retaining old event list snapshots in the LRU maps.
 */
object EventProjectionCache {

    private const val MAX_ENTRIES = 48
    private const val IDENTITY_CACHE_SIZE = 16

    private data class EventListFingerprint(
        val size: Int,
        val hash1: Long,
        val hash2: Long,
    )

    private class IdentityFingerprintSlot(
        val ref: WeakReference<List<CalendarEvent>>,
        val fingerprint: EventListFingerprint,
    )

    private data class RangeKey(
        val eventsFingerprint: EventListFingerprint,
        val start: LocalDate,
        val end: LocalDate,
        val zone: ZoneId,
    )

    private data class TimelineKey(
        val eventsFingerprint: EventListFingerprint,
        val start: LocalDate,
        val dayCount: Int,
        val zone: ZoneId,
    )

    private fun <K, V> lruMap(): MutableMap<K, V> = Collections.synchronizedMap(
        object : LinkedHashMap<K, V>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
                size > MAX_ENTRIES
        }
    )

    private val identityLock = Any()
    private val identitySlots = arrayOfNulls<IdentityFingerprintSlot>(IDENTITY_CACHE_SIZE)
    private var identityNextSlot = 0

    private val dayIndexCache = lruMap<RangeKey, DayIndexedOccurrences>()
    private val agendaCache = lruMap<RangeKey, List<AgendaDaySection>>()
    private val timelineCache = lruMap<TimelineKey, TimelinePageProjection>()

    private fun fingerprintOf(events: List<CalendarEvent>): EventListFingerprint {
        synchronized(identityLock) {
            for (slot in identitySlots) {
                if (slot != null && slot.ref.get() === events) {
                    return slot.fingerprint
                }
            }
        }
        var h1 = -3750763034362895579L // FNV-1a 64-bit offset basis
        var h2 = 0x9E3779B97F4A7C15UL.toLong()
        for (e in events) {
            val eh = e.hashCode().toLong()
            h1 = (h1 xor eh) * 1099511628211L
            h2 = java.lang.Long.rotateLeft(h2 xor (eh * -7046029254386353131L), 27) * -4417276706812531889L
            val extra = e.updatedAtUtc xor (e.startEpochMillis shl 1) xor (e.endEpochMillis ushr 1)
            h1 = (h1 xor extra) * 1099511628211L
            h2 = java.lang.Long.rotateLeft(h2 xor extra, 31)
        }
        val fp = EventListFingerprint(events.size, h1, h2)
        synchronized(identityLock) {
            identitySlots[identityNextSlot] = IdentityFingerprintSlot(WeakReference(events), fp)
            identityNextSlot = (identityNextSlot + 1) % IDENTITY_CACHE_SIZE
        }
        return fp
    }

    fun clear() {
        synchronized(identityLock) {
            identitySlots.fill(null)
            identityNextSlot = 0
        }
        dayIndexCache.clear()
        agendaCache.clear()
        timelineCache.clear()
    }

    fun peekDayIndex(
        events: List<CalendarEvent>,
        start: LocalDate,
        end: LocalDate,
        zone: ZoneId,
    ): DayIndexedOccurrences? {
        val key = RangeKey(fingerprintOf(events), start, end, zone)
        return dayIndexCache[key]
    }

    fun getOrComputeDayIndex(
        events: List<CalendarEvent>,
        start: LocalDate,
        end: LocalDate,
        zone: ZoneId,
    ): DayIndexedOccurrences {
        val key = RangeKey(fingerprintOf(events), start, end, zone)
        dayIndexCache[key]?.let { return it }

        val occurrences = RecurrenceEngine.expandEvents(events, start, end, zone)
        val map = HashMap<LocalDate, MutableList<EventOccurrence>>(48)
        for (occ in occurrences) {
            val first = maxOf(start, occ.startDate)
            val last = minOf(end, occ.endDateInclusive)
            var d = first
            while (!d.isAfter(last)) {
                map.getOrPut(d) { ArrayList(4) }.add(occ)
                d = d.plusDays(1)
            }
        }
        val result = DayIndexedOccurrences(occurrences = occurrences, byDay = map)
        dayIndexCache[key] = result
        return result
    }

    fun getOrComputeAgendaSections(
        events: List<CalendarEvent>,
        startDate: LocalDate,
        endDate: LocalDate,
        zone: ZoneId,
    ): List<AgendaDaySection> {
        val key = RangeKey(fingerprintOf(events), startDate, endDate, zone)
        agendaCache[key]?.let { return it }
        val sections = buildContinuousAgendaSections(events, startDate, endDate, zone)
        agendaCache[key] = sections
        return sections
    }

    fun peekTimelinePage(
        events: List<CalendarEvent>,
        pageStart: LocalDate,
        dayCount: Int,
        zone: ZoneId,
    ): TimelinePageProjection? {
        val key = TimelineKey(fingerprintOf(events), pageStart, dayCount, zone)
        return timelineCache[key]
    }

    fun getOrComputeTimelinePage(
        events: List<CalendarEvent>,
        pageStart: LocalDate,
        dayCount: Int,
        zone: ZoneId,
    ): TimelinePageProjection {
        val key = TimelineKey(fingerprintOf(events), pageStart, dayCount, zone)
        timelineCache[key]?.let { return it }

        val pageEnd = pageStart.plusDays((dayCount - 1).toLong())
        val days = List(dayCount) { pageStart.plusDays(it.toLong()) }
        val occurrences = RecurrenceEngine.expandEvents(
            events = events,
            rangeStart = pageStart.minusDays(1),
            rangeEnd = pageEnd.plusDays(1),
            displayZone = zone,
        )
        val (allDayByDay, positionedByDay) = TimelineLayout.splitAllDayAndTimed(occurrences, days, zone)
        val projection = TimelinePageProjection(
            allDayByDay = allDayByDay,
            positionedByDay = positionedByDay,
            hasAnyAllDay = allDayByDay.values.any { it.isNotEmpty() },
        )
        timelineCache[key] = projection
        return projection
    }
}

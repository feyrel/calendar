package org.feyrel.calendar.parser

import org.feyrel.calendar.model.RecurrenceFrequency
import org.feyrel.calendar.model.RecurrenceRule
import org.feyrel.calendar.model.ReminderSpec
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.format.TextStyle
import java.util.Locale

/**
 * Deterministic, local, pure-Kotlin live plaintext event parser.
 *
 * Uses a token-claim design to expose explicit token spans and strict
 * ambiguity/error diagnostics rather than silently guessing incomplete or
 * invalid input.
 */
class PlaintextEventParser {

    private data class LexToken(
        /** The word without trailing sentence punctuation. Every pattern matches this. */
        val text: String,
        val lower: String,
        /** The word as typed. Only the title keeps punctuation. */
        val raw: String,
        val start: Int,
        val endExclusive: Int,
    ) {
        /** A "!" that does not introduce a reminder is an exclamation mark. */
        val isExclamation: Boolean
            get() = text.startsWith('!') && text.getOrNull(1)?.isDigit() != true

        /** True when a single trailing '!' was stripped as sentence punctuation from this word. */
        val hasSingleTrailingExclamation: Boolean
            get() = raw.length == text.length + 1 && raw.endsWith('!')
    }

    private data class ResolvedRange(val start: LocalTime?, val end: LocalTime?)

    private sealed interface DateMatch {
        /** Index of the last token the date form occupies. */
        val lastIndex: Int
    }

    private data class DateForm(
        val start: LocalDate,
        val endInclusive: LocalDate,
        override val lastIndex: Int,
        /** The same day in the current year when a year-less date had passed and moved on. */
        val rolledFrom: LocalDate? = null,
    ) : DateMatch

    private data class RejectedDate(
        override val lastIndex: Int,
        val diagnostic: ParseDiagnostic,
    ) : DateMatch

    private data class MonthlyDay(val day: Int, val first: Int, val last: Int, val makesRule: Boolean)

    private data class DurationMatch(val minutes: Int?, val lastIndex: Int)

    private data class SpanTimeMatch(val time: LocalTime, val lastIndex: Int, val span: Pair<Int, Int>)

    private data class ContinuousTimedSpan(
        val firstIdx: Int,
        val lastIdx: Int,
        val startDate: LocalDate,
        val startTime: LocalTime,
        val endDate: LocalDate,
        val endTime: LocalTime,
        val d1Span: Pair<Int, Int>,
        val t1Span: Pair<Int, Int>,
        val d2Span: Pair<Int, Int>,
        val t2Span: Pair<Int, Int>,
    )

    private data class ParsedTimeEndpoint(
        val time: LocalTime?,
        val hour24: Int?,
        val isBareHour: Boolean,
        val textLength: Int,
        val isExplicit24OrMeridiem: Boolean,
    )

    companion object {
        // A modifier can start a chain or follow another modifier without whitespace.
        // Match quoted locations and URLs first so their punctuation stays literal.
        // A time range, a spaced "5 pm" and a dot-date range are single tokens even
        // though they contain spaces. A bare range glued to a modifier or to more
        // hyphens ("9-5@office", "15-12-2026") is left for the ordinary word rule.
        // The quantifiers are possessive so a range is never shortened to make a match.
        private val TOKEN_REGEX = Regex(
            """(?i:\d{1,2}+(?::\d{2})?+(?:\s*+(?:am|pm))?+\s*+-\s*+\d{1,2}+(?::\d{2})?+(?:\s*+(?:am|pm))?+)(?![\p{L}\p{N}@#-:/]|\.\d)""" +
                """|(?i:\d{1,2}+(?::\d{2})?+\s+(?:am|pm))(?![\p{L}\p{N}])""" +
                """|\d{1,2}+\.\d{1,2}+(?:\.(?:\d{2}|\d{4}))?+\s*+-\s*+\d{1,2}+\.\d{1,2}+(?:\.(?:\d{2}|\d{4}))?+(?![\p{L}\p{N}@#-./])""" +
                """|@"[^"]*(?:"[^\s@!#]*|\z)|@[A-Za-z][A-Za-z0-9+.-]*://\S+|@[^\s!#]*|[!#][^\s@!#]*|[^\s@!#]\S*""",
        )
        private val MODIFIER_START_RE = Regex("[@!#]")
        private val EMAIL_TOKEN_RE = Regex("""[^\s@:!#]+@[^\s@!#.]+(?:\.[^\s@!#.]+)+""")
        private val BARE_HOUR_RE = Regex("""\d+""")
        private val BARE_HOUR_2D_RE = Regex("""\d{1,2}""")
        private val DECIMAL_OR_INT_RE = Regex("""^\d+(?:[.,]\d+)?$""")
        private val ISO_DATE_RE = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""")
        private val YEAR_RE = Regex("""^\d{4}$""")
        private const val MIN_EXPLICIT_YEAR = 1900
        private const val MAX_EXPLICIT_YEAR = 2199
        private val ORDINAL_SUFFIX_RE = Regex("""(?:st|nd|rd|th|-?(?:го|е))$""")
        private val ORDINAL_DAY_RE = Regex("""^\d{1,2}(?:st|nd|rd|th|-?(?:го|е))$""")
        private val MONTH_DAY_RE = Regex("""^\d{1,2}(?:st|nd|rd|th|-?(?:го|е))?$""")
        private val DAY_OF_MONTH_LEADS = setOf("on", "the")
        private val DAY_OF_MONTH_DATE_WORDS = setOf("числа", "число", "чисел")
        private val MONTHLY_DAY_LEADS = setOf("every", "on", "the", "каждый", "каждую", "каждое", "каждые")
        private val MONTHLY_EVERY_MODIFIERS = setOf("каждое", "каждого", "каждый")
        private val MONTH_ARTICLES = setOf("the", "each", "a", "every")
        private val MONTHLY_GENITIVE_WORDS = setOf("месяца", "месяц")
        private val COUNT_RE = Regex("""^[xх](\d+)$""")
        private val COUNT_WORDS = setOf("times", "раз", "раза")
        private val COUNT_NUMBER_RE = Regex("""[+-]?\d+""")
        private const val MAX_COUNT = 999
        private val RU_LOCALE: Locale = Locale.forLanguageTag("ru")
        private val DAY_MONTH_FMT_EN: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        private val DAY_MONTH_FMT_RU: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", RU_LOCALE)
        private val NOTICE_DATE_FMT_EN: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        private val NOTICE_DATE_FMT_RU: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", RU_LOCALE)
        private val NOTICE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
        private val NOTICE_TIME_12_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
        private val DOT_DATE_RE = Regex("""^(\d{1,2})\.(\d{1,2})(?:\.(\d{2}|\d{4}))?$""")
        private val DECIMAL_LOOKING_RE = Regex("""^(\d)\.(\d)$""")
        private val DOT_DATE_RANGE_RE = Regex("""^(\d{1,2})\.(\d{1,2})(?:\.(\d{2}|\d{4}))?\s*-\s*(\d{1,2})\.(\d{1,2})(?:\.(\d{2}|\d{4}))?$""")
        private val SLASH_DATE_RE = Regex("""^(\d{1,2})/(\d{1,2})(?:/(\d{2}|\d{4}))?$""")
        private val TIME_24_RE = Regex("""^(\d{1,2}):(\d{2})$""")
        private val TIME_12_RE = Regex("""^(\d{1,2})(?::(\d{2}))?\s*(am|pm)$""")
        private val TIME_RANGE_RE = Regex("""^(\d{1,2}(?::\d{2})?(?:\s*(?:am|pm))?)\s*-\s*(\d{1,2}(?::\d{2})?(?:\s*(?:am|pm))?)$""")
        private val TIME_PART_RE = Regex("""^(\d{1,2})(?::(\d{2}))?\s*(am|pm)?$""")
        private val REMINDER_VAL_RE = Regex(
            """^(\d+)(m|min|mins|minute|minutes|h|hr|hrs|hour|hours|d|day|days|м|мин|минута|минуты|минуту|минут|ч|час|часа|часов|д|дн|дня|дней|день)?$""",
        )
        private val REMINDER_MIN_UNITS = setOf("m", "min", "mins", "minute", "minutes", "м", "мин", "минута", "минуты", "минуту", "минут")
        private val REMINDER_HOUR_UNITS = setOf("h", "hr", "hrs", "hour", "hours", "ч", "час", "часа", "часов")
        private val REMINDER_DAY_UNITS = setOf("d", "day", "days", "д", "дн", "дня", "дней", "день")
        private val REMINDER_SPACED_UNITS = REMINDER_MIN_UNITS + REMINDER_HOUR_UNITS + REMINDER_DAY_UNITS
        private val DURATION_MIN_WORDS = setOf("m", "min", "mins", "minute", "minutes", "м", "мин", "минута", "минуты", "минуту", "минут")
        private val DURATION_HOUR_WORDS = setOf("h", "hr", "hrs", "hour", "hours", "ч", "час", "часа", "часов")
        private val DURATION_UNIT_WORDS = DURATION_MIN_WORDS + DURATION_HOUR_WORDS
        private val DURATION_COMPOUND_RE = Regex("""^(?:(\d+)(?:h|ч))?(?:(\d+)(?:m|м))?$""")
        private val DURATION_HOUR_INT_TOKEN_RE = Regex("""^(\d+)(?:h|hr|hrs|hour|hours|ч|час|часа|часов)$""")
        private val DURATION_MIN_INT_TOKEN_RE = Regex("""^(\d+)(?:m|min|mins|minute|minutes|м|мин|минута|минуты|минуту|минут)$""")
        private val DURATION_UNIT_RE = Regex(
            """^(\d+(?:[.,]\d+)?)(m|min|mins|minute|minutes|h|hr|hrs|hour|hours|м|мин|минута|минуты|минуту|минут|ч|час|часа|часов)$""",
        )
        private val CALENDAR_TAG_RE = Regex("""^#([\p{L}\p{N}_\-]+)$""")
        private val BARE_HOUR_RANGE_RE = Regex("""^(\d{1,2})\s*-\s*(\d{1,2})$""")
        private val SENTENCE_PUNCTUATION = charArrayOf('.', ',', ';', ':', '!', '?')

        private fun normalizeLower(raw: String): String = raw.lowercase(Locale.ROOT).replace('ё', 'е')

        // Each replacement is one character for one character, so spans that address the
        // normalized text also address what the user typed.
        private fun plainEquivalent(c: Char): Char = when (c) {
            '\u201C', '\u201D', '\u201E', '\u201F', '\u00AB', '\u00BB' -> '"'
            '\u2013', '\u2014', '\u2015', '\u2212' -> '-'
            '\u00A0', '\u202F', '\u2007' -> ' '
            else -> c
        }

        private val WEEKDAYS: Map<String, DayOfWeek> = mapOf(
            "mon" to DayOfWeek.MONDAY, "monday" to DayOfWeek.MONDAY, "mondays" to DayOfWeek.MONDAY,
            "пн" to DayOfWeek.MONDAY, "пон" to DayOfWeek.MONDAY, "понедельник" to DayOfWeek.MONDAY,
            "понедельника" to DayOfWeek.MONDAY, "понедельнику" to DayOfWeek.MONDAY,
            "понедельникам" to DayOfWeek.MONDAY, "понедельники" to DayOfWeek.MONDAY,
            "tue" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY, "tuesday" to DayOfWeek.TUESDAY, "tuesdays" to DayOfWeek.TUESDAY,
            "вт" to DayOfWeek.TUESDAY, "вторник" to DayOfWeek.TUESDAY,
            "вторника" to DayOfWeek.TUESDAY, "вторнику" to DayOfWeek.TUESDAY,
            "вторникам" to DayOfWeek.TUESDAY, "вторники" to DayOfWeek.TUESDAY,
            "wed" to DayOfWeek.WEDNESDAY, "wednesday" to DayOfWeek.WEDNESDAY, "wednesdays" to DayOfWeek.WEDNESDAY,
            "ср" to DayOfWeek.WEDNESDAY, "среда" to DayOfWeek.WEDNESDAY,
            "среду" to DayOfWeek.WEDNESDAY, "среде" to DayOfWeek.WEDNESDAY,
            "среды" to DayOfWeek.WEDNESDAY, "средам" to DayOfWeek.WEDNESDAY,
            "thu" to DayOfWeek.THURSDAY, "thur" to DayOfWeek.THURSDAY, "thurs" to DayOfWeek.THURSDAY, "thursday" to DayOfWeek.THURSDAY, "thursdays" to DayOfWeek.THURSDAY,
            "чт" to DayOfWeek.THURSDAY, "чет" to DayOfWeek.THURSDAY, "четверг" to DayOfWeek.THURSDAY,
            "четверга" to DayOfWeek.THURSDAY, "четвергу" to DayOfWeek.THURSDAY,
            "четвергам" to DayOfWeek.THURSDAY, "четверги" to DayOfWeek.THURSDAY,
            "fri" to DayOfWeek.FRIDAY, "friday" to DayOfWeek.FRIDAY, "fridays" to DayOfWeek.FRIDAY,
            "пт" to DayOfWeek.FRIDAY, "пят" to DayOfWeek.FRIDAY, "пятница" to DayOfWeek.FRIDAY,
            "пятницу" to DayOfWeek.FRIDAY, "пятнице" to DayOfWeek.FRIDAY,
            "пятницы" to DayOfWeek.FRIDAY, "пятницам" to DayOfWeek.FRIDAY,
            "sat" to DayOfWeek.SATURDAY, "saturday" to DayOfWeek.SATURDAY, "saturdays" to DayOfWeek.SATURDAY,
            "сб" to DayOfWeek.SATURDAY, "суб" to DayOfWeek.SATURDAY, "суббота" to DayOfWeek.SATURDAY,
            "субботу" to DayOfWeek.SATURDAY, "субботе" to DayOfWeek.SATURDAY,
            "субботы" to DayOfWeek.SATURDAY, "субботам" to DayOfWeek.SATURDAY,
            "sun" to DayOfWeek.SUNDAY, "sunday" to DayOfWeek.SUNDAY, "sundays" to DayOfWeek.SUNDAY,
            "вс" to DayOfWeek.SUNDAY, "вск" to DayOfWeek.SUNDAY, "воскр" to DayOfWeek.SUNDAY,
            "воскресенье" to DayOfWeek.SUNDAY, "воскресение" to DayOfWeek.SUNDAY,
            "воскресенья" to DayOfWeek.SUNDAY, "воскресенью" to DayOfWeek.SUNDAY,
            "воскресеньям" to DayOfWeek.SUNDAY, "воскресеньи" to DayOfWeek.SUNDAY,
        )

        private val MONTHS: Map<String, Month> = mapOf(
            "jan" to Month.JANUARY, "january" to Month.JANUARY,
            "янв" to Month.JANUARY, "январь" to Month.JANUARY, "января" to Month.JANUARY, "январе" to Month.JANUARY, "январю" to Month.JANUARY,
            "feb" to Month.FEBRUARY, "february" to Month.FEBRUARY,
            "фев" to Month.FEBRUARY, "февр" to Month.FEBRUARY, "февраль" to Month.FEBRUARY, "февраля" to Month.FEBRUARY, "феврале" to Month.FEBRUARY, "февралю" to Month.FEBRUARY,
            "mar" to Month.MARCH, "march" to Month.MARCH,
            "мар" to Month.MARCH, "март" to Month.MARCH, "марта" to Month.MARCH, "марте" to Month.MARCH, "марту" to Month.MARCH,
            "apr" to Month.APRIL, "april" to Month.APRIL,
            "апр" to Month.APRIL, "апрель" to Month.APRIL, "апреля" to Month.APRIL, "апреле" to Month.APRIL, "апрелю" to Month.APRIL,
            "may" to Month.MAY,
            "май" to Month.MAY, "мая" to Month.MAY, "мае" to Month.MAY, "маю" to Month.MAY,
            "jun" to Month.JUNE, "june" to Month.JUNE,
            "июн" to Month.JUNE, "июнь" to Month.JUNE, "июня" to Month.JUNE, "июне" to Month.JUNE, "июню" to Month.JUNE,
            "jul" to Month.JULY, "july" to Month.JULY,
            "июл" to Month.JULY, "июль" to Month.JULY, "июля" to Month.JULY, "июле" to Month.JULY, "июлю" to Month.JULY,
            "aug" to Month.AUGUST, "august" to Month.AUGUST,
            "авг" to Month.AUGUST, "август" to Month.AUGUST, "августа" to Month.AUGUST, "августе" to Month.AUGUST, "августу" to Month.AUGUST,
            "sep" to Month.SEPTEMBER, "sept" to Month.SEPTEMBER, "september" to Month.SEPTEMBER,
            "сен" to Month.SEPTEMBER, "сент" to Month.SEPTEMBER, "сентябрь" to Month.SEPTEMBER, "сентября" to Month.SEPTEMBER, "сентябре" to Month.SEPTEMBER, "сентябрю" to Month.SEPTEMBER,
            "oct" to Month.OCTOBER, "october" to Month.OCTOBER,
            "окт" to Month.OCTOBER, "октябрь" to Month.OCTOBER, "октября" to Month.OCTOBER, "октябре" to Month.OCTOBER, "октябрю" to Month.OCTOBER,
            "nov" to Month.NOVEMBER, "november" to Month.NOVEMBER,
            "ноя" to Month.NOVEMBER, "нояб" to Month.NOVEMBER, "ноябрь" to Month.NOVEMBER, "ноября" to Month.NOVEMBER, "ноябре" to Month.NOVEMBER, "ноябрю" to Month.NOVEMBER,
            "dec" to Month.DECEMBER, "december" to Month.DECEMBER,
            "дек" to Month.DECEMBER, "декабрь" to Month.DECEMBER, "декабря" to Month.DECEMBER, "декабре" to Month.DECEMBER, "декабрю" to Month.DECEMBER,
        )

        private val RELATIVE_DATE_OFFSETS = mapOf(
            "today" to 0L, "tod" to 0L, "сегодня" to 0L,
            "tomorrow" to 1L, "tmr" to 1L, "завтра" to 1L,
            "послезавтра" to 2L,
        )
        private val ORPHAN_PREPOSITIONS = setOf("at", "on", "for", "в", "во", "на", "по")
        private val AT_PREPOSITIONS = setOf("at", "в")
        private val RELATIVE_START_PREPS = setOf("in", "через")
        private val DURATION_PREPS = setOf("for", "на")
        private val UNTIL_WORDS = setOf("until", "до")
        private val RANGE_START_PREPS = setOf("from", "с")
        private val RANGE_TO_PREPS_EN = setOf("to", "through", "-")
        private val RANGE_TO_PREPS_RU = setOf("по", "до", "-")
        private val SPAN_CONNECTORS = setOf("-", "to", "до", "по")
        private val AND_WORDS = setOf("and", "и")
        private val EVERY_WORDS = setOf("every", "каждый", "каждую", "каждое", "каждые")
        private val OTHER_WORDS = setOf("other", "второй", "вторую", "второе", "вторые")
        private val DATE_DETERMINERS_NEXT = setOf("next", "следующий", "следующая", "следующее", "следующую", "след")
        private val DATE_DETERMINERS_THIS = setOf("this", "этот", "эта", "это", "эту", "ближайший", "ближайшая", "ближайшее", "ближайшую")
        private val DATE_DETERMINERS = DATE_DETERMINERS_NEXT + DATE_DETERMINERS_THIS
        private val DAY_OFFSET_UNITS: Map<String, ChronoUnit> = mapOf(
            "day" to ChronoUnit.DAYS, "days" to ChronoUnit.DAYS,
            "день" to ChronoUnit.DAYS, "дня" to ChronoUnit.DAYS, "дней" to ChronoUnit.DAYS,
            "week" to ChronoUnit.WEEKS, "weeks" to ChronoUnit.WEEKS,
            "неделя" to ChronoUnit.WEEKS, "недели" to ChronoUnit.WEEKS, "недель" to ChronoUnit.WEEKS, "неделю" to ChronoUnit.WEEKS,
            "month" to ChronoUnit.MONTHS, "months" to ChronoUnit.MONTHS,
            "месяц" to ChronoUnit.MONTHS, "месяца" to ChronoUnit.MONTHS, "месяцев" to ChronoUnit.MONTHS,
            "year" to ChronoUnit.YEARS, "years" to ChronoUnit.YEARS,
            "год" to ChronoUnit.YEARS, "года" to ChronoUnit.YEARS, "лет" to ChronoUnit.YEARS,
        )
        private const val MAX_DAY_OFFSET = 36600
        private val NOON_WORDS = setOf("noon", "midday", "полдень")
        private val MIDNIGHT_WORDS = setOf("midnight", "полночь")
        private val WEEKDAY_PLURALS = setOf(
            "mondays", "tuesdays", "wednesdays", "thursdays", "fridays", "saturdays", "sundays",
            "понедельникам", "понедельники", "вторникам", "вторники", "средам", "четвергам", "четверги", "пятницам", "субботам", "воскресеньям",
        )
        private val WEEKDAY_ABBREVS = setOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")
        private val IN_WORDS = setOf("в", "во")
        private val WEEKDAY_NOUNS = setOf("weekday", "weekdays", "будни", "будний", "будням")
        private val WEEKEND_NOUNS = setOf("weekend", "weekends", "выходные", "выходной", "выходным")
        private val WEEKEND_DAYS = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        private val DAY_UNIT_SINGULAR = setOf("day", "день")
        private val WEEK_UNIT_SINGULAR = setOf("week", "неделя", "неделю")
        private val MONTH_UNIT_SINGULAR = setOf("month", "месяц")
        private val YEAR_UNIT_SINGULAR = setOf("year", "год")
        private val DAILY_KEYWORDS = setOf("daily", "ежедневно")
        private val WEEKLY_KEYWORDS = setOf("weekly", "еженедельно")
        private val MONTHLY_KEYWORDS = setOf("monthly", "ежемесячно")
        private val YEARLY_KEYWORDS = setOf("yearly", "annually", "ежегодно")
        private val RECURRENCE_UNITS: Map<String, RecurrenceFrequency> = mapOf(
            "day" to RecurrenceFrequency.DAILY, "days" to RecurrenceFrequency.DAILY,
            "день" to RecurrenceFrequency.DAILY, "дня" to RecurrenceFrequency.DAILY, "дней" to RecurrenceFrequency.DAILY,
            "week" to RecurrenceFrequency.WEEKLY, "weeks" to RecurrenceFrequency.WEEKLY,
            "неделя" to RecurrenceFrequency.WEEKLY, "недели" to RecurrenceFrequency.WEEKLY, "недель" to RecurrenceFrequency.WEEKLY, "неделю" to RecurrenceFrequency.WEEKLY,
            "month" to RecurrenceFrequency.MONTHLY, "months" to RecurrenceFrequency.MONTHLY,
            "месяц" to RecurrenceFrequency.MONTHLY, "месяца" to RecurrenceFrequency.MONTHLY, "месяцев" to RecurrenceFrequency.MONTHLY,
            "year" to RecurrenceFrequency.YEARLY, "years" to RecurrenceFrequency.YEARLY,
            "год" to RecurrenceFrequency.YEARLY, "года" to RecurrenceFrequency.YEARLY, "лет" to RecurrenceFrequency.YEARLY,
        )

        fun syntaxHelp(locale: Locale = Locale.ENGLISH): List<SyntaxHelpItem> = ParserStrings.syntaxHelp(locale)
    }

    fun parse(input: String, context: ParseContext): ParseResult {
        val strings = ParserStrings.forLocale(context.locale)
        val displayLocale = ParserStrings.displayLocale(context.locale)
        val dayMonthFmt = if (ParserStrings.isRussianLocale(context.locale)) DAY_MONTH_FMT_RU else DAY_MONTH_FMT_EN
        val noticeDateFmt = if (ParserStrings.isRussianLocale(context.locale)) NOTICE_DATE_FMT_RU else NOTICE_DATE_FMT_EN
        val nowZdt = ZonedDateTime.now(context.clock).withZoneSameInstant(context.zoneId)
        val today = nowZdt.toLocalDate()
        // Everything after a "//" that starts a word is the note, kept exactly as typed.
        val noteStart = noteStartIndex(input)
        val note = if (noteStart < 0) "" else input.substring(noteStart + 2).trim()
        val tokens = tokenize(normalizeTypography(if (noteStart < 0) input else input.substring(0, noteStart)))
        val used = BooleanArray(tokens.size)
        val spans = mutableListOf<TokenSpan>()
        val diagnostics = mutableListOf<ParseDiagnostic>()

        val slotStart = context.preselectedStartTime
        val slotDuration = slotStart?.let {
            (context.preselectedDurationMinutes ?: context.defaultDurationMinutes).coerceAtLeast(1)
        }
        if (input.isBlank()) {
            val slotEnd = context.preselectedDate?.let { date ->
                slotStart?.let { date.atTime(it).plusMinutes(requireNotNull(slotDuration).toLong()) }
            }
            return ParseResult(
                rawInput = input,
                title = "",
                startDate = context.preselectedDate,
                endDateInclusive = slotEnd?.toLocalDate() ?: context.preselectedDate,
                dateFromPreselection = context.preselectedDate != null,
                allDay = slotStart == null,
                startTime = slotStart,
                endTime = slotEnd?.toLocalTime(),
                durationMinutes = slotDuration,
                usedDefaultDuration = false,
                recurrenceRule = null,
                calendarId = context.defaultCalendarId,
                calendarName = context.availableCalendars.find { it.id == context.defaultCalendarId }?.name,
                reminders = emptyList(),
                spans = emptyList(),
                diagnostics = emptyList(),
                zoneId = context.zoneId,
            )
        }

        // 1. Calendar #tag
        var matchedCalendarId: String? = context.defaultCalendarId
        var matchedCalendarName: String? = context.availableCalendars.find { it.id == context.defaultCalendarId }?.name
        var foundCalendarTag = false
        for (i in tokens.indices) {
            val tok = tokens[i]
            if (!tok.text.startsWith('#')) continue
            used[i] = true
            val tag = CALENDAR_TAG_RE.matchEntire(tok.text)?.groupValues?.get(1)
            if (tag == null) {
                diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.useCalendarTag, tok.start, tok.endExclusive)
                spans += TokenSpan(tok.start, tok.endExclusive, SpanKind.ERROR)
                continue
            }
            val normTag = normalizeLower(tag)
            val cal = context.availableCalendars.find {
                it.name.equals(tag, ignoreCase = true) || normalizeLower(it.name) == normTag
            }
            if (cal != null) {
                if (foundCalendarTag) {
                    diagnostics += ParseDiagnostic(
                        DiagnosticSeverity.AMBIGUITY,
                        strings.multipleCalendarTags(cal.name),
                        tok.start,
                        tok.endExclusive,
                    )
                    spans += TokenSpan(tok.start, tok.endExclusive, SpanKind.AMBIGUOUS)
                } else {
                    spans += TokenSpan(tok.start, tok.endExclusive, SpanKind.CALENDAR)
                }
                matchedCalendarId = cal.id
                matchedCalendarName = cal.name
                foundCalendarTag = true
            } else if (tag.all { it.isDigit() }) {
                // "#123" is an issue or room number, not a calendar nobody named.
                used[i] = false
            } else {
                diagnostics += ParseDiagnostic(
                    DiagnosticSeverity.AMBIGUITY,
                    strings.unknownCalendar(tag, context.availableCalendars.map { it.name }),
                    tok.start,
                    tok.endExclusive,
                )
                spans += TokenSpan(tok.start, tok.endExclusive, SpanKind.AMBIGUOUS)
            }
        }

        // 1b. Location (@discord or @"Room 204")
        var location = ""
        var foundLocation = false
        for (i in tokens.indices) {
            val tok = tokens[i]
            if (!tok.text.startsWith('@')) continue
            used[i] = true
            val quoted = tok.text.startsWith("@\"")
            val closingQuote = if (quoted) tok.text.indexOf('"', startIndex = 2) else -1
            val extracted = when {
                !quoted -> tok.text.substring(1)
                closingQuote < 0 -> ""
                else -> tok.text.substring(2, closingQuote).trim()
            }
            val error = when {
                quoted && closingQuote < 0 -> strings.closeQuotedLocation
                quoted && closingQuote != tok.text.lastIndex -> strings.addSpaceAfterQuotedLocation
                extracted.isEmpty() -> strings.addLocationAfterAt
                else -> null
            }
            when {
                error != null -> {
                    diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, error, tok.start, tok.endExclusive)
                    spans += TokenSpan(tok.start, tok.endExclusive, SpanKind.ERROR)
                }
                foundLocation -> {
                    diagnostics += ParseDiagnostic(
                        DiagnosticSeverity.AMBIGUITY,
                        strings.multipleLocations(extracted),
                        tok.start,
                        tok.endExclusive,
                    )
                    spans += TokenSpan(tok.start, tok.endExclusive, SpanKind.AMBIGUOUS)
                    location = extracted
                }
                else -> {
                    location = extracted
                    foundLocation = true
                    spans += TokenSpan(tok.start, tok.endExclusive, SpanKind.LOCATION)
                }
            }
        }

        // 2. Reminders (!30m, !1h, !1d, !10 — plus keyboard-magnetized "word! 10m" / "! 10m")
        val reminders = mutableListOf<ReminderSpec>()
        val trailingExclamationClaimed = BooleanArray(tokens.size)
        fun recordReminder(body: String, displayText: String, spanStart: Int, spanEnd: Int) {
            val valMatch = REMINDER_VAL_RE.matchEntire(body)
            if (valMatch == null) {
                diagnostics += ParseDiagnostic(
                    DiagnosticSeverity.ERROR,
                    strings.invalidReminder(displayText),
                    spanStart,
                    spanEnd,
                )
                spans += TokenSpan(spanStart, spanEnd, SpanKind.ERROR)
                return
            }
            val amount = valMatch.groupValues[1].toIntOrNull()?.toLong()
            val unit = valMatch.groupValues[2]
            val minutes = when {
                amount == null -> null
                unit.isEmpty() || unit in REMINDER_MIN_UNITS -> amount
                unit in REMINDER_HOUR_UNITS -> amount * 60
                unit in REMINDER_DAY_UNITS -> amount * 1440
                else -> null
            }
            if (minutes == null || minutes < 0 || minutes > 43200) {
                diagnostics += ParseDiagnostic(
                    DiagnosticSeverity.ERROR,
                    strings.reminderOutOfRange(displayText),
                    spanStart,
                    spanEnd,
                )
                spans += TokenSpan(spanStart, spanEnd, SpanKind.ERROR)
            } else {
                reminders += ReminderSpec(minutes.toInt())
                spans += TokenSpan(spanStart, spanEnd, SpanKind.REMINDER)
            }
        }
        for (i in tokens.indices) {
            val tok = tokens[i]
            if (!used[i] && tok.text.startsWith('!') && !tok.isExclamation) {
                used[i] = true
                recordReminder(tok.lower.substring(1), tok.text, tok.start, tok.endExclusive)
                continue
            }
            val isBangOpener = (!used[i] && tok.text == "!") || tok.hasSingleTrailingExclamation
            if (isBangOpener && i + 1 < tokens.size && !used[i + 1]) {
                val next = tokens[i + 1]
                val spacedUnit = if (
                    i + 2 < tokens.size && !used[i + 2] &&
                    BARE_HOUR_RE.matches(next.text) &&
                    tokens[i + 2].lower in REMINDER_SPACED_UNITS &&
                    (tok.text == "!" || tokens[i + 2].lower !in DAY_OFFSET_UNITS)
                ) tokens[i + 2] else null
                val spanStart = if (tok.text == "!") tok.start else tok.endExclusive
                if (spacedUnit != null) {
                    if (tok.text == "!") used[i] = true else trailingExclamationClaimed[i] = true
                    used[i + 1] = true
                    used[i + 2] = true
                    recordReminder(next.lower + spacedUnit.lower, "! ${next.text} ${spacedUnit.text}", spanStart, spacedUnit.endExclusive)
                    continue
                }
                if (isSpacedReminderCandidate(tokens, i + 1)) {
                    if (tok.text == "!") used[i] = true else trailingExclamationClaimed[i] = true
                    used[i + 1] = true
                    recordReminder(next.lower, "! ${next.text}", spanStart, next.endExclusive)
                }
            }
        }

        // 3. Recurrence ("every ...", "daily", "weekly", "monthly", "yearly", "weekdays", or 2+ weekdays like "mon wed fri")
        var recurrenceRule: RecurrenceRule? = null
        var recurrenceStartDate: LocalDate? = null
        val recMatch = extractRecurrence(tokens, used, today, spans, diagnostics, strings)
        if (recMatch != null) {
            recurrenceRule = recMatch.first
            recurrenceStartDate = recMatch.second
        }

        // 3b. A day of the month: "monthly on the 15th", "every 1st of the month"
        val monthlyDay = findMonthlyDay(tokens, used, recurrenceRule?.frequency == RecurrenceFrequency.MONTHLY, today, strings, displayLocale)
        if (monthlyDay != null) {
            val existing = recurrenceRule
            for (k in monthlyDay.first..monthlyDay.last) used[k] = true
            val from = tokens[monthlyDay.first].start
            val to = tokens[monthlyDay.last].endExclusive
            when {
                monthlyDay.makesRule && existing != null && existing.frequency != RecurrenceFrequency.MONTHLY -> {
                    diagnostics += ParseDiagnostic(
                        DiagnosticSeverity.AMBIGUITY,
                        strings.monthlyDayNeedsMonthlyRule,
                        from,
                        to,
                    )
                    spans += TokenSpan(from, to, SpanKind.AMBIGUOUS)
                }
                monthlyDay.day !in 1..31 -> {
                    diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.dayOfMonthOutOfRange, from, to)
                    spans += TokenSpan(from, to, SpanKind.ERROR)
                }
                else -> {
                    spans += TokenSpan(from, to, SpanKind.RECURRENCE)
                    recurrenceRule = existing ?: RecurrenceRule(RecurrenceFrequency.MONTHLY)
                    recurrenceStartDate = nextDayOfMonthOnOrAfter(today, monthlyDay.day)
                }
            }
        }

        // 4. Optional "until <date>" / "до <date>" attached to recurrence, in every date form
        var untilSpan: TokenSpan? = null
        if (recurrenceRule != null) {
            for (i in tokens.indices) {
                if (used[i] || tokens[i].lower !in UNTIL_WORDS) continue
                if (tokens[i].lower == "до" && i >= 2 && tokens[i - 2].lower == "с" &&
                    parseTimeEndpoint(tokens[i - 1]) != null &&
                    i + 1 < tokens.size && !used[i + 1] && parseTimeEndpoint(tokens[i + 1]) != null
                ) {
                    continue
                }
                val match = if (i + 1 < tokens.size && !used[i + 1]) matchDateForm(tokens, used, i + 1, today, strings, displayLocale) else null
                // A word that is no date at all leaves "until" in the title, as before.
                if (match == null) continue
                for (k in i..match.lastIndex) used[k] = true
                when (match) {
                    is DateForm -> {
                        val from = tokens[i].start
                        val to = tokens[match.lastIndex].endExclusive
                        when {
                            match.start != match.endInclusive -> {
                                diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.singleDateAfterUntil, from, to)
                                spans += TokenSpan(from, to, SpanKind.ERROR)
                            }
                            untilSpan != null -> {
                                diagnostics += ParseDiagnostic(DiagnosticSeverity.AMBIGUITY, strings.oneUntilDate, from, to)
                                spans += TokenSpan(from, to, SpanKind.AMBIGUOUS)
                            }
                            else -> {
                                val span = TokenSpan(from, to, SpanKind.RECURRENCE)
                                untilSpan = span
                                spans += span
                                recurrenceRule = recurrenceRule?.copy(untilDateIso = match.start.toString())
                            }
                        }
                    }
                    is RejectedDate -> {
                        diagnostics += match.diagnostic
                        spans += spanOf(match.diagnostic)
                    }
                }
            }
        }

        // 4b. Optional occurrence count attached to the recurrence ("x7", "7 times", "7 раз")
        if (recurrenceRule != null) {
            var i = 0
            while (i < tokens.size) {
                if (used[i]) {
                    i++
                    continue
                }
                val tok = tokens[i]
                val spelledOut = i + 1 < tokens.size && !used[i + 1] && tokens[i + 1].lower in COUNT_WORDS &&
                    COUNT_NUMBER_RE.matches(tok.text)
                val countText = if (spelledOut) tok.text else COUNT_RE.matchEntire(tok.lower)?.groupValues?.get(1)
                if (countText == null) {
                    i++
                    continue
                }
                val count = countText.toIntOrNull()
                val endIdx = if (spelledOut) i + 1 else i
                for (k in i..endIdx) used[k] = true
                when {
                    count == null || count !in 1..MAX_COUNT -> {
                        diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.countOutOfRange(MAX_COUNT), tok.start, tokens[endIdx].endExclusive)
                        spans += TokenSpan(tok.start, tokens[endIdx].endExclusive, SpanKind.ERROR)
                    }
                    recurrenceRule?.untilDateIso != null -> {
                        diagnostics += ParseDiagnostic(DiagnosticSeverity.AMBIGUITY, strings.countOrUntilConflict, tok.start, tokens[endIdx].endExclusive)
                        spans += TokenSpan(tok.start, tokens[endIdx].endExclusive, SpanKind.AMBIGUOUS)
                    }
                    recurrenceRule?.count != null -> {
                        diagnostics += ParseDiagnostic(DiagnosticSeverity.AMBIGUITY, strings.oneOccurrenceCount, tok.start, tokens[endIdx].endExclusive)
                        spans += TokenSpan(tok.start, tokens[endIdx].endExclusive, SpanKind.AMBIGUOUS)
                    }
                    else -> {
                        spans += TokenSpan(tok.start, tokens[endIdx].endExclusive, SpanKind.RECURRENCE)
                        recurrenceRule = recurrenceRule?.copy(count = count)
                    }
                }
                i = endIdx + 1
            }
        }

        // 5. Explicit Dates, Date Ranges, Continuous Timed Spans & Multi-Date Lists
        var startDate: LocalDate? = null
        var endDateInclusive: LocalDate? = null
        var explicitDateCount = 0
        var firstDateSpan: Pair<Int, Int>? = null
        var lastDateTokenIdx = -1
        val additionalDatesList = mutableListOf<LocalDate>()

        var startTime: LocalTime? = null
        var endTime: LocalTime? = null
        var durationMinutes: Int? = null
        var explicitTimeCount = 0
        var isContinuousTimedSpan = false

        // 5a. Continuous multi-day timed span: "[from|с] <date1> [at|в] <time1> (-|to|до|по) <date2> [at|в] <time2>"
        if (recurrenceRule == null) {
            val spanMatch = findContinuousTimedSpan(tokens, used, today, context.use24HourClock, strings, displayLocale)
            if (spanMatch != null) {
                for (k in spanMatch.firstIdx..spanMatch.lastIdx) used[k] = true
                val sZdt = spanMatch.startDate.atTime(spanMatch.startTime).atZone(context.zoneId)
                val eZdt = spanMatch.endDate.atTime(spanMatch.endTime).atZone(context.zoneId)
                val spanStartChar = tokens[spanMatch.firstIdx].start
                val spanEndChar = tokens[spanMatch.lastIdx].endExclusive
                if (!eZdt.isAfter(sZdt)) {
                    val expr = input.substring(spanStartChar, spanEndChar)
                    val msg = if (spanMatch.endDate.isBefore(spanMatch.startDate)) {
                        strings.endDateBeforeStart(expr)
                    } else {
                        strings.endTimeBeforeStart(expr)
                    }
                    diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, msg, spanStartChar, spanEndChar)
                    spans += TokenSpan(spanStartChar, spanEndChar, SpanKind.ERROR)
                } else {
                    startDate = spanMatch.startDate
                    endDateInclusive = spanMatch.endDate
                    explicitDateCount = 1
                    firstDateSpan = spanStartChar to spanEndChar
                    lastDateTokenIdx = spanMatch.lastIdx
                    startTime = spanMatch.startTime
                    endTime = spanMatch.endTime
                    durationMinutes = ChronoUnit.MINUTES.between(sZdt, eZdt).toInt()
                    explicitTimeCount = 1
                    isContinuousTimedSpan = true
                    spans += TokenSpan(spanMatch.d1Span.first, spanMatch.d1Span.second, SpanKind.DATE)
                    spans += TokenSpan(spanMatch.t1Span.first, spanMatch.t1Span.second, SpanKind.TIME)
                    spans += TokenSpan(spanMatch.d2Span.first, spanMatch.d2Span.second, SpanKind.DATE)
                    spans += TokenSpan(spanMatch.t2Span.first, spanMatch.t2Span.second, SpanKind.TIME)
                }
            }
        }

        fun recordDate(s: LocalDate, e: LocalDate, tokenFirstIdx: Int, tokenLastIdx: Int) {
            val spanStart = tokens[tokenFirstIdx].start
            val spanEnd = tokens[tokenLastIdx].endExclusive
            val prevEndedWithComma = lastDateTokenIdx >= 0 && tokens[lastDateTokenIdx].raw.endsWith(',')
            val connectedByAnd = lastDateTokenIdx >= 0 &&
                tokenFirstIdx == lastDateTokenIdx + 2 &&
                !used[lastDateTokenIdx + 1] &&
                tokens[lastDateTokenIdx + 1].lower in AND_WORDS
            val isConnectedList = explicitDateCount >= 1 &&
                ((prevEndedWithComma && tokenFirstIdx == lastDateTokenIdx + 1) || connectedByAnd)
            val canBatchList = isConnectedList &&
                recurrenceRule == null &&
                !isContinuousTimedSpan &&
                startDate != null &&
                startDate == endDateInclusive &&
                s == e

            explicitDateCount++
            if (explicitDateCount == 1) {
                startDate = s
                endDateInclusive = e
                firstDateSpan = spanStart to spanEnd
                lastDateTokenIdx = tokenLastIdx
                spans += TokenSpan(spanStart, spanEnd, SpanKind.DATE)
            } else if (canBatchList) {
                if (connectedByAnd) used[lastDateTokenIdx + 1] = true
                additionalDatesList += s
                lastDateTokenIdx = tokenLastIdx
                spans += TokenSpan(spanStart, spanEnd, SpanKind.DATE)
            } else {
                diagnostics += ParseDiagnostic(
                    DiagnosticSeverity.AMBIGUITY,
                    strings.multipleDates,
                    spanStart,
                    spanEnd,
                )
                spans += TokenSpan(spanStart, spanEnd, SpanKind.AMBIGUOUS)
            }
        }

        var i = 0
        while (i < tokens.size) {
            if (used[i]) {
                i++
                continue
            }
            val match = matchDateForm(tokens, used, i, today, strings, displayLocale)
            if (match == null) {
                i++
                continue
            }
            for (k in i..match.lastIndex) used[k] = true
            when (match) {
                is DateForm -> {
                    recordDate(match.start, match.endInclusive, i, match.lastIndex)
                    match.rolledFrom?.let { passed ->
                        diagnostics += ParseDiagnostic(
                            DiagnosticSeverity.INFO,
                            strings.dateRolledForward(passed.format(dayMonthFmt), match.start.format(noticeDateFmt)),
                            tokens[i].start,
                            tokens[match.lastIndex].endExclusive,
                        )
                    }
                }
                is RejectedDate -> {
                    diagnostics += match.diagnostic
                    spans += spanOf(match.diagnostic)
                }
            }
            i = match.lastIndex + 1
        }

        val additionalDates: List<LocalDate> = if (additionalDatesList.isNotEmpty() && startDate != null) {
            val all = (listOf(startDate!!) + additionalDatesList).distinct().sorted()
            startDate = all.first()
            endDateInclusive = all.first()
            val rest = all.drop(1)
            if (rest.isNotEmpty()) {
                diagnostics += ParseDiagnostic(DiagnosticSeverity.INFO, strings.multiDateBatchNotice(all.size))
            }
            rest
        } else {
            emptyList()
        }

        // 6. Time & Time Ranges

        fun recordTime(st: LocalTime, et: LocalTime?, spanStart: Int, spanEnd: Int) {
            explicitTimeCount++
            if (explicitTimeCount == 1) {
                startTime = st
                endTime = et
                if (et != null) {
                    durationMinutes = ChronoUnit.MINUTES.between(st, et).toInt()
                }
                spans += TokenSpan(spanStart, spanEnd, SpanKind.TIME)
            } else {
                diagnostics += ParseDiagnostic(
                    DiagnosticSeverity.AMBIGUITY,
                    strings.multipleTimes,
                    spanStart,
                    spanEnd,
                )
                spans += TokenSpan(spanStart, spanEnd, SpanKind.AMBIGUOUS)
            }
        }

        i = 0
        while (i < tokens.size) {
            if (used[i]) {
                i++
                continue
            }
            val tok = tokens[i]

            // "noon" / "midday" / "полдень" are 12:00. "midnight" / "полночь" could open or close the day.
            if (tok.lower in NOON_WORDS) {
                used[i] = true
                recordTime(LocalTime.NOON, null, tok.start, tok.endExclusive)
                i++
                continue
            }
            if (tok.lower in MIDNIGHT_WORDS) {
                used[i] = true
                diagnostics += ParseDiagnostic(
                    DiagnosticSeverity.AMBIGUITY,
                    strings.midnightAmbiguous,
                    tok.start,
                    tok.endExclusive,
                )
                spans += TokenSpan(tok.start, tok.endExclusive, SpanKind.AMBIGUOUS)
                i++
                continue
            }

            val startsWithDigit = tok.text.firstOrNull()?.let { it in '0'..'9' } == true
            if (startsWithDigit) {
                // Time range: 09:00-11:00 or 2pm-3:30pm
                val rangeMatch = TIME_RANGE_RE.matchEntire(tok.lower)
                if (rangeMatch != null && (tok.text.contains(':') || tok.lower.contains("am") || tok.lower.contains("pm"))) {
                    used[i] = true
                    val range = resolveTimeRange(rangeMatch.groupValues[1], rangeMatch.groupValues[2])
                    if (range.start == null || range.end == null) {
                        diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.invalidTimeRange(tok.text), tok.start, tok.endExclusive)
                        spans += TokenSpan(tok.start, tok.endExclusive, SpanKind.ERROR)
                    } else if (!range.end.isAfter(range.start)) {
                        diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.endTimeBeforeStart(tok.text), tok.start, tok.endExclusive)
                        spans += TokenSpan(tok.start, tok.endExclusive, SpanKind.ERROR)
                    } else {
                        recordTime(range.start, range.end, tok.start, tok.endExclusive)
                    }
                    i++
                    continue
                }

                // 24h time HH:MM
                if (TIME_24_RE.matches(tok.lower)) {
                    used[i] = true
                    val parsed = parseSingleTime(tok.lower)
                    if (parsed == null) {
                        diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.invalidTime(tok.text), tok.start, tok.endExclusive)
                        spans += TokenSpan(tok.start, tok.endExclusive, SpanKind.ERROR)
                    } else {
                        recordTime(parsed, null, tok.start, tok.endExclusive)
                    }
                    i++
                    continue
                }

                // 12h time with am/pm (e.g. 9am, 2:30pm)
                if (TIME_12_RE.matches(tok.lower)) {
                    used[i] = true
                    val parsed = parseSingleTime(tok.lower)
                    if (parsed == null) {
                        diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.invalidTime(tok.text), tok.start, tok.endExclusive)
                        spans += TokenSpan(tok.start, tok.endExclusive, SpanKind.ERROR)
                    } else {
                        recordTime(parsed, null, tok.start, tok.endExclusive)
                    }
                    i++
                    continue
                }
            }

            // Time range with prepositions: "с <time1> до <time2>" (e.g. "с 10 до 12", "с 09:30 до 11:00")
            if (tok.lower == "с" && i + 3 < tokens.size && !used[i + 1] && !used[i + 2] &&
                tokens[i + 2].lower == "до" && !used[i + 3]
            ) {
                val t1Tok = tokens[i + 1]
                val t2Tok = tokens[i + 3]
                val e1 = parseTimeEndpoint(t1Tok)
                val e2 = parseTimeEndpoint(t2Tok)
                if (e1 != null && e2 != null) {
                    val expr = "${tok.text} ${t1Tok.text} ${tokens[i + 2].text} ${t2Tok.text}"
                    val hasMeridiem = t1Tok.lower.contains("am") || t1Tok.lower.contains("pm") ||
                        t2Tok.lower.contains("am") || t2Tok.lower.contains("pm")
                    used[i] = true
                    used[i + 1] = true
                    used[i + 2] = true
                    used[i + 3] = true
                    if (hasMeridiem) {
                        val range = resolveTimeRange(t1Tok.lower, t2Tok.lower)
                        when {
                            range.start == null || range.end == null -> {
                                diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.invalidTimeRange(expr), tok.start, t2Tok.endExclusive)
                                spans += TokenSpan(tok.start, t2Tok.endExclusive, SpanKind.ERROR)
                            }
                            !range.end.isAfter(range.start) -> {
                                diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.endTimeBeforeStart(expr), tok.start, t2Tok.endExclusive)
                                spans += TokenSpan(tok.start, t2Tok.endExclusive, SpanKind.ERROR)
                            }
                            else -> recordTime(range.start, range.end, tok.start, t2Tok.endExclusive)
                        }
                    } else {
                        val anyExplicitOrGte13 = context.use24HourClock ||
                            e1.isExplicit24OrMeridiem || e2.isExplicit24OrMeridiem ||
                            e1.hour24 == 0 || (e1.hour24 != null && e1.hour24 >= 13) ||
                            e2.hour24 == 0 || (e2.hour24 != null && e2.hour24 >= 13) ||
                            (!e1.isBareHour || e1.textLength == 2) && (!e2.isBareHour || e2.textLength == 2)
                        when {
                            e1.time == null || e2.time == null -> {
                                diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.invalidTimeRange(expr), tok.start, t2Tok.endExclusive)
                                spans += TokenSpan(tok.start, t2Tok.endExclusive, SpanKind.ERROR)
                            }
                            !anyExplicitOrGte13 -> {
                                diagnostics += ParseDiagnostic(
                                    DiagnosticSeverity.AMBIGUITY,
                                    strings.ambiguousTimeRange(expr, e1.time.hour, e2.time.hour),
                                    tok.start,
                                    t2Tok.endExclusive,
                                )
                                spans += TokenSpan(tok.start, t2Tok.endExclusive, SpanKind.AMBIGUOUS)
                            }
                            !e2.time.isAfter(e1.time) -> {
                                diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.endTimeBeforeStart(expr), tok.start, t2Tok.endExclusive)
                                spans += TokenSpan(tok.start, t2Tok.endExclusive, SpanKind.ERROR)
                            }
                            else -> recordTime(e1.time, e2.time, tok.start, t2Tok.endExclusive)
                        }
                    }
                    i += 4
                    continue
                }
            }

            // Bare hour or 24h bare-hour range after "at" / "в":
            // Two-digit hours and 0 use 24h notation. Unpadded 1..9 need am/pm or HH:MM.
            if (tok.lower in AT_PREPOSITIONS && i + 1 < tokens.size && !used[i + 1]) {
                val nextTok = tokens[i + 1]
                val expr = "${tok.text} ${nextTok.text}"
                val bareRange = BARE_HOUR_RANGE_RE.matchEntire(nextTok.text)
                if (bareRange != null) {
                    val h1 = bareRange.groupValues[1].toIntOrNull()
                    val h2 = bareRange.groupValues[2].toIntOrNull()
                    if (h1 != null && h2 != null) {
                        used[i] = true
                        used[i + 1] = true
                        if (h1 !in 0..23 || h2 !in 0..23) {
                            diagnostics += ParseDiagnostic(
                                DiagnosticSeverity.ERROR,
                                strings.invalidTimeRange(expr),
                                tok.start,
                                nextTok.endExclusive,
                            )
                            spans += TokenSpan(tok.start, nextTok.endExclusive, SpanKind.ERROR)
                        } else if (context.use24HourClock || h1 == 0 || h1 >= 13 || h2 >= 13 || bareRange.groupValues.drop(1).all { it.length == 2 }) {
                            val t1 = LocalTime.of(h1, 0)
                            val t2 = LocalTime.of(h2, 0)
                            if (!t2.isAfter(t1)) {
                                diagnostics += ParseDiagnostic(
                                    DiagnosticSeverity.ERROR,
                                    strings.endTimeBeforeStart(expr),
                                    tok.start,
                                    nextTok.endExclusive,
                                )
                                spans += TokenSpan(tok.start, nextTok.endExclusive, SpanKind.ERROR)
                            } else {
                                recordTime(t1, t2, tok.start, nextTok.endExclusive)
                            }
                        } else {
                            diagnostics += ParseDiagnostic(
                                DiagnosticSeverity.AMBIGUITY,
                                strings.ambiguousTimeRange(expr, h1, h2),
                                tok.start,
                                nextTok.endExclusive,
                            )
                            spans += TokenSpan(tok.start, nextTok.endExclusive, SpanKind.AMBIGUOUS)
                        }
                        i += 2
                        continue
                    }
                }

                if (BARE_HOUR_RE.matches(nextTok.text)) {
                    val bare = nextTok.text.toIntOrNull()
                    used[i] = true
                    used[i + 1] = true
                    when {
                        bare != null && nextTok.text.length <= 2 && bare in 0..23 &&
                            (context.use24HourClock || bare == 0 || nextTok.text.length == 2) -> {
                            recordTime(LocalTime.of(bare, 0), null, tok.start, nextTok.endExclusive)
                        }
                        bare != null && nextTok.text.length <= 2 && bare in 1..12 -> {
                            diagnostics += ParseDiagnostic(
                                DiagnosticSeverity.AMBIGUITY,
                                strings.ambiguousBareTime(expr, bare),
                                tok.start,
                                nextTok.endExclusive,
                            )
                            spans += TokenSpan(tok.start, nextTok.endExclusive, SpanKind.AMBIGUOUS)
                        }
                        else -> {
                            diagnostics += ParseDiagnostic(
                                DiagnosticSeverity.ERROR,
                                strings.invalidBareHour(expr),
                                tok.start,
                                nextTok.endExclusive,
                            )
                            spans += TokenSpan(tok.start, nextTok.endExclusive, SpanKind.ERROR)
                        }
                    }
                    i += 2
                    continue
                }
            }

            i++
        }

        var relativeStart: ZonedDateTime? = null
        var index = 0
        while (index < tokens.lastIndex) {
            if (used[index] || tokens[index].lower !in RELATIVE_START_PREPS) {
                index++
                continue
            }
            val match = matchDuration(tokens, used, index + 1)
            if (match == null) {
                index++
                continue
            }
            for (k in index..match.lastIndex) used[k] = true
            val spanStart = tokens[index].start
            val spanEnd = tokens[match.lastIndex].endExclusive
            val minutes = match.minutes
            when {
                minutes == null -> {
                    diagnostics += ParseDiagnostic(
                        DiagnosticSeverity.ERROR,
                        strings.relativeStartOutOfRange,
                        spanStart,
                        spanEnd,
                    )
                    spans += TokenSpan(spanStart, spanEnd, SpanKind.ERROR)
                }
                startDate != null || recurrenceRule != null -> {
                    diagnostics += ParseDiagnostic(
                        DiagnosticSeverity.AMBIGUITY,
                        strings.relativeStartConflict,
                        spanStart,
                        spanEnd,
                    )
                    spans += TokenSpan(spanStart, spanEnd, SpanKind.AMBIGUOUS)
                }
                else -> {
                    val relative = nowZdt.plusMinutes(minutes.toLong())
                    if (explicitTimeCount == 0) relativeStart = relative
                    recordTime(relative.toLocalTime(), null, spanStart, spanEnd)
                }
            }
            index = match.lastIndex + 1
        }

        // 7. Duration ("for 1.5h", "for 45m", "for 2h30m", "на 30м", "на 2 часа", "на 1 час 30 минут")
        val firstDate = startDate
        val lastDate = endDateInclusive
        val rangeSpan = firstDateSpan
        val isMultiDayDateRange = firstDate != null && lastDate != null && lastDate.isAfter(firstDate)
        val usesSlotStart = startTime == null && slotStart != null
        val timedStart = startTime ?: slotStart
        val hasExplicitEndTime = endTime != null
        if (timedStart != null && endTime == null) {
            for (idx in tokens.indices) {
                if (used[idx]) continue
                if (tokens[idx].lower in DURATION_PREPS) {
                    val match = matchDuration(tokens, used, idx + 1)
                    if (match != null && match.minutes != null) {
                        for (k in idx..match.lastIndex) used[k] = true
                        durationMinutes = match.minutes
                        endTime = timedStart.plusMinutes(match.minutes.toLong())
                        spans += TokenSpan(tokens[idx].start, tokens[match.lastIndex].endExclusive, SpanKind.DURATION)
                        break
                    }
                }
            }
        }

        // Multi-day date range with recurrence or time:
        // - With a recurrence rule, the range bounds the series (startDate..untilDate) unless it is a
        //   shorter all-day span for a weekly/monthly/yearly rule (e.g. "Conference yearly 21.12-24.12").
        // - Without a recurrence rule, a date range combined with a time defaults to a DAILY series
        //   bounded by the range (with an INFO notice), unless it was an explicit continuous timed span.
        var isMultiDayOccurrence = isMultiDayDateRange && !isContinuousTimedSpan
        if (isMultiDayDateRange && !isContinuousTimedSpan) {
            val currentRule = recurrenceRule
            if (currentRule != null) {
                val spanDays = ChronoUnit.DAYS.between(firstDate, lastDate) + 1
                val rangeBoundsRecurrence = timedStart != null || when (currentRule.frequency) {
                    RecurrenceFrequency.DAILY -> true
                    RecurrenceFrequency.WEEKLY -> spanDays >= 7L * currentRule.interval
                    RecurrenceFrequency.MONTHLY -> spanDays >= 28L * currentRule.interval
                    RecurrenceFrequency.YEARLY -> spanDays >= 365L * currentRule.interval
                }
                if (rangeBoundsRecurrence) {
                    if (currentRule.untilDateIso != null || currentRule.count != null) {
                        if (rangeSpan != null) {
                            diagnostics += ParseDiagnostic(
                                DiagnosticSeverity.AMBIGUITY,
                                strings.dateRangeRecurrenceEndConflict,
                                rangeSpan.first,
                                rangeSpan.second,
                            )
                            spans += TokenSpan(rangeSpan.first, rangeSpan.second, SpanKind.AMBIGUOUS)
                        }
                    } else {
                        recurrenceRule = currentRule.copy(untilDateIso = lastDate.toString())
                        endDateInclusive = firstDate
                        isMultiDayOccurrence = false
                    }
                }
            } else if (timedStart != null) {
                recurrenceRule = RecurrenceRule(
                    frequency = RecurrenceFrequency.DAILY,
                    untilDateIso = lastDate.toString(),
                )
                endDateInclusive = firstDate
                isMultiDayOccurrence = false
                diagnostics += ParseDiagnostic(
                    DiagnosticSeverity.INFO,
                    strings.dateRangeRepeatsDaily(firstDate.format(dayMonthFmt), lastDate.format(dayMonthFmt)),
                    rangeSpan?.first,
                    rangeSpan?.second,
                )
            }
        }

        // 8. Consume dangling prepositions directly preceding claimed metadata tokens ("at 15:00", "on Friday", "from 21.12")
        for (idx in tokens.indices.reversed()) {
            if (!used[idx] && used.getOrNull(idx + 1) == true) {
                if (tokens[idx].lower in ORPHAN_PREPOSITIONS) {
                    used[idx] = true
                } else if (tokens[idx].lower in RANGE_START_PREPS &&
                    spans.any { it.kind == SpanKind.DATE && it.start == tokens[idx + 1].start }
                ) {
                    used[idx] = true
                }
            }
        }

        // 9. Assemble remaining unclaimed tokens into title. A lone punctuation mark belongs
        // to the word before it: it reads "Party!" and disappears with a claimed word.
        val title = buildString {
            var previousInTitle = false
            tokens.forEachIndexed { index, token ->
                val isMark = token.text.isEmpty() || token.isExclamation
                val inTitle = !used[index] && (!isMark || previousInTitle)
                if (inTitle) {
                    if (!isMark && isNotEmpty()) append(' ')
                    val textEnd = if (trailingExclamationClaimed[index]) token.endExclusive else token.start + token.raw.length
                    append(input.substring(token.start, textEnd))
                }
                previousInTitle = inTitle
            }
        }.trim()

        // A relative start specifies its own date, independent of the selected calendar day.
        var dateFromPreselection = false
        val resolvedStartDate = when {
            relativeStart != null -> relativeStart.toLocalDate()
            startDate != null -> startDate
            recurrenceStartDate != null -> recurrenceStartDate
            context.preselectedDate != null -> {
                dateFromPreselection = true
                context.preselectedDate
            }
            else -> null
        }
        val resolvedDefaultDuration = (
            context.availableCalendars.find { it.id == matchedCalendarId }?.defaultDurationMinutes
                ?: context.defaultDurationMinutes
        ).coerceAtLeast(1)
        val usedDefaultDuration = timedStart != null && endTime == null && !usesSlotStart
        if (timedStart != null && endTime == null) {
            val defaultMinutes = if (usesSlotStart) requireNotNull(slotDuration)
                else resolvedDefaultDuration
            durationMinutes = defaultMinutes
            endTime = timedStart.plusMinutes(defaultMinutes.toLong())
        }
        // A range specifies wall-clock endpoints. A duration specifies elapsed minutes.
        if (hasExplicitEndTime && timedStart != null && resolvedStartDate != null && !isMultiDayOccurrence && !isContinuousTimedSpan) {
            val start = resolvedStartDate.atTime(timedStart).atZone(context.zoneId)
            val end = resolvedStartDate.atTime(requireNotNull(endTime)).atZone(context.zoneId)
            if (start.toLocalTime() != timedStart || end.toLocalTime() != endTime || !end.isAfter(start)) {
                diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.invalidTimeRange("$timedStart-$endTime"))
            } else {
                durationMinutes = ChronoUnit.MINUTES.between(start, end).toInt()
            }
        }
        val computedEndZdt = if (timedStart != null && resolvedStartDate != null && durationMinutes != null && !isMultiDayOccurrence && !isContinuousTimedSpan) {
            (relativeStart ?: resolvedStartDate.atTime(timedStart).atZone(context.zoneId))
                .plusMinutes(durationMinutes!!.toLong())
        } else null
        if (computedEndZdt != null && (!hasExplicitEndTime || relativeStart != null)) {
            endTime = computedEndZdt.toLocalTime()
        }
        val resolvedEndDate = computedEndZdt?.toLocalDate() ?: endDateInclusive ?: resolvedStartDate

        // Validation diagnostics
        if (title.isBlank()) {
            diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.addEventTitle)
        }
        if (resolvedStartDate == null) {
            diagnostics += ParseDiagnostic(
                DiagnosticSeverity.AMBIGUITY,
                strings.noDateSpecified,
            )
        }
        val untilDate = recurrenceRule?.untilDateIso?.let { LocalDate.parse(it) }
        if (untilSpan != null && untilDate != null && resolvedStartDate != null && untilDate.isBefore(resolvedStartDate)) {
            diagnostics += ParseDiagnostic(
                DiagnosticSeverity.ERROR,
                strings.untilBeforeStart,
                untilSpan.start,
                untilSpan.endExclusive,
            )
            spans += untilSpan.copy(kind = SpanKind.ERROR)
        }
        if (monthlyDay != null && monthlyDay.day in 1..31 && recurrenceRule?.frequency == RecurrenceFrequency.MONTHLY &&
            startDate != null && rangeSpan != null && startDate.dayOfMonth != monthlyDay.day
        ) {
            diagnostics += ParseDiagnostic(
                DiagnosticSeverity.AMBIGUITY,
                strings.monthlyStartMismatch(monthlyDay.day),
                rangeSpan.first,
                rangeSpan.second,
            )
            spans += TokenSpan(rangeSpan.first, rangeSpan.second, SpanKind.AMBIGUOUS)
        }
        // Notices that do not block saving. A series may rightly start in the past.
        val noticeDate = resolvedStartDate
        if (recurrenceRule == null && relativeStart == null && noticeDate != null) {
            val starts = timedStart?.let { noticeDate.atTime(it) }
            when {
                starts != null && starts.isBefore(nowZdt.toLocalDateTime()) -> {
                    val noticeTimeFmt = if (context.use24HourClock) NOTICE_TIME_FMT else NOTICE_TIME_12_FMT
                    diagnostics += ParseDiagnostic(
                        DiagnosticSeverity.INFO,
                        strings.startsInPast(starts.format(noticeDateFmt), starts.format(noticeTimeFmt)),
                    )
                }
                timedStart == null && (resolvedEndDate ?: noticeDate).isBefore(today) ->
                    diagnostics += ParseDiagnostic(DiagnosticSeverity.INFO, strings.dateInPast)
            }
        }

        if (noteStart >= 0) spans += TokenSpan(noteStart, input.length, SpanKind.NOTE)

        return ParseResult(
            rawInput = input,
            title = title,
            startDate = resolvedStartDate,
            endDateInclusive = resolvedEndDate,
            dateFromPreselection = dateFromPreselection,
            allDay = timedStart == null,
            startTime = timedStart,
            endTime = endTime,
            durationMinutes = durationMinutes,
            usedDefaultDuration = usedDefaultDuration,
            recurrenceRule = recurrenceRule,
            calendarId = matchedCalendarId,
            calendarName = matchedCalendarName,
            location = location,
            note = note,
            reminders = reminders.distinctBy { it.minutesBefore },
            spans = spans.sortedBy { it.start },
            diagnostics = diagnostics,
            zoneId = context.zoneId,
            relativeStartInstant = relativeStart?.toInstant(),
            additionalDates = additionalDates,
        )
    }

    private fun extractRecurrence(
        tokens: List<LexToken>,
        used: BooleanArray,
        today: LocalDate,
        spans: MutableList<TokenSpan>,
        diagnostics: MutableList<ParseDiagnostic>,
        strings: ParserStrings,
    ): Pair<RecurrenceRule, LocalDate>? {
        // Check "every ..." / "каждый ..." forms first
        for (i in tokens.indices) {
            if (used[i]) continue
            val w = tokens[i].lower
            if (w in EVERY_WORDS && i + 1 < tokens.size && !used[i + 1]) {
                val next = tokens[i + 1].lower

                // "every other day/week/month/year, weekday or weekend": every second one
                if (next in OTHER_WORDS && i + 2 < tokens.size && !used[i + 2]) {
                    val target = tokens[i + 2].lower
                    val last = i + 2
                    val frequency = RECURRENCE_UNITS[target]
                    when {
                        frequency != null -> {
                            for (k in i..last) used[k] = true
                            spans += TokenSpan(tokens[i].start, tokens[last].endExclusive, SpanKind.RECURRENCE)
                            return RecurrenceRule.fromDayOfWeeks(frequency, interval = 2) to today
                        }
                        WEEKDAYS.containsKey(target) ->
                            return weeklyOn(tokens, used, i, last, setOf(WEEKDAYS.getValue(target)), today, spans, interval = 2)
                        target in WEEKEND_NOUNS ->
                            return weeklyOn(tokens, used, i, last, WEEKEND_DAYS, today, spans, interval = 2)
                    }
                }

                // "every <N> days/weeks/months/years" / "каждые 2 недели"
                val num = next.toIntOrNull()
                if (num != null && i + 2 < tokens.size && !used[i + 2]) {
                    val unit = tokens[i + 2].lower
                    val freq = RECURRENCE_UNITS[unit]
                    if (freq != null) {
                        if (num < 1 || num > 365) {
                            diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.invalidRecurrenceInterval(num), tokens[i].start, tokens[i + 2].endExclusive)
                            spans += TokenSpan(tokens[i].start, tokens[i + 2].endExclusive, SpanKind.ERROR)
                            used[i] = true; used[i + 1] = true; used[i + 2] = true
                            return null
                        }
                        used[i] = true; used[i + 1] = true; used[i + 2] = true
                        var endIdx = i + 2
                        val days = mutableSetOf<DayOfWeek>()
                        if (freq == RecurrenceFrequency.WEEKLY) {
                            var j = i + 3
                            while (j < tokens.size && !used[j]) {
                                val t = tokens[j].lower.trimEnd(',')
                                if (t in AND_WORDS) {
                                    if (j + 1 < tokens.size && WEEKDAYS.containsKey(tokens[j + 1].lower.trimEnd(','))) {
                                        used[j] = true; j++; continue
                                    } else break
                                }
                                val d = WEEKDAYS[t] ?: break
                                days += d
                                used[j] = true
                                endIdx = j
                                j++
                            }
                        }
                        spans += TokenSpan(tokens[i].start, tokens[endIdx].endExclusive, SpanKind.RECURRENCE)
                        val rule = RecurrenceRule.fromDayOfWeeks(freq, interval = num, days = days)
                        val startDate = if (days.isNotEmpty()) earliestWeekdayOnOrAfter(today, days) else today
                        return rule to startDate
                    }
                }

                // "every day/week/month/year/weekday"
                when (next) {
                    in DAY_UNIT_SINGULAR -> {
                        used[i] = true; used[i + 1] = true
                        spans += TokenSpan(tokens[i].start, tokens[i + 1].endExclusive, SpanKind.RECURRENCE)
                        return RecurrenceRule(RecurrenceFrequency.DAILY) to today
                    }
                    in WEEK_UNIT_SINGULAR -> {
                        used[i] = true; used[i + 1] = true
                        var endIdx = i + 1
                        val days = mutableSetOf<DayOfWeek>()
                        var j = i + 2
                        while (j < tokens.size && !used[j]) {
                            val t = tokens[j].lower.trimEnd(',')
                            if (t in AND_WORDS) {
                                if (j + 1 < tokens.size && !used[j + 1] && WEEKDAYS.containsKey(tokens[j + 1].lower.trimEnd(','))) {
                                    used[j] = true; j++; continue
                                } else break
                            }
                            val d = WEEKDAYS[t] ?: break
                            days += d
                            used[j] = true
                            endIdx = j
                            j++
                        }
                        spans += TokenSpan(tokens[i].start, tokens[endIdx].endExclusive, SpanKind.RECURRENCE)
                        val rule = RecurrenceRule.fromDayOfWeeks(RecurrenceFrequency.WEEKLY, days = days)
                        val startDate = if (days.isNotEmpty()) earliestWeekdayOnOrAfter(today, days) else today
                        return rule to startDate
                    }
                    in MONTH_UNIT_SINGULAR -> {
                        // Let findMonthlyDay claim "<day> of every month" as a single monthly-day span.
                        if (i >= 2 && !used[i - 1] && !used[i - 2] && tokens[i - 1].lower == "of" &&
                            monthDayNumber(tokens[i - 2].lower) != null
                        ) {
                            continue
                        }
                        used[i] = true; used[i + 1] = true
                        spans += TokenSpan(tokens[i].start, tokens[i + 1].endExclusive, SpanKind.RECURRENCE)
                        return RecurrenceRule(RecurrenceFrequency.MONTHLY) to today
                    }
                    in YEAR_UNIT_SINGULAR -> {
                        used[i] = true; used[i + 1] = true
                        spans += TokenSpan(tokens[i].start, tokens[i + 1].endExclusive, SpanKind.RECURRENCE)
                        return RecurrenceRule(RecurrenceFrequency.YEARLY) to today
                    }
                    in WEEKDAY_NOUNS -> {
                        used[i] = true; used[i + 1] = true
                        spans += TokenSpan(tokens[i].start, tokens[i + 1].endExclusive, SpanKind.RECURRENCE)
                        val days = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
                        return RecurrenceRule.fromDayOfWeeks(RecurrenceFrequency.WEEKLY, days = days) to earliestWeekdayOnOrAfter(today, days)
                    }
                    in WEEKEND_NOUNS -> return weeklyOn(tokens, used, i, i + 1, WEEKEND_DAYS, today, spans)
                }

                // "every mon-fri" / "каждые пн-пт"
                val everyRange = parseWeekdayRange(tokens, used, i + 1)
                if (everyRange != null) {
                    val (dows, lastIdx) = everyRange
                    val days = expandWeekdayRange(dows.first, dows.second)
                    return weeklyOn(tokens, used, i, lastIdx, days, today, spans)
                }

                // "every mon [and] wed [and] fri" / "каждый пн и ср"
                val firstDow = WEEKDAYS[next.trimEnd(',')]
                if (firstDow != null) {
                    used[i] = true
                    val days = mutableSetOf<DayOfWeek>()
                    var j = i + 1
                    var endIdx = i + 1
                    while (j < tokens.size && !used[j]) {
                        val t = tokens[j].lower.trimEnd(',')
                        if (t in AND_WORDS) {
                            if (j + 1 < tokens.size && WEEKDAYS.containsKey(tokens[j + 1].lower.trimEnd(','))) {
                                used[j] = true; j++; continue
                            } else break
                        }
                        val d = WEEKDAYS[t] ?: break
                        days += d
                        used[j] = true
                        endIdx = j
                        j++
                    }
                    spans += TokenSpan(tokens[i].start, tokens[endIdx].endExclusive, SpanKind.RECURRENCE)
                    return RecurrenceRule.fromDayOfWeeks(RecurrenceFrequency.WEEKLY, days = days) to earliestWeekdayOnOrAfter(today, days)
                }
            }

            // "через день/неделю/месяц/год" (every 2 units without a number, distinct from "через 2 дня")
            if (w == "через" && i + 1 < tokens.size && !used[i + 1]) {
                val freq = when (tokens[i + 1].lower) {
                    in DAY_UNIT_SINGULAR -> RecurrenceFrequency.DAILY
                    in WEEK_UNIT_SINGULAR -> RecurrenceFrequency.WEEKLY
                    in MONTH_UNIT_SINGULAR -> RecurrenceFrequency.MONTHLY
                    in YEAR_UNIT_SINGULAR -> RecurrenceFrequency.YEARLY
                    else -> null
                }
                if (freq != null) {
                    used[i] = true; used[i + 1] = true
                    spans += TokenSpan(tokens[i].start, tokens[i + 1].endExclusive, SpanKind.RECURRENCE)
                    return RecurrenceRule.fromDayOfWeeks(freq, interval = 2) to today
                }
            }

            // "раз в [N] день/неделю/недели/месяц/год"
            if (w == "раз" && i + 2 < tokens.size && !used[i + 1] && tokens[i + 1].lower in IN_WORDS && !used[i + 2]) {
                val third = tokens[i + 2].lower
                val num = third.toIntOrNull()
                if (num != null && i + 3 < tokens.size && !used[i + 3]) {
                    val freq = RECURRENCE_UNITS[tokens[i + 3].lower]
                    if (freq != null) {
                        if (num < 1 || num > 365) {
                            diagnostics += ParseDiagnostic(DiagnosticSeverity.ERROR, strings.invalidRecurrenceInterval(num), tokens[i].start, tokens[i + 3].endExclusive)
                            spans += TokenSpan(tokens[i].start, tokens[i + 3].endExclusive, SpanKind.ERROR)
                            for (k in i..i + 3) used[k] = true
                            return null
                        }
                        for (k in i..i + 3) used[k] = true
                        var endIdx = i + 3
                        val days = mutableSetOf<DayOfWeek>()
                        if (freq == RecurrenceFrequency.WEEKLY) {
                            var j = i + 4
                            while (j < tokens.size && !used[j]) {
                                val t = tokens[j].lower.trimEnd(',')
                                if (t in AND_WORDS) {
                                    if (j + 1 < tokens.size && WEEKDAYS.containsKey(tokens[j + 1].lower.trimEnd(','))) {
                                        used[j] = true; j++; continue
                                    } else break
                                }
                                val d = WEEKDAYS[t] ?: break
                                days += d
                                used[j] = true
                                endIdx = j
                                j++
                            }
                        }
                        spans += TokenSpan(tokens[i].start, tokens[endIdx].endExclusive, SpanKind.RECURRENCE)
                        val rule = RecurrenceRule.fromDayOfWeeks(freq, interval = num, days = days)
                        val startDate = if (days.isNotEmpty()) earliestWeekdayOnOrAfter(today, days) else today
                        return rule to startDate
                    }
                } else {
                    val freq = when (third) {
                        in DAY_UNIT_SINGULAR -> RecurrenceFrequency.DAILY
                        in WEEK_UNIT_SINGULAR -> RecurrenceFrequency.WEEKLY
                        in MONTH_UNIT_SINGULAR -> RecurrenceFrequency.MONTHLY
                        in YEAR_UNIT_SINGULAR -> RecurrenceFrequency.YEARLY
                        else -> null
                    }
                    if (freq != null) {
                        for (k in i..i + 2) used[k] = true
                        spans += TokenSpan(tokens[i].start, tokens[i + 2].endExclusive, SpanKind.RECURRENCE)
                        return RecurrenceRule(freq) to today
                    }
                }
            }

            // "по понедельникам", "по пн и ср", "по пн-пт", "по будням", "по выходным"
            // Do not intercept "по <weekday>" when it closes a "с <weekday> по <weekday>" range.
            if (w == "по" && i + 1 < tokens.size && !used[i + 1] &&
                !(i >= 2 && tokens[i - 2].lower == "с")
            ) {
                val poRange = parseWeekdayRange(tokens, used, i + 1)
                if (poRange != null) {
                    val (dows, lastIdx) = poRange
                    val days = expandWeekdayRange(dows.first, dows.second)
                    return weeklyOn(tokens, used, i, lastIdx, days, today, spans)
                }
                val next = tokens[i + 1].lower.trimEnd(',')
                when {
                    next in WEEKDAY_NOUNS -> {
                        used[i] = true; used[i + 1] = true
                        spans += TokenSpan(tokens[i].start, tokens[i + 1].endExclusive, SpanKind.RECURRENCE)
                        val days = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
                        return RecurrenceRule.fromDayOfWeeks(RecurrenceFrequency.WEEKLY, days = days) to earliestWeekdayOnOrAfter(today, days)
                    }
                    next in WEEKEND_NOUNS -> return weeklyOn(tokens, used, i, i + 1, WEEKEND_DAYS, today, spans)
                    WEEKDAYS.containsKey(next) -> {
                        val d0 = WEEKDAYS.getValue(next)
                        val days = mutableSetOf(d0)
                        val indices = mutableListOf(i, i + 1)
                        var j = i + 2
                        while (j < tokens.size && !used[j]) {
                            val t = tokens[j].lower.trimEnd(',')
                            if (t in AND_WORDS) {
                                if (j + 1 < tokens.size && WEEKDAYS.containsKey(tokens[j + 1].lower.trimEnd(','))) {
                                    indices += j; j++; continue
                                } else break
                            }
                            val dj = WEEKDAYS[t] ?: break
                            days += dj
                            indices += j
                            j++
                        }
                        if (days.size >= 2 || next in WEEKDAY_PLURALS || next in WEEKDAY_ABBREVS) {
                            return weeklyOn(tokens, used, indices.first(), indices.last(), days, today, spans)
                        }
                    }
                }
            }

            // Single keyword recurrence: daily / weekly / monthly / yearly / weekdays / ежедневно / еженедельно ...
            when (w) {
                in DAILY_KEYWORDS -> {
                    used[i] = true
                    spans += TokenSpan(tokens[i].start, tokens[i].endExclusive, SpanKind.RECURRENCE)
                    return RecurrenceRule(RecurrenceFrequency.DAILY) to today
                }
                in WEEKLY_KEYWORDS -> {
                    used[i] = true
                    var endIdx = i
                    val days = mutableSetOf<DayOfWeek>()
                    var j = i + 1
                    while (j < tokens.size && !used[j]) {
                        val t = tokens[j].lower.trimEnd(',')
                        if (t in AND_WORDS) {
                            if (j + 1 < tokens.size && !used[j + 1] && WEEKDAYS.containsKey(tokens[j + 1].lower.trimEnd(','))) {
                                used[j] = true; j++; continue
                            } else break
                        }
                        val d = WEEKDAYS[t] ?: break
                        days += d
                        used[j] = true
                        endIdx = j
                        j++
                    }
                    spans += TokenSpan(tokens[i].start, tokens[endIdx].endExclusive, SpanKind.RECURRENCE)
                    val rule = RecurrenceRule.fromDayOfWeeks(RecurrenceFrequency.WEEKLY, days = days)
                    val startDate = if (days.isNotEmpty()) earliestWeekdayOnOrAfter(today, days) else today
                    return rule to startDate
                }
                in MONTHLY_KEYWORDS -> {
                    used[i] = true
                    spans += TokenSpan(tokens[i].start, tokens[i].endExclusive, SpanKind.RECURRENCE)
                    return RecurrenceRule(RecurrenceFrequency.MONTHLY) to today
                }
                in YEARLY_KEYWORDS -> {
                    used[i] = true
                    spans += TokenSpan(tokens[i].start, tokens[i].endExclusive, SpanKind.RECURRENCE)
                    return RecurrenceRule(RecurrenceFrequency.YEARLY) to today
                }
                in WEEKDAY_NOUNS -> {
                    used[i] = true
                    spans += TokenSpan(tokens[i].start, tokens[i].endExclusive, SpanKind.RECURRENCE)
                    val days = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
                    return RecurrenceRule.fromDayOfWeeks(RecurrenceFrequency.WEEKLY, days = days) to earliestWeekdayOnOrAfter(today, days)
                }
                in WEEKEND_NOUNS -> return weeklyOn(tokens, used, i, i, WEEKEND_DAYS, today, spans)
            }
        }

        // Weekdays without "every": "Gym mon wed fri 18:00" or a plural one, "Gym mondays 18:00"
        var i = 0
        while (i < tokens.size) {
            if (used[i]) { i++; continue }
            val d0 = WEEKDAYS[tokens[i].lower.trimEnd(',')]
            if (d0 != null) {
                val days = mutableSetOf(d0)
                val indices = mutableListOf(i)
                var j = i + 1
                while (j < tokens.size && !used[j]) {
                    val t = tokens[j].lower.trimEnd(',')
                    if (t in AND_WORDS) {
                        if (j + 1 < tokens.size && WEEKDAYS.containsKey(tokens[j + 1].lower.trimEnd(','))) {
                            indices += j; j++; continue
                        } else break
                    }
                    val dj = WEEKDAYS[t] ?: break
                    days += dj
                    indices += j
                    j++
                }
                val pluralAlone = days.size == 1 && tokens[i].lower in WEEKDAY_PLURALS
                if (days.size >= 2 || pluralAlone) {
                    return weeklyOn(tokens, used, indices.first(), indices.last(), days, today, spans)
                }
            }
            i++
        }

        return null
    }

    /** Claims [first..last] as a weekly rule on [days] that starts at the nearest of them. */
    private fun weeklyOn(
        tokens: List<LexToken>,
        used: BooleanArray,
        first: Int,
        last: Int,
        days: Set<DayOfWeek>,
        today: LocalDate,
        spans: MutableList<TokenSpan>,
        interval: Int = 1,
    ): Pair<RecurrenceRule, LocalDate> {
        for (k in first..last) used[k] = true
        spans += TokenSpan(tokens[first].start, tokens[last].endExclusive, SpanKind.RECURRENCE)
        return RecurrenceRule.fromDayOfWeeks(RecurrenceFrequency.WEEKLY, interval = interval, days = days) to
            earliestWeekdayOnOrAfter(today, days)
    }

    private fun parseWeekdayRange(
        tokens: List<LexToken>,
        used: BooleanArray,
        index: Int,
    ): Pair<Pair<DayOfWeek, DayOfWeek>, Int>? {
        if (index >= tokens.size || used[index]) return null
        val tok = tokens[index]
        val dashIdx = tok.lower.indexOf('-')
        if (dashIdx > 0 && dashIdx < tok.lower.lastIndex && tok.lower.indexOf('-', dashIdx + 1) == -1) {
            val left = WEEKDAYS[tok.lower.substring(0, dashIdx)]
            val right = WEEKDAYS[tok.lower.substring(dashIdx + 1)]
            if (left != null && right != null && left != right) {
                return (left to right) to index
            }
        }
        val left = WEEKDAYS[tok.lower]
        if (left != null && index + 2 < tokens.size && !used[index + 1] && !used[index + 2] &&
            tokens[index + 1].text == "-"
        ) {
            val right = WEEKDAYS[tokens[index + 2].lower]
            if (right != null && left != right) {
                return (left to right) to (index + 2)
            }
        }
        return null
    }

    private fun expandWeekdayRange(start: DayOfWeek, end: DayOfWeek): Set<DayOfWeek> {
        val result = linkedSetOf(start)
        var cursor = start
        while (cursor != end) {
            cursor = cursor.plus(1)
            result += cursor
        }
        return result
    }

    private fun parseSpanTime(
        tokens: List<LexToken>,
        used: BooleanArray,
        index: Int,
        use24HourClock: Boolean,
    ): SpanTimeMatch? {
        if (index >= tokens.size || used[index]) return null
        var tIdx = index
        val hasAtPrep = tokens[tIdx].lower in AT_PREPOSITIONS
        if (hasAtPrep) {
            tIdx++
            if (tIdx >= tokens.size || used[tIdx]) return null
        }
        val tok = tokens[tIdx]
        val spanStart = tokens[index].start
        if (tok.lower in NOON_WORDS) {
            return SpanTimeMatch(LocalTime.NOON, tIdx, spanStart to tok.endExclusive)
        }
        if (TIME_24_RE.matches(tok.lower) || TIME_12_RE.matches(tok.lower)) {
            val parsed = parseSingleTime(tok.lower) ?: return null
            return SpanTimeMatch(parsed, tIdx, spanStart to tok.endExclusive)
        }
        if (hasAtPrep && BARE_HOUR_2D_RE.matches(tok.text)) {
            val h = tok.text.toIntOrNull()
            if (h != null && h in 0..23 && (use24HourClock || h == 0 || tok.text.length == 2)) {
                return SpanTimeMatch(LocalTime.of(h, 0), tIdx, spanStart to tok.endExclusive)
            }
        }
        return null
    }

    private fun findContinuousTimedSpan(
        tokens: List<LexToken>,
        used: BooleanArray,
        today: LocalDate,
        use24HourClock: Boolean,
        strings: ParserStrings,
        displayLocale: Locale,
    ): ContinuousTimedSpan? {
        for (i in tokens.indices) {
            if (used[i]) continue
            val leadLower = tokens[i].lower
            val hasLeadPrep = leadLower in RANGE_START_PREPS
            val d1Start = if (hasLeadPrep) i + 1 else i
            if (d1Start >= tokens.size || used[d1Start]) continue
            val d1Match = matchDateForm(tokens, used, d1Start, today, strings, displayLocale, allowRange = false) as? DateForm
                ?: continue
            if (d1Match.start != d1Match.endInclusive) continue

            val t1Start = d1Match.lastIndex + 1
            val t1Match = parseSpanTime(tokens, used, t1Start, use24HourClock) ?: continue

            val connIdx = t1Match.lastIndex + 1
            if (connIdx >= tokens.size || used[connIdx]) continue
            val conn = tokens[connIdx].lower
            val validConn = when (leadLower) {
                "from" -> conn in RANGE_TO_PREPS_EN
                "с" -> conn in RANGE_TO_PREPS_RU
                else -> conn in SPAN_CONNECTORS
            }
            if (!validConn) continue

            val d2Start = connIdx + 1
            if (d2Start >= tokens.size || used[d2Start]) continue
            val d2Match = matchDateForm(tokens, used, d2Start, today, strings, displayLocale, allowRange = false) as? DateForm
                ?: continue
            if (d2Match.start != d2Match.endInclusive) continue

            val t2Start = d2Match.lastIndex + 1
            val t2Match = parseSpanTime(tokens, used, t2Start, use24HourClock) ?: continue

            return ContinuousTimedSpan(
                firstIdx = i,
                lastIdx = t2Match.lastIndex,
                startDate = d1Match.start,
                startTime = t1Match.time,
                endDate = d2Match.start,
                endTime = t2Match.time,
                d1Span = tokens[d1Start].start to tokens[d1Match.lastIndex].endExclusive,
                t1Span = t1Match.span,
                d2Span = tokens[d2Start].start to tokens[d2Match.lastIndex].endExclusive,
                t2Span = t2Match.span,
            )
        }
        return null
    }

    /**
     * One date form that starts at [index]: a [DateForm], a [RejectedDate] when the text has
     * the shape of a date but is not a usable one, or null when no date form starts there.
     */
    private fun matchDateForm(
        tokens: List<LexToken>,
        used: BooleanArray,
        index: Int,
        today: LocalDate,
        strings: ParserStrings,
        displayLocale: Locale,
        allowRange: Boolean = true,
    ): DateMatch? {
        val tok = tokens[index]
        val startsWithDigit = tok.text.firstOrNull()?.let { it in '0'..'9' } == true

        fun rejected(diagnostic: ParseDiagnostic, lastIndex: Int = index) = RejectedDate(lastIndex, diagnostic)

        if (allowRange) {
            // Prepositional date range: "from <date1> to|through|- <date2>" or "с <date1> по|до|- <date2>"
            if (tok.lower in RANGE_START_PREPS && index + 3 < tokens.size && !used[index + 1]) {
                val allowedTo = if (tok.lower == "from") RANGE_TO_PREPS_EN else RANGE_TO_PREPS_RU
                val d1Match = matchDateForm(tokens, used, index + 1, today, strings, displayLocale, allowRange = false)
                if (d1Match is DateForm && d1Match.start == d1Match.endInclusive) {
                    val toIdx = d1Match.lastIndex + 1
                    if (toIdx + 1 < tokens.size && !used[toIdx] && !used[toIdx + 1] && tokens[toIdx].lower in allowedTo) {
                        val d2StartIdx = toIdx + 1
                        val d2Dow = WEEKDAYS[tokens[d2StartIdx].lower]
                        if (d2Dow != null && d1Match.lastIndex == index + 1 && WEEKDAYS.containsKey(tokens[index + 1].lower)) {
                            val end = nextWeekdayOnOrAfter(d1Match.start, d2Dow)
                            return DateForm(d1Match.start, end, d2StartIdx, rolledFrom = d1Match.rolledFrom)
                        }
                        val d2Match = matchDateForm(tokens, used, d2StartIdx, today, strings, displayLocale, allowRange = false)
                        if (d2Match is DateForm && d2Match.start == d2Match.endInclusive) {
                            return if (d2Match.start.isBefore(d1Match.start)) {
                                val expr = (index..d2Match.lastIndex).joinToString(" ") { tokens[it].text }
                                rejected(
                                    ParseDiagnostic(
                                        DiagnosticSeverity.ERROR,
                                        strings.endDateBeforeStart(expr),
                                        tok.start,
                                        tokens[d2Match.lastIndex].endExclusive,
                                    ),
                                    d2Match.lastIndex,
                                )
                            } else {
                                DateForm(d1Match.start, d2Match.start, d2Match.lastIndex, rolledFrom = d1Match.rolledFrom)
                            }
                        }
                    }
                }
            }

            // Weekday range: "Mon-Fri", "пн-пт", "Mon - Fri"
            val weekdayRange = parseWeekdayRange(tokens, used, index)
            if (weekdayRange != null) {
                val (dows, lastIdx) = weekdayRange
                val start = nextWeekdayOnOrAfter(today, dows.first)
                val end = nextWeekdayOnOrAfter(start, dows.second)
                return DateForm(start, end, lastIdx)
            }

            // Named month day ranges: "21-24 Dec [2027]", "21-24 of Dec", "Dec 21-24 [2027]", "21-24 декабря"
            fun namedDayRange(d1: Int, d2: Int, monthValue: Int, head: Int, monthOrRangeLastIdx: Int): DateMatch {
                val yearCandidate = if (monthOrRangeLastIdx + 1 < tokens.size && !used[monthOrRangeLastIdx + 1] &&
                    YEAR_RE.matches(tokens[monthOrRangeLastIdx + 1].text)
                ) {
                    tokens[monthOrRangeLastIdx + 1].takeIf { (it.text.toIntOrNull() ?: 0) in MIN_EXPLICIT_YEAR..MAX_EXPLICIT_YEAR }
                } else null
                val lastIdx = if (yearCandidate != null) monthOrRangeLastIdx + 1 else monthOrRangeLastIdx
                val rawLabel = (head..lastIdx).joinToString(" ") { tokens[it].text }
                val first = resolveWithRoll(d1, monthValue, yearCandidate?.text ?: "", today)
                val startDate = first.date
                val endDate = if (startDate != null) safeLocalDate(startDate.year, monthValue, d2) else null
                return when {
                    startDate == null || endDate == null ->
                        rejected(
                            ParseDiagnostic(
                                DiagnosticSeverity.ERROR,
                                strings.invalidDateRange(rawLabel),
                                tokens[head].start,
                                tokens[lastIdx].endExclusive,
                            ),
                            lastIdx,
                        )
                    endDate.isBefore(startDate) ->
                        rejected(
                            ParseDiagnostic(
                                DiagnosticSeverity.ERROR,
                                strings.endDateBeforeStart(rawLabel),
                                tokens[head].start,
                                tokens[lastIdx].endExclusive,
                            ),
                            lastIdx,
                        )
                    else -> DateForm(startDate, endDate, lastIdx, rolledFrom = first.rolledFrom)
                }
            }

            if (startsWithDigit) {
                val bareDayRange = BARE_HOUR_RANGE_RE.matchEntire(tok.text)
                if (bareDayRange != null && index + 1 < tokens.size && !used[index + 1]) {
                    val d1 = bareDayRange.groupValues[1].toIntOrNull()
                    val d2 = bareDayRange.groupValues[2].toIntOrNull()
                    if (d1 != null && d2 != null) {
                        MONTHS[tokens[index + 1].lower]?.let { return namedDayRange(d1, d2, it.value, index, index + 1) }
                        if (tokens[index + 1].lower == "of" && index + 2 < tokens.size && !used[index + 2]) {
                            MONTHS[tokens[index + 2].lower]?.let { return namedDayRange(d1, d2, it.value, index, index + 2) }
                        }
                    }
                }
            }
            val leadMonth = MONTHS[tok.lower]
            if (leadMonth != null && index + 1 < tokens.size && !used[index + 1]) {
                val bareDayRange = BARE_HOUR_RANGE_RE.matchEntire(tokens[index + 1].text)
                if (bareDayRange != null) {
                    val d1 = bareDayRange.groupValues[1].toIntOrNull()
                    val d2 = bareDayRange.groupValues[2].toIntOrNull()
                    if (d1 != null && d2 != null) {
                        return namedDayRange(d1, d2, leadMonth.value, index, index + 1)
                    }
                }
            }

            // Multi-day DD.MM-DD.MM range
            if (startsWithDigit) {
                val dotRange = DOT_DATE_RANGE_RE.matchEntire(tok.text)
                if (dotRange != null) {
                    val d1Num = dotRange.groupValues[1].toIntOrNull()
                    val m1Num = dotRange.groupValues[2].toIntOrNull()
                    val y1Str = dotRange.groupValues[3]
                    val d2Num = dotRange.groupValues[4].toIntOrNull()
                    val m2Num = dotRange.groupValues[5].toIntOrNull()
                    val y2Str = dotRange.groupValues[6]

                    val first: YearlessDate
                    val second: YearlessDate
                    if (y1Str.isEmpty() && y2Str.isNotEmpty()) {
                        // Inherit explicit end year for start (e.g. "10.07-12.07.2027" -> both 2027; "28.12-03.01.2027" -> 2026..2027)
                        second = resolveWithRoll(d2Num, m2Num, y2Str, today)
                        val endYear = second.date?.year
                        val startYear = if (endYear != null && m1Num != null && m2Num != null && m1Num > m2Num) {
                            endYear - 1
                        } else endYear
                        val firstDate = if (startYear != null) safeLocalDate(startYear, m1Num, d1Num) else null
                        first = YearlessDate(firstDate, null)
                    } else {
                        first = resolveWithRoll(d1Num, m1Num, y1Str, today)
                        val d1 = first.date
                        if (y2Str.isNotEmpty() || d1 == null) {
                            second = resolveWithRoll(d2Num, m2Num, y2Str, d1 ?: today)
                        } else {
                            // Only roll year-less end to next year on a real year-boundary wrap (e.g. Dec -> Jan),
                            // never for same-month reversals like "12.07-10.07".
                            val targetYear = if (m1Num != null && m2Num != null && m1Num > m2Num) d1.year + 1 else d1.year
                            second = YearlessDate(safeLocalDate(targetYear, m2Num, d2Num), null)
                        }
                    }
                    val d1 = first.date
                    val d2 = second.date
                    return when {
                        d1 == null || d2 == null ->
                            rejected(ParseDiagnostic(DiagnosticSeverity.ERROR, strings.invalidDateRange(tok.text), tok.start, tok.endExclusive))
                        d2.isBefore(d1) ->
                            rejected(ParseDiagnostic(DiagnosticSeverity.ERROR, strings.endDateBeforeStart(tok.text), tok.start, tok.endExclusive))
                        else -> DateForm(d1, d2, index, rolledFrom = first.rolledFrom)
                    }
                }
            }

            // Spaced hyphen date range: "<singleDate1> - <singleDate2>" (e.g. "21 Dec - 24 Dec", "2026-12-21 - 2026-12-24")
            val firstSingle = matchDateForm(tokens, used, index, today, strings, displayLocale, allowRange = false)
            if (firstSingle is DateForm && firstSingle.start == firstSingle.endInclusive) {
                val dashIdx = firstSingle.lastIndex + 1
                if (dashIdx + 1 < tokens.size && !used[dashIdx] && !used[dashIdx + 1] && tokens[dashIdx].text == "-") {
                    val secondSingle = matchDateForm(tokens, used, dashIdx + 1, today, strings, displayLocale, allowRange = false)
                    if (secondSingle is DateForm && secondSingle.start == secondSingle.endInclusive) {
                        return if (secondSingle.start.isBefore(firstSingle.start)) {
                            val expr = (index..secondSingle.lastIndex).joinToString(" ") { tokens[it].text }
                            rejected(
                                ParseDiagnostic(
                                    DiagnosticSeverity.ERROR,
                                    strings.endDateBeforeStart(expr),
                                    tok.start,
                                    tokens[secondSingle.lastIndex].endExclusive,
                                ),
                                secondSingle.lastIndex,
                            )
                        } else {
                            DateForm(firstSingle.start, secondSingle.start, secondSingle.lastIndex, rolledFrom = firstSingle.rolledFrom)
                        }
                    }
                }
            }
            return firstSingle
        }

        val relativeDayOffset = RELATIVE_DATE_OFFSETS[tok.lower]
        if (relativeDayOffset != null) {
            val date = today.plusDays(relativeDayOffset)
            return DateForm(date, date, index)
        }

        // "in 3 days", "через 3 дня": an offset from today, unlike "in 30m", which counts from now.
        if (tok.lower in RELATIVE_START_PREPS && index + 2 < tokens.size && !used[index + 1] && !used[index + 2]) {
            val amount = tokens[index + 1].text.toIntOrNull()
            val unit = DAY_OFFSET_UNITS[tokens[index + 2].lower]
            if (amount != null && unit != null) {
                val last = index + 2
                return if (amount < 1 || amount > MAX_DAY_OFFSET) {
                    rejected(
                        ParseDiagnostic(
                            DiagnosticSeverity.ERROR,
                            strings.dayOffsetOutOfRange(MAX_DAY_OFFSET, unit),
                            tokens[index + 1].start,
                            tokens[last].endExclusive,
                        ),
                        last,
                    )
                } else {
                    val date = today.plus(amount.toLong(), unit)
                    DateForm(date, date, last)
                }
            }
        }

        // "this <weekday>" is the bare weekday; "next <weekday>" skips today's weekday.
        if (tok.lower in DATE_DETERMINERS && index + 1 < tokens.size && !used[index + 1]) {
            val dow = WEEKDAYS[tokens[index + 1].lower]
            if (dow != null) {
                val date = if (tok.lower in DATE_DETERMINERS_NEXT) nextWeekdayStrictlyAfter(today, dow) else nextWeekdayOnOrAfter(today, dow)
                return DateForm(date, date, index + 1)
            }
        }

        // Single weekday ("fri", "monday", "пт", "пятница")
        val singleDow = WEEKDAYS[tok.lower]
        if (singleDow != null) {
            val date = nextWeekdayOnOrAfter(today, singleDow)
            return DateForm(date, date, index)
        }

        // Month name + day, day + month name, or day + "of" + month name ("Jun 3", "3rd Jun", "4th of July", "3 мая", "15-го мая"), with optional year.
        fun namedDate(dayOfMonth: Int, monthValue: Int, head: Int, secondIdx: Int): DateMatch {
            val yearCandidate = if (secondIdx + 1 < tokens.size && !used[secondIdx + 1] && YEAR_RE.matches(tokens[secondIdx + 1].text)) {
                tokens[secondIdx + 1].takeIf { (it.text.toIntOrNull() ?: 0) in MIN_EXPLICIT_YEAR..MAX_EXPLICIT_YEAR }
            } else null
            val lastIndex = if (yearCandidate != null) secondIdx + 1 else secondIdx
            val resolved = resolveWithRoll(dayOfMonth, monthValue, yearCandidate?.text ?: "", today)
            return if (resolved.date == null) {
                val rawLabel = (head..lastIndex).joinToString(" ") { tokens[it].text }
                rejected(
                    ParseDiagnostic(
                        DiagnosticSeverity.ERROR,
                        strings.invalidCalendarDate(rawLabel),
                        tokens[head].start,
                        tokens[lastIndex].endExclusive,
                    ),
                    lastIndex,
                )
            } else {
                DateForm(resolved.date, resolved.date, lastIndex, rolledFrom = resolved.rolledFrom)
            }
        }
        val month = MONTHS[tok.lower]
        if (month != null && index + 1 < tokens.size && !used[index + 1]) {
            monthDayNumber(tokens[index + 1].lower)?.let { return namedDate(it, month.value, index, index + 1) }
        }
        if (startsWithDigit) {
            val day = monthDayNumber(tok.lower)
            if (day != null && index + 1 < tokens.size && !used[index + 1]) {
                MONTHS[tokens[index + 1].lower]?.let { return namedDate(day, it.value, index, index + 1) }
                if (tokens[index + 1].lower == "of" && index + 2 < tokens.size && !used[index + 2]) {
                    MONTHS[tokens[index + 2].lower]?.let { return namedDate(day, it.value, index, index + 2) }
                }
            }
        }
        // "the 4th of July" / "the 15th May"
        if (tok.lower == "the" && index + 2 < tokens.size && !used[index + 1] && !used[index + 2]) {
            val nextDay = monthDayNumber(tokens[index + 1].lower)
            if (nextDay != null) {
                MONTHS[tokens[index + 2].lower]?.let { return namedDate(nextDay, it.value, index, index + 2) }
                if (tokens[index + 2].lower == "of" && index + 3 < tokens.size && !used[index + 3]) {
                    MONTHS[tokens[index + 3].lower]?.let { return namedDate(nextDay, it.value, index, index + 3) }
                }
            }
        }

        // "the 15th", "on the 15th", a bare ordinal ("15th", "15-го"), or "15 числа" / "15-го числа".
        var dayStart = index
        while (dayStart + 1 < tokens.size && !used[dayStart + 1] && tokens[dayStart].lower in DAY_OF_MONTH_LEADS) {
            dayStart++
        }
        val dayTokenLower = if (used[dayStart]) null else tokens[dayStart].lower
        val dayOfMonth = if (dayTokenLower != null && dayTokenLower.firstOrNull()?.let { it in '0'..'9' } == true) {
            monthDayNumber(dayTokenLower)
        } else null
        val hasChislo = dayStart + 1 < tokens.size && !used[dayStart + 1] && tokens[dayStart + 1].lower in DAY_OF_MONTH_DATE_WORDS
        val followedByMonth = !hasChislo && (
            (dayStart + 1 < tokens.size && !used[dayStart + 1] && tokens[dayStart + 1].lower in MONTHS) ||
                (dayStart + 2 < tokens.size && !used[dayStart + 1] && !used[dayStart + 2] &&
                    tokens[dayStart + 1].lower == "of" && tokens[dayStart + 2].lower in MONTHS)
            )
        if (dayOfMonth != null && !followedByMonth && (ORDINAL_DAY_RE.matches(dayTokenLower!!) || hasChislo)) {
            val endDayIdx = if (hasChislo) dayStart + 1 else dayStart
            return if (dayOfMonth !in 1..31) {
                rejected(ParseDiagnostic(DiagnosticSeverity.ERROR, strings.dayOfMonthOutOfRange, tok.start, tokens[endDayIdx].endExclusive), endDayIdx)
            } else {
                val date = nextDayOfMonthOnOrAfter(today, dayOfMonth)
                DateForm(date, date, endDayIdx)
            }
        }

        if (!startsWithDigit) return null

        // Slash date ("03/04" -> ambiguity if both <= 12 and different!)
        val slashMatch = SLASH_DATE_RE.matchEntire(tok.text)
        if (slashMatch != null) {
            val a = slashMatch.groupValues[1].toIntOrNull()
            val b = slashMatch.groupValues[2].toIntOrNull()
            val y = slashMatch.groupValues[3]
            if (a != null && b != null && a in 1..12 && b in 1..12 && a != b) {
                return rejected(
                    ParseDiagnostic(
                        DiagnosticSeverity.AMBIGUITY,
                        strings.ambiguousSlashDate(tok.text, a, b),
                        tok.start,
                        tok.endExclusive,
                    ),
                )
            }
            val dayMonth = when {
                a != null && b != null && a > 12 -> a to b
                a != null && b != null && b > 12 -> b to a
                a != null && b != null -> a to b
                else -> null
            }
            val resolved = dayMonth?.let { (day, month) -> resolveWithRoll(day, month, y, today) }
            return if (resolved?.date == null) {
                rejected(ParseDiagnostic(DiagnosticSeverity.ERROR, strings.invalidDate(tok.text), tok.start, tok.endExclusive))
            } else {
                DateForm(resolved.date, resolved.date, index, rolledFrom = resolved.rolledFrom)
            }
        }

        // ISO YYYY-MM-DD or dot DD.MM(.YYYY)
        val iso = ISO_DATE_RE.matchEntire(tok.text)
        val dot = DOT_DATE_RE.matchEntire(tok.text)
        if (iso == null && dot == null) return null
        // Do not intercept decimal durations like "for 1.5 hours" or "in 1.5 hours" as dot dates.
        if (dot != null && index > 0 && index + 1 < tokens.size && !used[index + 1] &&
            tokens[index + 1].lower in DURATION_UNIT_WORDS &&
            (tokens[index - 1].lower in DURATION_PREPS || tokens[index - 1].lower in RELATIVE_START_PREPS)
        ) {
            return null
        }
        // "1.5" is as likely a decimal as 1 May. "0.5" and "2.0" cannot be dates at all.
        val decimal = DECIMAL_LOOKING_RE.matchEntire(tok.text)
        if (decimal != null) {
            val decimalDay = decimal.groupValues[1].toInt()
            val monthValue = decimal.groupValues[2].toInt()
            if (resolveDayMonthYear(decimalDay, monthValue, "", today) == null) return null
            val monthName = Month.of(monthValue).getDisplayName(TextStyle.FULL, displayLocale)
            return rejected(
                ParseDiagnostic(
                    DiagnosticSeverity.AMBIGUITY,
                    strings.decimalOrDate(tok.text, decimalDay, monthName, monthValue),
                    tok.start,
                    tok.endExclusive,
                ),
            )
        }
        var rolledFrom: LocalDate? = null
        val parsed = if (iso != null) {
            val y = iso.groupValues[1].toIntOrNull()
            val m = iso.groupValues[2].toIntOrNull()
            val d = iso.groupValues[3].toIntOrNull()
            safeLocalDate(y, m, d)
        } else {
            val resolved = resolveWithRoll(
                dot!!.groupValues[1].toIntOrNull(),
                dot.groupValues[2].toIntOrNull(),
                dot.groupValues[3],
                today,
            )
            rolledFrom = resolved.rolledFrom
            resolved.date
        }
        return if (parsed == null) {
            rejected(ParseDiagnostic(DiagnosticSeverity.ERROR, strings.invalidCalendarDate(tok.text), tok.start, tok.endExclusive))
        } else {
            DateForm(parsed, parsed, index, rolledFrom = rolledFrom)
        }
    }

    private fun safeLocalDate(year: Int?, month: Int?, day: Int?): LocalDate? {
        if (year == null || month == null || day == null) return null
        if (month !in 1..12 || day < 1) return null
        val maxDay = YearMonth.of(year, month).lengthOfMonth()
        return if (day <= maxDay) LocalDate.of(year, month, day) else null
    }

    private fun ordinalDay(raw: String): Int? =
        ORDINAL_SUFFIX_RE.replace(raw, "").toIntOrNull()

    /** A day of the month written as 1 or 2 digits with an optional ordinal suffix. */
    private fun monthDayNumber(raw: String): Int? =
        if (raw.firstOrNull()?.let { it in '0'..'9' } == true && MONTH_DAY_RE.matches(raw)) ordinalDay(raw) else null

    private data class YearlessDate(val date: LocalDate?, val rolledFrom: LocalDate?)

    /**
     * Resolves a day and month. Without a year, a date that already passed moves to next
     * year; [YearlessDate.rolledFrom] is that day in the current year so the caller can say so.
     */
    private fun resolveWithRoll(day: Int?, month: Int?, year: String, reference: LocalDate): YearlessDate {
        if (year.isNotEmpty()) return YearlessDate(resolveDayMonthYear(day, month, year, reference), null)
        val thisYear = safeLocalDate(reference.year, month, day)
        return YearlessDate(
            resolveDayMonthYear(day, month, "", reference),
            thisYear?.takeIf { it.isBefore(reference) },
        )
    }

    /**
     * A day of the month that binds to a monthly rule. "every 1st of the month" also makes
     * the rule when there is none; "on the 15th" only refines one, because without a monthly
     * rule it is an ordinary date.
     */
    private fun findMonthlyDay(
        tokens: List<LexToken>,
        used: BooleanArray,
        hasMonthlyRule: Boolean,
        today: LocalDate,
        strings: ParserStrings,
        displayLocale: Locale,
    ): MonthlyDay? {
        fun free(index: Int) = index < tokens.size && !used[index]
        var i = 0
        while (i < tokens.size) {
            if (used[i]) {
                i++
                continue
            }
            // English: "[every/on/the] <day> of [the/each/a] month"
            var cursor = i
            if (free(cursor + 1) && tokens[cursor].lower in MONTHLY_DAY_LEADS) cursor++
            val day = if (free(cursor)) monthDayNumber(tokens[cursor].lower) else null
            if (day != null && free(cursor + 1) && tokens[cursor + 1].lower == "of") {
                var last = cursor + 1
                if (free(last + 1) && tokens[last + 1].lower in MONTH_ARTICLES) last++
                if (free(last + 1) && tokens[last + 1].lower == "month") {
                    return MonthlyDay(day, i, last + 1, makesRule = true)
                }
            }
            // Russian: "каждое 15-е [число] [каждого месяца]"
            if (tokens[i].lower in MONTHLY_EVERY_MODIFIERS && free(i + 1)) {
                val dayTok = tokens[i + 1].lower
                val ruDay = monthDayNumber(dayTok)
                val hasChislo = free(i + 2) && tokens[i + 2].lower in DAY_OF_MONTH_DATE_WORDS
                val after = if (hasChislo) i + 2 else i + 1
                val nextNotMonth = !free(after + 1) || tokens[after + 1].lower !in MONTHS
                if (ruDay != null && (ORDINAL_DAY_RE.matches(dayTok) || hasChislo) && nextNotMonth) {
                    var last = after
                    if (free(last + 1) && tokens[last + 1].lower == "каждого" && free(last + 2) && tokens[last + 2].lower in MONTHLY_GENITIVE_WORDS) {
                        last += 2
                    } else if (free(last + 1) && tokens[last + 1].lower in MONTHLY_GENITIVE_WORDS) {
                        last++
                    }
                    return MonthlyDay(ruDay, i, last, makesRule = true)
                }
            }
            // Russian: "15-го каждого месяца" or "15 числа каждого месяца"
            val bareDayTok = tokens[i].lower
            val bareRuDay = monthDayNumber(bareDayTok)
            if (bareRuDay != null) {
                var ruCursor = i
                val hasChislo = free(ruCursor + 1) && tokens[ruCursor + 1].lower in DAY_OF_MONTH_DATE_WORDS
                if (hasChislo) ruCursor++
                if ((ORDINAL_DAY_RE.matches(bareDayTok) || hasChislo) &&
                    free(ruCursor + 1) && tokens[ruCursor + 1].lower == "каждого" &&
                    free(ruCursor + 2) && tokens[ruCursor + 2].lower in MONTHLY_GENITIVE_WORDS
                ) {
                    return MonthlyDay(bareRuDay, i, ruCursor + 2, makesRule = true)
                }
            }
            i++
        }
        if (!hasMonthlyRule) return null
        i = 0
        while (i < tokens.size) {
            if (used[i]) {
                i++
                continue
            }
            // The ending date can also contain an ordinal, as in "monthly until the 15th".
            if (tokens[i].lower in UNTIL_WORDS && free(i + 1)) {
                val end = matchDateForm(tokens, used, i + 1, today, strings, displayLocale)
                if (end != null) {
                    i = end.lastIndex + 1
                    continue
                }
            }
            var cursor = i
            while (free(cursor + 1) && tokens[cursor].lower in DAY_OF_MONTH_LEADS) {
                cursor++
            }
            val day = if (used[cursor]) null else monthDayNumber(tokens[cursor].lower)
            val hasChislo = free(cursor + 1) && tokens[cursor + 1].lower in DAY_OF_MONTH_DATE_WORDS
            // A bare number is left alone: "Rent monthly 850" / "ежемесячно 50000" names no day.
            if (day != null && (ORDINAL_DAY_RE.matches(tokens[cursor].lower) || hasChislo)) {
                var last = if (hasChislo) cursor + 1 else cursor
                // Do not steal "15-го" from "15-го мая" or "15th of May" when not followed by "числа".
                if (!hasChislo && (
                        (free(last + 1) && tokens[last + 1].lower in MONTHS) ||
                            (free(last + 1) && tokens[last + 1].lower == "of" && free(last + 2) && tokens[last + 2].lower in MONTHS)
                        )
                ) {
                    i++
                    continue
                }
                if (free(last + 1) && tokens[last + 1].lower == "of" && free(last + 2) &&
                    tokens[last + 2].lower in MONTH_ARTICLES && free(last + 3) && tokens[last + 3].lower == "month"
                ) {
                    last += 3
                } else if (free(last + 1) && tokens[last + 1].lower == "каждого" && free(last + 2) &&
                    tokens[last + 2].lower in MONTHLY_GENITIVE_WORDS
                ) {
                    last += 2
                } else if (free(last + 1) && tokens[last + 1].lower in MONTHLY_GENITIVE_WORDS) {
                    last++
                }
                return MonthlyDay(day, i, last, makesRule = false)
            }
            i++
        }
        return null
    }

    /** The first date from [from] on that has day [day], skipping months that lack it. */
    private fun nextDayOfMonthOnOrAfter(from: LocalDate, day: Int): LocalDate {
        var month = YearMonth.from(from)
        repeat(12) {
            if (day <= month.lengthOfMonth()) {
                val candidate = month.atDay(day)
                if (!candidate.isBefore(from)) return candidate
            }
            month = month.plusMonths(1)
        }
        return from
    }

    /** Span of a located date diagnostic, underlined as an error or as an ambiguity. */
    private fun spanOf(diagnostic: ParseDiagnostic): TokenSpan = TokenSpan(
        requireNotNull(diagnostic.start),
        requireNotNull(diagnostic.endExclusive),
        if (diagnostic.severity == DiagnosticSeverity.ERROR) SpanKind.ERROR else SpanKind.AMBIGUOUS,
    )

    private fun resolveDayMonthYear(day: Int?, month: Int?, yearStr: String, reference: LocalDate): LocalDate? {
        if (day == null || month == null || month !in 1..12 || day !in 1..31) return null
        if (yearStr.isNotEmpty()) {
            if (yearStr.length != 2 && yearStr.length != 4) return null
            val rawY = yearStr.toIntOrNull() ?: return null
            val year = if (yearStr.length == 2) 2000 + rawY else rawY
            if (year !in MIN_EXPLICIT_YEAR..MAX_EXPLICIT_YEAR) return null
            return safeLocalDate(year, month, day)
        }
        val thisYear = safeLocalDate(reference.year, month, day)
        if (thisYear != null && !thisYear.isBefore(reference)) return thisYear
        val nextYear = safeLocalDate(reference.year + 1, month, day)
        if (nextYear != null) return nextYear
        // Leap day (29 Feb): find next valid leap year
        if (month == 2 && day == 29) {
            for (y in (reference.year + 2)..(reference.year + 8)) {
                val cand = safeLocalDate(y, 2, 29)
                if (cand != null) return cand
            }
        }
        return null
    }

    private fun parseSingleTime(raw: String): LocalTime? {
        val m24 = TIME_24_RE.matchEntire(raw)
        if (m24 != null) {
            val h = m24.groupValues[1].toIntOrNull() ?: return null
            val min = m24.groupValues[2].toIntOrNull() ?: return null
            if (h !in 0..23 || min !in 0..59) return null
            return LocalTime.of(h, min)
        }
        val m12 = TIME_12_RE.matchEntire(raw)
        if (m12 != null) {
            val h = m12.groupValues[1].toIntOrNull() ?: return null
            val min = m12.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
            val meridiem = m12.groupValues[3]
            if (h !in 1..12 || min !in 0..59) return null
            val hour24 = when {
                meridiem == "am" && h == 12 -> 0
                meridiem == "pm" && h == 12 -> 12
                meridiem == "pm" -> h + 12
                else -> h
            }
            return LocalTime.of(hour24, min)
        }
        return null
    }

    /**
     * Resolves both ends of an explicit time range such as "10-11:30" or "2pm-3". A bare
     * hour means :00 and an end without am/pm takes the other end's. When that inheritance
     * reverses the range, the bare end means the other half of the day: "11-1pm" is
     * 11:00 to 13:00. A null end marks an hour that no notation allows.
     */
    private fun resolveTimeRange(leftRaw: String, rightRaw: String): ResolvedRange {
        val left = TIME_PART_RE.matchEntire(leftRaw) ?: return ResolvedRange(null, null)
        val right = TIME_PART_RE.matchEntire(rightRaw) ?: return ResolvedRange(null, null)
        val leftMeridiem = left.groupValues[3]
        val rightMeridiem = right.groupValues[3]
        val leftHour = left.groupValues[1].toIntOrNull()
        val rightHour = right.groupValues[1].toIntOrNull()
        val leftCanInherit = leftMeridiem.isEmpty() && leftHour != null && leftHour in 1..12
        val rightCanInherit = rightMeridiem.isEmpty() && rightHour != null && rightHour in 1..12
        var start = timeFromPart(left, if (leftCanInherit) rightMeridiem else leftMeridiem)
        var end = timeFromPart(right, if (rightCanInherit) leftMeridiem else rightMeridiem)
        if (start != null && end != null && !end.isAfter(start) && (leftMeridiem.isEmpty() xor rightMeridiem.isEmpty())) {
            if (leftCanInherit) {
                start = timeFromPart(left, if (rightMeridiem == "pm") "am" else "pm")
            } else if (rightCanInherit) {
                end = timeFromPart(right, if (leftMeridiem == "pm") "am" else "pm")
            }
        }
        return ResolvedRange(start, end)
    }

    private fun timeFromPart(part: MatchResult, meridiem: String): LocalTime? {
        val hour = part.groupValues[1].toIntOrNull() ?: return null
        val minute = part.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
        if (minute !in 0..59) return null
        if (meridiem.isEmpty()) return if (hour in 0..23) LocalTime.of(hour, minute) else null
        if (hour !in 1..12) return null
        val hour24 = when {
            meridiem == "am" && hour == 12 -> 0
            meridiem == "pm" && hour == 12 -> 12
            meridiem == "pm" -> hour + 12
            else -> hour
        }
        return LocalTime.of(hour24, minute)
    }

    private fun parseTimeEndpoint(tok: LexToken): ParsedTimeEndpoint? =
        when {
            TIME_24_RE.matches(tok.lower) -> {
                val parsed = parseSingleTime(tok.lower)
                ParsedTimeEndpoint(parsed, parsed?.hour, isBareHour = false, textLength = tok.text.length, isExplicit24OrMeridiem = true)
            }
            TIME_12_RE.matches(tok.lower) -> {
                val parsed = parseSingleTime(tok.lower)
                ParsedTimeEndpoint(parsed, parsed?.hour, isBareHour = false, textLength = tok.text.length, isExplicit24OrMeridiem = true)
            }
            BARE_HOUR_2D_RE.matches(tok.text) -> {
                val hour = tok.text.toIntOrNull()
                if (hour != null && hour in 0..23) {
                    ParsedTimeEndpoint(LocalTime.of(hour, 0), hour, isBareHour = true, textLength = tok.text.length, isExplicit24OrMeridiem = false)
                } else null
            }
            else -> null
        }

    private fun isDurationToken(raw: String): Boolean =
        raw.isNotEmpty() && raw.first() in '0'..'9' && (DURATION_COMPOUND_RE.matches(raw) || DURATION_UNIT_RE.matches(raw))

    private fun matchDuration(tokens: List<LexToken>, used: BooleanArray, startIdx: Int): DurationMatch? {
        if (startIdx >= tokens.size || used[startIdx]) return null
        val first = tokens[startIdx]
        if (isDurationToken(first.lower)) {
            val hourMatch = DURATION_HOUR_INT_TOKEN_RE.matchEntire(first.lower)
            if (hourMatch != null && startIdx + 1 < tokens.size && !used[startIdx + 1]) {
                val minMatch = DURATION_MIN_INT_TOKEN_RE.matchEntire(tokens[startIdx + 1].lower)
                if (minMatch != null) {
                    val hours = hourMatch.groupValues[1].toIntOrNull()
                    val mins = minMatch.groupValues[1].toIntOrNull()
                    if (hours != null && mins != null) {
                        return DurationMatch((hours * 60L + mins).takeIf { it in 1..1440 }?.toInt(), startIdx + 1)
                    }
                }
            }
            return DurationMatch(parseDurationMinutes(first.lower), startIdx)
        }
        if (startIdx + 1 >= tokens.size || used[startIdx + 1]) return null
        if (!DECIMAL_OR_INT_RE.matches(first.text)) return null
        val unit1 = tokens[startIdx + 1].lower
        if (unit1 !in DURATION_UNIT_WORDS) return null
        val amount1 = first.text.replace(',', '.').toDoubleOrNull() ?: return null
        val isHour1 = unit1 in DURATION_HOUR_WORDS
        if (isHour1 && BARE_HOUR_RE.matches(first.text) && startIdx + 3 < tokens.size && !used[startIdx + 2] && !used[startIdx + 3]) {
            val secondNum = tokens[startIdx + 2]
            val unit2 = tokens[startIdx + 3].lower
            if (BARE_HOUR_RE.matches(secondNum.text) && unit2 in DURATION_MIN_WORDS) {
                val hours = first.text.toIntOrNull()
                val mins = secondNum.text.toIntOrNull()
                if (hours != null && mins != null) {
                    return DurationMatch((hours * 60L + mins).takeIf { it in 1..1440 }?.toInt(), startIdx + 3)
                }
            }
        }
        val minutes = Math.round(if (isHour1) amount1 * 60 else amount1).takeIf { it in 1..1440 }?.toInt()
        return DurationMatch(minutes, startIdx + 1)
    }

    private fun parseDurationMinutes(raw: String): Int? {
        val compound = DURATION_COMPOUND_RE.matchEntire(raw)
        if (compound != null && raw.isNotEmpty()) {
            val hours = compound.groupValues[1].ifEmpty { "0" }.toIntOrNull() ?: return null
            val minutes = compound.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
            return (hours * 60L + minutes).takeIf { it in 1..1440 }?.toInt()
        }
        val unit = DURATION_UNIT_RE.matchEntire(raw) ?: return null
        val amount = unit.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val unitText = unit.groupValues[2]
        val isHour = unitText.startsWith('h') || unitText.startsWith('ч')
        val minutes = if (isHour) amount * 60 else amount
        return Math.round(minutes).takeIf { it in 1..1440 }?.toInt()
    }

    private fun nextWeekdayOnOrAfter(from: LocalDate, target: DayOfWeek): LocalDate {
        var d = from
        repeat(7) {
            if (d.dayOfWeek == target) return d
            d = d.plusDays(1)
        }
        return d
    }

    private fun nextWeekdayStrictlyAfter(from: LocalDate, target: DayOfWeek): LocalDate =
        nextWeekdayOnOrAfter(from.plusDays(1), target)

    private fun earliestWeekdayOnOrAfter(from: LocalDate, targets: Set<DayOfWeek>): LocalDate {
        var d = from
        repeat(7) {
            if (d.dayOfWeek in targets) return d
            d = d.plusDays(1)
        }
        return from
    }

    /** Index of the "//" that opens a note at the start of a word outside quotes, or -1. */
    private fun noteStartIndex(input: String): Int {
        var inQuotes = false
        var index = 0
        while (index < input.length) {
            val char = input[index]
            when {
                plainEquivalent(char) == '"' -> inQuotes = !inQuotes
                !inQuotes && char == '/' && input.getOrNull(index + 1) == '/' &&
                    (index == 0 || input[index - 1].isWhitespace()) -> return index
            }
            index++
        }
        return -1
    }

    private fun normalizeTypography(input: String): String {
        var needsNormalize = false
        for (i in input.indices) {
            if (plainEquivalent(input[i]) != input[i]) {
                needsNormalize = true
                break
            }
        }
        if (!needsNormalize) return input
        return buildString(input.length) {
            for (i in input.indices) append(plainEquivalent(input[i]))
        }
    }

    private fun tokenize(input: String): List<LexToken> = buildList {
        val matcher = TOKEN_REGEX.toPattern().matcher(input)
        var offset = 0
        while (offset <= input.length && matcher.find(offset)) {
            val start = matcher.start()
            val word = matcher.group()
            // Sentence punctuation only ends a word: "tomorrow," and "5pm." still mean
            // "tomorrow" and "5pm". A lone mark in "Party !" is plain title text.
            val trimmed = word.trimEnd(*SENTENCE_PUNCTUATION)
            val core = if (trimmed.isEmpty() && word[0] in "@!#") word else trimmed
            val tail = word.substring(core.length)
            val length = tokenLength(core, lastOrNull())
            val rawPiece = core.substring(0, length)
            val endsWord = start + length == start + core.length
            val piece = if (!endsWord) {
                val p = rawPiece.trimEnd(*SENTENCE_PUNCTUATION)
                if (p.isEmpty() && rawPiece.isNotEmpty() && rawPiece[0] in "@!#") rawPiece else p
            } else rawPiece
            offset = start + length + if (endsWord) tail.length else 0
            val typed = if (endsWord) rawPiece + tail else rawPiece
            add(LexToken(piece, normalizeLower(piece), typed, start, start + piece.length))
        }
    }

    private fun tokenLength(word: String, previousToken: LexToken?): Int {
        val boundary = MODIFIER_START_RE.find(word)?.range?.first ?: return word.length
        if (boundary == 0 || EMAIL_TOKEN_RE.matches(word)) return word.length
        val previous = previousToken?.lower
        val prefix = normalizeLower(word.substring(0, boundary))
        val timeRange = TIME_RANGE_RE.matches(prefix) && !BARE_HOUR_RANGE_RE.matches(prefix)
        val bareHourAfterPrep = (previous in AT_PREPOSITIONS || previous == "с" || previous == "до") &&
            (BARE_HOUR_RE.matches(prefix) || BARE_HOUR_RANGE_RE.matches(prefix))
        val isTime = TIME_24_RE.matches(prefix) || TIME_12_RE.matches(prefix) || timeRange || bareHourAfterPrep
        val isDuration = ((previous in RELATIVE_START_PREPS || previous in DURATION_PREPS) && isDurationToken(prefix)) ||
            (previous != null && DECIMAL_OR_INT_RE.matches(previous) && prefix in DURATION_UNIT_WORDS)
        val isSpacedReminder = (previousToken?.text == "!" || previousToken?.hasSingleTrailingExclamation == true) &&
            REMINDER_VAL_RE.matches(prefix)
        if (isTime || isDuration || isSpacedReminder) return boundary
        return findGluedReminderBoundary(word) ?: word.length
    }

    private fun findGluedReminderBoundary(word: String): Int? {
        if ("://" in word) return null
        var idx = word.indexOf('!', startIndex = 1)
        while (idx > 0) {
            val nextMod = MODIFIER_START_RE.find(word, idx + 1)?.range?.first ?: word.length
            val body = normalizeLower(word.substring(idx + 1, nextMod))
            if (REMINDER_VAL_RE.matches(body)) return idx
            idx = word.indexOf('!', startIndex = idx + 1)
        }
        return null
    }

    private fun isSpacedReminderCandidate(tokens: List<LexToken>, valueIndex: Int): Boolean {
        val valueToken = tokens.getOrNull(valueIndex) ?: return false
        if (valueToken.text.isEmpty() || valueToken.text.startsWith('!')) return false
        val match = REMINDER_VAL_RE.matchEntire(valueToken.lower) ?: return false
        val digits = match.groupValues[1]
        val unit = match.groupValues[2]
        if (unit.isNotEmpty()) return true
        if (digits.length >= 4) return false
        val following = tokens.getOrNull(valueIndex + 1)?.lower
        if (following != null && (
                following in MONTHS || following in DAY_OFFSET_UNITS ||
                    following in COUNT_WORDS || following in DAY_OF_MONTH_DATE_WORDS || following == "of"
                )
        ) {
            return false
        }
        return true
    }
}

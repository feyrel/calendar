package org.feyrel.calendar.parser

import java.time.temporal.ChronoUnit
import java.util.Locale

internal class ParserStrings private constructor(private val russian: Boolean) {

    val useCalendarTag: String
        get() = if (russian) {
            "Укажите тег календаря, например #работа"
        } else {
            "Use a calendar tag such as #work"
        }

    fun multipleCalendarTags(calendarName: String): String =
        if (russian) {
            "Указано несколько тегов календаря; выбран «#$calendarName»"
        } else {
            "Multiple calendar tags specified; keeping '#$calendarName'"
        }

    fun unknownCalendar(tag: String, available: List<String>): String =
        if (russian) {
            val avail = available.joinToString().ifEmpty { "нет" }
            "Неизвестный календарь «#$tag» (доступно: $avail)"
        } else {
            val avail = available.joinToString().ifEmpty { "none" }
            "Unknown calendar '#$tag' (available: $avail)"
        }

    val closeQuotedLocation: String
        get() = if (russian) {
            "Закройте место в кавычках двойной кавычкой"
        } else {
            "Close the quoted location with a double quote"
        }

    val addSpaceAfterQuotedLocation: String
        get() = if (russian) {
            "Добавьте пробел после места в кавычках"
        } else {
            "Add a space after the quoted location"
        }

    val addLocationAfterAt: String
        get() = if (russian) {
            "Укажите место после «@» (например @discord)"
        } else {
            "Add a location after '@' (e.g. @discord)"
        }

    fun multipleLocations(location: String): String =
        if (russian) {
            "Указано несколько мест; выбрано «@$location»"
        } else {
            "Multiple locations specified; keeping '@$location'"
        }

    fun invalidReminder(displayText: String): String =
        if (russian) {
            "Некорректное напоминание «$displayText» (например !10, !30м, !1ч, !1д)"
        } else {
            "Invalid reminder '$displayText' (use e.g. !10, !30m, !1h, !1d)"
        }

    fun reminderOutOfRange(displayText: String): String =
        if (russian) {
            "Напоминание «$displayText» вне диапазона (макс. 30 дней)"
        } else {
            "Reminder '$displayText' out of range (max 30 days)"
        }

    val monthlyDayNeedsMonthlyRule: String
        get() = if (russian) {
            "Число месяца требует ежемесячного правила (например «ежемесячно 15-го»)"
        } else {
            "A day of the month needs a monthly rule (e.g. 'monthly on the 15th')"
        }

    val dayOfMonthOutOfRange: String
        get() = if (russian) {
            "Укажите число месяца от 1 до 31"
        } else {
            "Use a day of the month from 1 to 31"
        }

    val singleDateAfterUntil: String
        get() = if (russian) {
            "Укажите одну дату после «до»"
        } else {
            "Use a single date after 'until'"
        }

    val oneUntilDate: String
        get() = if (russian) {
            "Укажите одну дату окончания («до»)"
        } else {
            "Use one 'until' date"
        }

    fun countOutOfRange(maxCount: Int): String =
        if (russian) {
            "Укажите количество повторений от 1 до $maxCount"
        } else {
            "Use a count from 1 to $maxCount"
        }

    val countOrUntilConflict: String
        get() = if (russian) {
            "Укажите либо количество повторений, либо дату окончания («до»)"
        } else {
            "Use either a count or an until date, not both"
        }

    val oneOccurrenceCount: String
        get() = if (russian) {
            "Укажите одно количество повторений"
        } else {
            "Use one occurrence count"
        }

    val multipleDates: String
        get() = if (russian) "Указано несколько дат" else "Multiple dates found in input"

    fun dateRolledForward(passedFormatted: String, resolvedFormatted: String): String =
        if (russian) {
            "Дата $passedFormatted в этом году уже прошла, поэтому выбран $resolvedFormatted"
        } else {
            "$passedFormatted has already passed this year, so the date is $resolvedFormatted"
        }

    val multipleTimes: String
        get() = if (russian) "Указано несколько вариантов времени" else "Multiple times found in input"

    val midnightAmbiguous: String
        get() = if (russian) {
            "Слово «полночь» неоднозначно: укажите 00:00 для начала дня или 23:59 для конца"
        } else {
            "'midnight' is ambiguous: write 00:00 for the start of the day or 23:59 for the end"
        }

    fun invalidTimeRange(expr: String): String =
        if (russian) "Некорректный интервал времени «$expr»" else "Invalid time range '$expr'"

    fun endTimeBeforeStart(expr: String): String =
        if (russian) {
            "Время окончания должно быть позже времени начала в «$expr»"
        } else {
            "End time must be after start time in '$expr'"
        }

    fun invalidTime(expr: String): String =
        if (russian) "Некорректное время «$expr»" else "Invalid time '$expr'"

    fun ambiguousTimeRange(expr: String, h1: Int, h2: Int): String =
        if (russian) {
            "Неоднозначный интервал «$expr»: укажите формат 24 ч (например %02d:00-%02d:00)".format(Locale.ROOT, h1, h2)
        } else {
            "Ambiguous time range '$expr': specify 24h (e.g. %02d:00-%02d:00) or am/pm".format(Locale.ROOT, h1, h2)
        }

    fun ambiguousBareTime(expr: String, bare: Int): String =
        if (russian) {
            "Неоднозначное время «$expr»: укажите формат 24 ч (например %02d:00)".format(Locale.ROOT, bare)
        } else {
            "Ambiguous time '$expr': specify 24h (e.g. %02d:00) or am/pm (e.g. ${bare}pm)".format(Locale.ROOT, bare)
        }

    fun invalidBareHour(expr: String): String =
        if (russian) {
            "Некорректное время «$expr» (час должен быть от 0 до 23)"
        } else {
            "Invalid time '$expr' (hour must be 0..23)"
        }

    val relativeStartOutOfRange: String
        get() = if (russian) {
            "Укажите смещение начала от 1 минуты до 24 часов"
        } else {
            "Use a start offset from 1 minute to 24 hours"
        }

    val relativeStartConflict: String
        get() = if (russian) {
            "Укажите либо относительное время («через ...»), либо дату или повтор"
        } else {
            "Use a relative start or a date or recurrence"
        }

    val dateRangeWithTime: String
        get() = if (russian) {
            "Диапазон дат не может иметь время. Укажите одну дату со временем или уберите время для события на несколько дней"
        } else {
            "A date range cannot have a time. Use one date with the time, or drop the time for an all-day range"
        }

    fun dateRangeRepeatsDaily(startFormatted: String, endFormatted: String): String =
        if (russian) {
            "Повторяется ежедневно с $startFormatted по $endFormatted"
        } else {
            "Repeats daily from $startFormatted to $endFormatted"
        }

    val dateRangeRecurrenceEndConflict: String
        get() = if (russian) {
            "Диапазон дат уже задаёт окончание серии — уберите «до» или количество повторений"
        } else {
            "The date range already sets when the series ends — remove 'until' or the count"
        }

    fun multiDateBatchNotice(count: Int): String =
        if (russian) {
            "Будет создано отдельных событий: $count"
        } else {
            "Will create $count separate events"
        }

    val addEventTitle: String
        get() = if (russian) "Добавьте название события" else "Add an event title"

    val noDateSpecified: String
        get() = if (russian) {
            "Дата не указана — добавьте дату (например «сегодня», «завтра», «пт», «15.12»), «через ...» или повтор"
        } else {
            "No date specified — add a date (e.g. 'today', 'tmr', 'fri', '15.12'), relative start, or recurrence"
        }

    val untilBeforeStart: String
        get() = if (russian) {
            "Дата окончания («до») должна быть не раньше даты начала серии"
        } else {
            "The 'until' date must be on or after the series start date"
        }

    fun monthlyStartMismatch(day: Int): String =
        if (russian) {
            "Дата начала должна приходиться на $day-е число для этого ежемесячного правила"
        } else {
            "The start date must fall on day $day for this monthly rule"
        }

    fun startsInPast(dateFormatted: String, timeFormatted: String): String =
        if (russian) {
            "Начало в прошлом: $dateFormatted в $timeFormatted"
        } else {
            "Starts in the past: $dateFormatted at $timeFormatted"
        }

    val dateInPast: String
        get() = if (russian) "Эта дата уже прошла" else "This date is in the past"

    fun invalidRecurrenceInterval(num: Int): String =
        if (russian) "Некорректный интервал повторения «$num»" else "Invalid recurrence interval '$num'"

    fun invalidDateRange(expr: String): String =
        if (russian) "Некорректный диапазон дат «$expr»" else "Invalid date range '$expr'"

    fun endDateBeforeStart(expr: String): String =
        if (russian) "Дата окончания раньше даты начала в «$expr»" else "End date is before start date in '$expr'"

    fun dayOffsetOutOfRange(maxOffset: Int, unit: ChronoUnit): String =
        if (russian) {
            val unitLabel = when (unit) {
                ChronoUnit.DAYS -> "дней"
                ChronoUnit.WEEKS -> "недель"
                ChronoUnit.MONTHS -> "месяцев"
                ChronoUnit.YEARS -> "лет"
                else -> unit.name.lowercase(Locale.ROOT)
            }
            "Укажите смещение от 1 до $maxOffset $unitLabel"
        } else {
            "Use an offset from 1 to $maxOffset ${unit.name.lowercase(Locale.ROOT)}"
        }

    fun invalidCalendarDate(expr: String): String =
        if (russian) "Некорректная календарная дата «$expr»" else "Invalid calendar date '$expr'"

    fun ambiguousSlashDate(expr: String, a: Int, b: Int): String =
        if (russian) {
            "Неоднозначная дата со слешем «$expr» (ДД/ММ или ММ/ДД). Используйте ДД.ММ (например $a.$b) или ГГГГ-ММ-ДД"
        } else {
            "Ambiguous slash date '$expr' (DD/MM vs MM/DD). Use DD.MM (e.g. $a.$b) or YYYY-MM-DD"
        }

    fun invalidDate(expr: String): String =
        if (russian) "Некорректная дата «$expr»" else "Invalid date '$expr'"

    fun decimalOrDate(expr: String, dayOfMonth: Int, monthName: String, monthValue: Int): String =
        if (russian) {
            "«$expr» может быть дробным числом или датой $dayOfMonth $monthName. Для даты напишите 0$dayOfMonth.0$monthValue"
        } else {
            "'$expr' could be a decimal number or $dayOfMonth $monthName. Write 0$dayOfMonth.0$monthValue for the date"
        }

    companion object {
        private val ENGLISH = ParserStrings(russian = false)
        private val RUSSIAN = ParserStrings(russian = true)
        private val RU_LOCALE: Locale = Locale.forLanguageTag("ru")

        fun isRussianLocale(locale: Locale): Boolean = locale.language.equals("ru", ignoreCase = true)

        fun forLocale(locale: Locale): ParserStrings = if (isRussianLocale(locale)) RUSSIAN else ENGLISH

        fun displayLocale(locale: Locale): Locale = if (isRussianLocale(locale)) RU_LOCALE else Locale.ENGLISH

        val ENGLISH_SYNTAX_HELP: List<SyntaxHelpItem> = listOf(
            SyntaxHelpItem("Dentist tmr 15:00", "Tomorrow at 15:00 (uses calendar default duration)"),
            SyntaxHelpItem("Call in 30m", "Starts 30 minutes from now"),
            SyntaxHelpItem("Call tomorrow at 16 for 30m", "Starts at 16:00 and lasts 30 minutes"),
            SyntaxHelpItem("Meeting at 10@discord!5m#work", "Selected date + time + location + reminder + calendar"),
            SyntaxHelpItem("Exam 15.12 09:00-11:00", "DD.MM date + explicit time range"),
            SyntaxHelpItem("Gym mon wed fri 18:00", "Recurring weekly on Mon/Wed/Fri"),
            SyntaxHelpItem("Meeting fri 14:00 !30m", "Next Friday + 30m reminder"),
            SyntaxHelpItem("Standup daily 09:30 for 15m #work", "Daily recurrence + duration + calendar tag"),
            SyntaxHelpItem("Conference 10.07-12.07", "Multi-day all-day event"),
            SyntaxHelpItem("Meeting daily at 17 21.12-24.12", "Daily series bounded by a date range"),
            SyntaxHelpItem("Work 09:00-17:00 Mon-Fri", "Daily timed series for Mon–Fri"),
            SyntaxHelpItem("Dentist 21.12, 23.12, 27.12 15:00", "Separate events on multiple dates"),
            SyntaxHelpItem("Flight 21.12 22:00 - 22.12 06:00", "Continuous multi-day timed event"),
            SyntaxHelpItem("Rent every month 2026-12-01 !1d", "Monthly recurrence + ISO date + 1-day reminder"),
            SyntaxHelpItem("Call Jun 3 2:30pm-3pm !10", "Month name + 12h time + 10m reminder"),
            SyntaxHelpItem("Meeting tmr 14:00 // bring laptop", "Everything after // is the note"),
        )

        val RUSSIAN_SYNTAX_HELP: List<SyntaxHelpItem> = listOf(
            SyntaxHelpItem("Стоматолог завтра 15:00", "Завтра в 15:00 (длительность по умолчанию)"),
            SyntaxHelpItem("Созвон через 30м", "Начнется через 30 минут от текущего времени"),
            SyntaxHelpItem("Звонок завтра в 16 на 30м", "Начало в 16:00, длительность 30 минут"),
            SyntaxHelpItem("Встреча в 10@discord!5м#работа", "Выбранная дата + время + место + напоминание + календарь"),
            SyntaxHelpItem("Экзамен 15.12 09:00-11:00", "Дата ДД.ММ + явный интервал времени"),
            SyntaxHelpItem("Зал пн ср пт 18:00", "Повтор каждую неделю в пн, ср и пт"),
            SyntaxHelpItem("Встреча пт 14:00 !30м", "Ближайшая пятница + напоминание за 30 минут"),
            SyntaxHelpItem("Стендап ежедневно 09:30 на 15м #работа", "Ежедневный повтор + длительность + календарь"),
            SyntaxHelpItem("Конференция 10.07-12.07", "Многодневное событие на весь день"),
            SyntaxHelpItem("Встреча ежедневно в 17 21.12-24.12", "Ежедневный повтор в диапазоне дат"),
            SyntaxHelpItem("Работа 09:00-17:00 пн-пт", "Ежедневное событие с пн по пт"),
            SyntaxHelpItem("Стоматолог 21.12, 23.12, 27.12 15:00", "Отдельные события на несколько дат"),
            SyntaxHelpItem("Рейс 21.12 22:00 - 22.12 06:00", "Непрерывное событие на несколько дней со временем"),
            SyntaxHelpItem("Аренда каждый месяц 2026-12-01 !1д", "Ежемесячный повтор + дата + напоминание за 1 день"),
            SyntaxHelpItem("Встреча 3 июн 14:30-15:00 !10", "Месяц словом + время + напоминание за 10 минут"),
            SyntaxHelpItem("Совещание завтра 14:00 // взять ноутбук", "Все после // сохраняется как заметка"),
        )

        fun syntaxHelp(locale: Locale): List<SyntaxHelpItem> =
            if (isRussianLocale(locale)) RUSSIAN_SYNTAX_HELP else ENGLISH_SYNTAX_HELP
    }
}

package org.feyrel.calendar.parser

import org.feyrel.calendar.model.RecurrenceEngine
import org.feyrel.calendar.model.RecurrenceFrequency
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

class RussianPlaintextEventParserTest {

    // Fixed reference: Wednesday, 2026-12-02 10:00 Europe/Berlin
    private val berlin = ZoneId.of("Europe/Berlin")
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-02T09:00:00Z"), berlin)
    private val ruLocale = Locale.forLanguageTag("ru")
    private val calendars = listOf(
        CalendarTarget("cal-personal", "Личное"),
        CalendarTarget("cal-work", "Работа", defaultDurationMinutes = 30),
        CalendarTarget("cal-study", "Учёба"),
    )
    private val ruCtx = ParseContext(
        clock = fixedClock,
        zoneId = berlin,
        locale = ruLocale,
        availableCalendars = calendars,
        defaultCalendarId = "cal-personal",
        use24HourClock = true,
    )
    private val enCtx = ruCtx.copy(locale = Locale.ENGLISH)
    private val parser = PlaintextEventParser()

    @Test
    fun `parses Russian relative dates and named months`() {
        val today = parser.parse("Созвон сегодня 15:00", ruCtx)
        assertTrue(today.canSave)
        assertEquals("Созвон", today.title)
        assertEquals(LocalDate.of(2026, 12, 2), today.startDate)
        assertEquals(LocalTime.of(15, 0), today.startTime)

        val tmr = parser.parse("Стоматолог завтра 10:30", ruCtx)
        assertEquals("Стоматолог", tmr.title)
        assertEquals(LocalDate.of(2026, 12, 3), tmr.startDate)

        val dayAfter = parser.parse("Поездка послезавтра", ruCtx)
        assertTrue(dayAfter.allDay)
        assertEquals(LocalDate.of(2026, 12, 4), dayAfter.startDate)

        val offsetDays = parser.parse("Дедлайн через 3 дня", ruCtx)
        assertEquals("Дедлайн", offsetDays.title)
        assertEquals(LocalDate.of(2026, 12, 5), offsetDays.startDate)

        val offsetWeeks = parser.parse("Отпуск через 2 недели", ruCtx)
        assertEquals(LocalDate.of(2026, 12, 16), offsetWeeks.startDate)

        val namedDate = parser.parse("День рождения 15 мая 2027", ruCtx)
        assertEquals("День рождения", namedDate.title)
        assertEquals(LocalDate.of(2027, 5, 15), namedDate.startDate)

        val rolledMonth = parser.parse("Встреча 3 мая", ruCtx)
        assertEquals(LocalDate.of(2027, 5, 3), rolledMonth.startDate)
        assertTrue(rolledMonth.diagnostics.any { it.severity == DiagnosticSeverity.INFO })
    }

    @Test
    fun `parses Russian weekdays and determiners with inflections`() {
        // Wednesday 2026-12-02 -> Friday is 2026-12-04
        val friday = parser.parse("Встреча в пятницу 14:00", ruCtx)
        assertEquals("Встреча", friday.title)
        assertEquals(LocalDate.of(2026, 12, 4), friday.startDate)
        assertEquals(LocalTime.of(14, 0), friday.startTime)

        // "в эту среду" = today (2026-12-02); "в следующую среду" = next week (2026-12-09)
        val thisWed = parser.parse("Совет в эту среду 12:00", ruCtx)
        assertEquals("Совет", thisWed.title)
        assertEquals(LocalDate.of(2026, 12, 2), thisWed.startDate)

        val nextWed = parser.parse("Совет в следующую среду 12:00", ruCtx)
        assertEquals("Совет", nextWed.title)
        assertEquals(LocalDate.of(2026, 12, 9), nextWed.startDate)

        val tuesdayVo = parser.parse("Тренировка во вторник 19:00", ruCtx)
        assertEquals("Тренировка", tuesdayVo.title)
        assertEquals(LocalDate.of(2026, 12, 8), tuesdayVo.startDate)
    }

    @Test
    fun `parses Russian time prepositions, noon, relative start, durations, reminders, and tags`() {
        val glued = parser.parse("Встреча в 10@discord!5м#работа // обсудить релиз", ruCtx.copy(preselectedDate = LocalDate.of(2026, 12, 5)))
        assertTrue(glued.canSave)
        assertEquals("Встреча", glued.title)
        assertEquals("discord", glued.location)
        assertEquals("cal-work", glued.calendarId)
        assertEquals("обсудить релиз", glued.note)
        assertEquals(LocalTime.of(10, 0), glued.startTime)
        assertEquals(LocalTime.of(10, 30), glued.endTime) // Work calendar default duration = 30m
        assertEquals(listOf(5), glued.reminders.map { it.minutesBefore })

        val bareRange = parser.parse("Занятия завтра в 14-16", ruCtx)
        assertEquals("Занятия", bareRange.title)
        assertEquals(LocalTime.of(14, 0), bareRange.startTime)
        assertEquals(LocalTime.of(16, 0), bareRange.endTime)

        val noon = parser.parse("Обед завтра полдень на 45м", ruCtx)
        assertEquals("Обед", noon.title)
        assertEquals(LocalTime.NOON, noon.startTime)
        assertEquals(LocalTime.of(12, 45), noon.endTime)

        val relStart = parser.parse("Созвон через 1,5ч !15мин #учеба", ruCtx)
        assertTrue(relStart.canSave)
        assertEquals("Созвон", relStart.title)
        assertEquals(LocalTime.of(11, 30), relStart.startTime)
        assertEquals("cal-study", relStart.calendarId) // "учеба" matches "Учёба"
        assertEquals(listOf(15), relStart.reminders.map { it.minutesBefore })

        val compoundDur = parser.parse("Уборка завтра в 10 на 2ч30м !1д", ruCtx)
        assertEquals("Уборка", compoundDur.title)
        assertEquals(150, compoundDur.durationMinutes)
        assertEquals(LocalTime.of(12, 30), compoundDur.endTime)
        assertEquals(listOf(1440), compoundDur.reminders.map { it.minutesBefore })

        val gluedReminder = parser.parse("Релиз!2часа завтра 18:00", ruCtx)
        assertEquals("Релиз", gluedReminder.title)
        assertEquals(listOf(120), gluedReminder.reminders.map { it.minutesBefore })
    }

    @Test
    fun `preserves yo in event titles while normalizing keywords`() {
        val yoTitle = parser.parse("Приём у врача завтра 15:00", ruCtx)
        assertEquals("Приём у врача", yoTitle.title)
        assertEquals(LocalDate.of(2026, 12, 3), yoTitle.startDate)
    }

    @Test
    fun `parses Russian recurrence rules, intervals, counts, and until dates`() {
        val dailyUntil = parser.parse("Зарядка ежедневно 08:00 до 31.12", ruCtx)
        assertTrue(dailyUntil.canSave)
        assertEquals("Зарядка", dailyUntil.title)
        assertEquals(RecurrenceFrequency.DAILY, dailyUntil.recurrenceRule?.frequency)
        assertEquals("2026-12-31", dailyUntil.recurrenceRule?.untilDateIso)

        val biweekly = parser.parse("Синк каждые 2 недели вт чт 11:00 6 раз", ruCtx)
        assertTrue(biweekly.canSave)
        assertEquals("Синк", biweekly.title)
        val rule = biweekly.recurrenceRule!!
        assertEquals(RecurrenceFrequency.WEEKLY, rule.frequency)
        assertEquals(2, rule.interval)
        assertEquals(setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY), rule.dayOfWeeks())
        assertEquals(6, rule.count)

        val cyrillicCount = parser.parse("Повтор еженедельно пт х4", ruCtx)
        assertEquals(4, cyrillicCount.recurrenceRule?.count)

        val everyOther = parser.parse("Уборка каждый второй день", ruCtx)
        assertEquals(RecurrenceFrequency.DAILY, everyOther.recurrenceRule?.frequency)
        assertEquals(2, everyOther.recurrenceRule?.interval)

        val weekdays = parser.parse("Стендап по будням 09:30", ruCtx)
        assertEquals("Стендап", weekdays.title)
        assertEquals(
            setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
            weekdays.recurrenceRule?.dayOfWeeks(),
        )

        val weekends = parser.parse("Отдых в выходные", ruCtx)
        assertEquals("Отдых", weekends.title)
        assertEquals(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), weekends.recurrenceRule?.dayOfWeeks())

        val bareWeekdays = parser.parse("Зал пн ср пт 18:00", ruCtx)
        assertEquals("Зал", bareWeekdays.title)
        assertEquals(
            setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
            bareWeekdays.recurrenceRule?.dayOfWeeks(),
        )

        val pluralWeekday = parser.parse("Плавание понедельникам 19:00", ruCtx)
        assertEquals(setOf(DayOfWeek.MONDAY), pluralWeekday.recurrenceRule?.dayOfWeeks())

        val monthly = parser.parse("Аренда ежемесячно 15-го", ruCtx)
        assertEquals("Аренда", monthly.title)
        assertEquals(RecurrenceFrequency.MONTHLY, monthly.recurrenceRule?.frequency)
        assertEquals(LocalDate.of(2026, 12, 15), monthly.startDate)
        val occurrences = RecurrenceEngine.expandEvents(
            listOf(monthly.toCalendarEvent("work")),
            LocalDate.of(2026, 12, 1),
            LocalDate.of(2027, 2, 28),
            berlin,
        ).map { it.startDate }
        assertEquals(listOf(LocalDate.of(2026, 12, 15), LocalDate.of(2027, 1, 15), LocalDate.of(2027, 2, 15)), occurrences)
    }

    @Test
    fun `parses Russian and bilingual inputs regardless of active locale and localizes diagnostics`() {
        val ruUnderEn = parser.parse("Созвон завтра 14:00 #работа", enCtx)
        assertTrue(ruUnderEn.canSave)
        assertEquals("Созвон", ruUnderEn.title)
        assertEquals("cal-work", ruUnderEn.calendarId)

        val mixed = parser.parse("Звонок tmr 14:00 for 30m #работа", ruCtx)
        assertTrue(mixed.canSave)
        assertEquals("Звонок", mixed.title)
        assertEquals(LocalDate.of(2026, 12, 3), mixed.startDate)
        assertEquals(30, mixed.durationMinutes)
        assertEquals("cal-work", mixed.calendarId)

        val missingDate = parser.parse("Встреча", ruCtx)
        assertFalse(missingDate.canSave)
        assertTrue(missingDate.diagnostics.any { it.message.contains("Дата не указана") })

        val midnight = parser.parse("Событие завтра полночь", ruCtx)
        assertFalse(midnight.canSave)
        assertTrue(midnight.diagnostics.any { it.message.contains("полночь") })

        val unknownCal = parser.parse("Встреча завтра #неизвестный", ruCtx)
        assertTrue(unknownCal.diagnostics.any { it.message.contains("Неизвестный календарь") })
    }

    @Test
    fun `russian syntax help examples parse cleanly`() {
        val slotCtx = ruCtx.copy(preselectedDate = LocalDate.of(2026, 12, 5))
        PlaintextEventParser.syntaxHelp(ruLocale).forEach { item ->
            val res = parser.parse(item.example, slotCtx)
            assertTrue("Expected '${item.example}' to be valid: ${res.diagnostics}", res.canSave)
        }
    }

    @Test
    fun `parses spaced Russian durations and reminders`() {
        val relSpaced = parser.parse("Созвон через 30 мин", ruCtx)
        assertTrue(relSpaced.canSave)
        assertEquals("Созвон", relSpaced.title)
        assertEquals(LocalTime.of(10, 30), relSpaced.startTime)

        val relSpacedWithLocation = parser.parse("Созвон через 30 мин@discord", ruCtx)
        assertTrue(relSpacedWithLocation.canSave)
        assertEquals("Созвон", relSpacedWithLocation.title)
        assertEquals("discord", relSpacedWithLocation.location)
        assertEquals(LocalTime.of(10, 30), relSpacedWithLocation.startTime)

        val relSpacedHours = parser.parse("Выход через 1 час 30 минут", ruCtx)
        assertTrue(relSpacedHours.canSave)
        assertEquals("Выход", relSpacedHours.title)
        assertEquals(LocalTime.of(11, 30), relSpacedHours.startTime)

        val durSpaced = parser.parse("Лекция завтра в 10 на 2 часа", ruCtx)
        assertEquals("Лекция", durSpaced.title)
        assertEquals(120, durSpaced.durationMinutes)
        assertEquals(LocalTime.of(12, 0), durSpaced.endTime)

        val durDecimalSpaced = parser.parse("Тренировка завтра 18:00 на 1,5 часа", ruCtx)
        assertEquals("Тренировка", durDecimalSpaced.title)
        assertEquals(90, durDecimalSpaced.durationMinutes)
        assertEquals(LocalTime.of(19, 30), durDecimalSpaced.endTime)

        val durCompoundSpaced = parser.parse("Кино завтра 19:00 на 1 час 30 минут", ruCtx)
        assertEquals("Кино", durCompoundSpaced.title)
        assertEquals(90, durCompoundSpaced.durationMinutes)
        assertEquals(LocalTime.of(20, 30), durCompoundSpaced.endTime)

        val spacedRemStandalone = parser.parse("Встреча завтра 10:00 ! 15 мин", ruCtx)
        assertEquals("Встреча", spacedRemStandalone.title)
        assertEquals(listOf(15), spacedRemStandalone.reminders.map { it.minutesBefore })

        val spacedRemAttached = parser.parse("Встреча! 1 час завтра 14:00", ruCtx)
        assertEquals("Встреча", spacedRemAttached.title)
        assertEquals(listOf(60), spacedRemAttached.reminders.map { it.minutesBefore })

        val spacedRemDays = parser.parse("Поездка завтра ! 2 дня", ruCtx)
        assertEquals("Поездка", spacedRemDays.title)
        assertEquals(listOf(2880), spacedRemDays.reminders.map { it.minutesBefore })
    }

    @Test
    fun `parses Russian preposition time ranges s X do Y and handles ambiguity or errors`() {
        val bare = parser.parse("Встреча завтра с 10 до 12", ruCtx)
        assertTrue(bare.canSave)
        assertEquals("Встреча", bare.title)
        assertEquals(LocalTime.of(10, 0), bare.startTime)
        assertEquals(LocalTime.of(12, 0), bare.endTime)

        val full24 = parser.parse("Семинар завтра с 09:30 до 11:15", ruCtx)
        assertEquals("Семинар", full24.title)
        assertEquals(LocalTime.of(9, 30), full24.startTime)
        assertEquals(LocalTime.of(11, 15), full24.endTime)

        val asymmetric = parser.parse("Работа завтра с 9 до 13@офис", ruCtx)
        assertTrue(asymmetric.canSave)
        assertEquals("Работа", asymmetric.title)
        assertEquals("офис", asymmetric.location)
        assertEquals(LocalTime.of(9, 0), asymmetric.startTime)
        assertEquals(LocalTime.of(13, 0), asymmetric.endTime)

        val recurringRange = parser.parse("Созвон ежедневно с 10 до 12", ruCtx)
        assertTrue(recurringRange.canSave)
        assertEquals("Созвон", recurringRange.title)
        assertEquals(RecurrenceFrequency.DAILY, recurringRange.recurrenceRule?.frequency)
        assertEquals(LocalTime.of(10, 0), recurringRange.startTime)
        assertEquals(LocalTime.of(12, 0), recurringRange.endTime)
        assertNull(recurringRange.recurrenceRule?.untilDateIso)

        val badOrder = parser.parse("Урок завтра с 15 до 12", ruCtx)
        assertFalse(badOrder.canSave)
        assertTrue(badOrder.diagnostics.any { it.severity == DiagnosticSeverity.ERROR })

        val ambig = parser.parse("Урок завтра с 1 до 3", ruCtx.copy(use24HourClock = false))
        assertFalse(ambig.canSave)
        assertTrue(ambig.diagnostics.any { it.severity == DiagnosticSeverity.AMBIGUITY })
    }

    @Test
    fun `parses natural Russian recurrence idioms and monthly day forms`() {
        val poMon = parser.parse("Планёрка по понедельникам 10:00", ruCtx)
        assertEquals("Планёрка", poMon.title)
        assertEquals(setOf(DayOfWeek.MONDAY), poMon.recurrenceRule?.dayOfWeeks())

        val poMulti = parser.parse("Зал по пн и ср 18:30", ruCtx)
        assertEquals("Зал", poMulti.title)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), poMulti.recurrenceRule?.dayOfWeeks())

        val poSingleAbbrev = parser.parse("Отчёт по пт 17:00", ruCtx)
        assertEquals("Отчёт", poSingleAbbrev.title)
        assertEquals(setOf(DayOfWeek.FRIDAY), poSingleAbbrev.recurrenceRule?.dayOfWeeks())

        val everyOtherDay = parser.parse("Приём витаминов через день 08:00", ruCtx)
        assertEquals("Приём витаминов", everyOtherDay.title)
        assertEquals(RecurrenceFrequency.DAILY, everyOtherDay.recurrenceRule?.frequency)
        assertEquals(2, everyOtherDay.recurrenceRule?.interval)

        val everyOtherWeek = parser.parse("Синк через неделю 11:00", ruCtx)
        assertEquals("Синк", everyOtherWeek.title)
        assertEquals(RecurrenceFrequency.WEEKLY, everyOtherWeek.recurrenceRule?.frequency)
        assertEquals(2, everyOtherWeek.recurrenceRule?.interval)

        val everyOtherMonth = parser.parse("Проверка через месяц", ruCtx)
        assertEquals(RecurrenceFrequency.MONTHLY, everyOtherMonth.recurrenceRule?.frequency)
        assertEquals(2, everyOtherMonth.recurrenceRule?.interval)

        val everyOtherYear = parser.parse("Медосмотр через год", ruCtx)
        assertEquals(RecurrenceFrequency.YEARLY, everyOtherYear.recurrenceRule?.frequency)
        assertEquals(2, everyOtherYear.recurrenceRule?.interval)

        val razVNedeliu = parser.parse("Уборка раз в неделю", ruCtx)
        assertEquals("Уборка", razVNedeliu.title)
        assertEquals(RecurrenceFrequency.WEEKLY, razVNedeliu.recurrenceRule?.frequency)
        assertEquals(1, razVNedeliu.recurrenceRule?.interval)

        val razV2Nedeli = parser.parse("Отпуск раз в 2 недели 5 раз", ruCtx)
        assertEquals("Отпуск", razV2Nedeli.title)
        assertEquals(RecurrenceFrequency.WEEKLY, razV2Nedeli.recurrenceRule?.frequency)
        assertEquals(2, razV2Nedeli.recurrenceRule?.interval)
        assertEquals(5, razV2Nedeli.recurrenceRule?.count)

        val razV3Mes = parser.parse("Стрижка раз в 3 месяца", ruCtx)
        assertEquals(RecurrenceFrequency.MONTHLY, razV3Mes.recurrenceRule?.frequency)
        assertEquals(3, razV3Mes.recurrenceRule?.interval)

        val singleChislo = parser.parse("Оплата 15 числа", ruCtx)
        assertEquals("Оплата", singleChislo.title)
        assertNull(singleChislo.recurrenceRule)
        assertEquals(LocalDate.of(2026, 12, 15), singleChislo.startDate)

        val kazhdoe15e = parser.parse("Оплата каждое 15-е", ruCtx)
        assertEquals("Оплата", kazhdoe15e.title)
        assertEquals(RecurrenceFrequency.MONTHLY, kazhdoe15e.recurrenceRule?.frequency)
        assertEquals(LocalDate.of(2026, 12, 15), kazhdoe15e.startDate)

        val chisloKazhdogoMes = parser.parse("Зарплата 10 числа каждого месяца", ruCtx)
        assertEquals("Зарплата", chisloKazhdogoMes.title)
        assertEquals(RecurrenceFrequency.MONTHLY, chisloKazhdogoMes.recurrenceRule?.frequency)
        assertEquals(LocalDate.of(2026, 12, 10), chisloKazhdogoMes.startDate)

        val monthlyChisla = parser.parse("Аренда ежемесячно 20 числа", ruCtx)
        assertEquals("Аренда", monthlyChisla.title)
        assertEquals(RecurrenceFrequency.MONTHLY, monthlyChisla.recurrenceRule?.frequency)
        assertEquals(LocalDate.of(2026, 12, 20), monthlyChisla.startDate)
    }

    @Test
    fun `keeps ordinary Russian title words out of metadata parsing`() {
        val tickets = parser.parse("Билеты на поезд завтра", ruCtx)
        assertEquals("Билеты на поезд", tickets.title)
        assertEquals(LocalDate.of(2026, 12, 3), tickets.startDate)
        assertTrue(tickets.allDay)

        val withFriend = parser.parse("Встреча с Аней в офисе завтра 14:00", ruCtx)
        assertEquals("Встреча с Аней в офисе", withFriend.title)
        assertEquals(LocalTime.of(14, 0), withFriend.startTime)

        val beforeLunch = parser.parse("Отчет до обеда завтра", ruCtx)
        assertEquals("Отчет до обеда", beforeLunch.title)

        val cityTrip = parser.parse("Поездка по городу сегодня 16:00", ruCtx)
        assertEquals("Поездка по городу", cityTrip.title)

        val onceInLife = parser.parse("Поездка раз в жизни завтра", ruCtx)
        assertEquals("Поездка раз в жизни", onceInLife.title)
        assertNull(onceInLife.recurrenceRule)

        val rentAmount = parser.parse("Оплата аренды ежемесячно 50000", ruCtx)
        assertEquals("Оплата аренды 50000", rentAmount.title)
        assertEquals(RecurrenceFrequency.MONTHLY, rentAmount.recurrenceRule?.frequency)
        assertEquals(LocalDate.of(2026, 12, 2), rentAmount.startDate)

        val shoutWord = parser.parse("Созвон! завтра 10:00", ruCtx)
        assertEquals("Созвон!", shoutWord.title)
        assertTrue(shoutWord.reminders.isEmpty())

        val uraDays = parser.parse("Ура! 2 дня в горах", ruCtx.copy(preselectedDate = LocalDate.of(2026, 12, 8)))
        assertEquals("Ура! 2 дня в горах", uraDays.title)
        assertTrue(uraDays.reminders.isEmpty())

        val rangeMoney = parser.parse("Покупка с 100 до 200 завтра", ruCtx)
        assertEquals("Покупка с 100 до 200", rangeMoney.title)
        assertTrue(rangeMoney.allDay)

        val coffee = parser.parse("Чёрный кофе завтра 09:00", ruCtx)
        assertEquals("Чёрный кофе", coffee.title)
    }

    @Test
    fun `parses Russian date ranges, recurrence bounds, timed spans, and multi-date lists`() {
        val dailyRange = parser.parse("Встреча ежедневно в 17 21.12-24.12", ruCtx)
        assertTrue(dailyRange.canSave)
        assertEquals("Встреча", dailyRange.title)
        assertEquals(LocalDate.of(2026, 12, 21), dailyRange.startDate)
        assertEquals(LocalTime.of(17, 0), dailyRange.startTime)
        assertEquals(RecurrenceFrequency.DAILY, dailyRange.recurrenceRule?.frequency)
        assertEquals("2026-12-24", dailyRange.recurrenceRule?.untilDateIso)

        val sPo = parser.parse("Отпуск с 21.12 по 24.12", ruCtx)
        assertTrue(sPo.canSave)
        assertEquals("Отпуск", sPo.title)
        assertTrue(sPo.allDay)
        assertEquals(LocalDate.of(2026, 12, 21), sPo.startDate)
        assertEquals(LocalDate.of(2026, 12, 24), sPo.endDateInclusive)

        val weekdaySpan = parser.parse("Отпуск с пн по пт", ruCtx)
        assertTrue(weekdaySpan.canSave)
        assertEquals("Отпуск", weekdaySpan.title)
        assertTrue(weekdaySpan.allDay)
        assertNull(weekdaySpan.recurrenceRule)
        assertEquals(LocalDate.of(2026, 12, 7), weekdaySpan.startDate)
        assertEquals(LocalDate.of(2026, 12, 11), weekdaySpan.endDateInclusive)

        val workWeekdays = parser.parse("Работа 09:00-17:00 пн-пт", ruCtx)
        assertTrue(workWeekdays.canSave)
        assertEquals("Работа", workWeekdays.title)
        assertEquals(RecurrenceFrequency.DAILY, workWeekdays.recurrenceRule?.frequency)
        assertEquals("2026-12-11", workWeekdays.recurrenceRule?.untilDateIso)

        val monthRange = parser.parse("Поездка 21-24 декабря", ruCtx)
        assertTrue(monthRange.canSave)
        assertEquals("Поездка", monthRange.title)
        assertEquals(LocalDate.of(2026, 12, 21), monthRange.startDate)
        assertEquals(LocalDate.of(2026, 12, 24), monthRange.endDateInclusive)

        val train = parser.parse("Поезд с 21.12 22:30 до 22.12 07:15", ruCtx)
        assertTrue(train.canSave)
        assertEquals("Поезд", train.title)
        assertNull(train.recurrenceRule)
        assertEquals(LocalDate.of(2026, 12, 21), train.startDate)
        assertEquals(LocalDate.of(2026, 12, 22), train.endDateInclusive)
        assertEquals(LocalTime.of(22, 30), train.startTime)
        assertEquals(LocalTime.of(7, 15), train.endTime)

        val batch = parser.parse("Урок 21.12, 23.12 и 25.12 в 17", ruCtx)
        assertTrue(batch.canSave)
        assertEquals("Урок", batch.title)
        assertEquals(
            listOf(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 23), LocalDate.of(2026, 12, 25)),
            batch.allDates,
        )
    }
}

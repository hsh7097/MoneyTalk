package com.sanha.moneytalk.feature.home.ui

import com.sanha.moneytalk.core.util.DateUtils
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeComparisonPeriodTest {
    @Test fun newYearUsesTheSameOrdinalDayInThePreviousPeriod() {
        val start = LocalDate.of(2026, 12, 19)
        val end = LocalDate.of(2027, 1, 18)
        val index = HomeComparisonPeriod.dayIndex(start, end, LocalDate.of(2027, 1, 1))
        assertEquals(14, index)
        assertEquals(LocalDate.of(2026, 12, 2), start.minusMonths(1).plusDays(index - 1L))
        assertEquals(1, HomeComparisonPeriod.dayIndex(start, end, start))
        assertEquals(31, HomeComparisonPeriod.dayIndex(start, end, end))
        assertEquals(-1, HomeComparisonPeriod.dayIndex(start, end, end.plusDays(1)))
        assertEquals(-1, HomeComparisonPeriod.dayIndex(start, end, start.minusDays(1)))
    }

    @Test fun consecutivePeriodsIncludeEveryDayExactlyOnceEvenInFebruary() {
        for (year in 2024..2027) for (month in 1..12) for (day in listOf(1, 19, 28, 29, 30, 31)) {
            val next = LocalDate.of(year, month, 1).plusMonths(1)
            val end = DateUtils.getCustomMonthPeriod(year, month, day).second
            assertEquals(end + 1L, DateUtils.getCustomMonthPeriod(next.year, next.monthValue, day).first)
        }
    }
}

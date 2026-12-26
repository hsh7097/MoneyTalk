package com.sanha.moneytalk.feature.home.ui

import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal object HomeComparisonPeriod {
    fun days(start: LocalDate, end: LocalDate): Int = ChronoUnit.DAYS.between(start, end).toInt() + 1

    /** 누적 배열의 0은 시작 잔액이며 첫날은 1이다. */
    fun dayIndex(start: LocalDate, end: LocalDate, today: LocalDate): Int =
        if (today in start..end) days(start, today) else -1
}

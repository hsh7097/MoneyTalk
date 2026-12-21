package com.sanha.moneytalk.feature.chat.analysis

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors
import com.sanha.moneytalk.core.util.DateUtils
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** 기간 색은 증감 부호와 독립적이다. 색상 외에도 원과 사각형, 실제 날짜로 구분한다. */
internal enum class AnalysisPeriod(val label: Int) {
    PREVIOUS(R.string.analysis_previous),
    CURRENT(R.string.analysis_current);

    @Composable
    fun ink(onForest: Boolean = false): Color = when (this) {
        PREVIOUS -> if (onForest || FriendlyMoneyColors.isDark) Color(0xFFE0CBFF) else Color(0xFF6341A3)
        CURRENT -> if (onForest || FriendlyMoneyColors.isDark) Color(0xFF96F0F5) else Color(0xFF006475)
    }

    @Composable
    fun background(): Color = when (this) {
        PREVIOUS -> if (FriendlyMoneyColors.isDark) Color(0xFF34294A) else Color(0xFFF4EFFF)
        CURRENT -> if (FriendlyMoneyColors.isDark) Color(0xFF103A41) else Color(0xFFE5F7F8)
    }
}

@Composable
internal fun PeriodLabel(period: AnalysisPeriod, text: String, onForest: Boolean = false) {
    val color = period.ink(onForest)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val shape = if (period == AnalysisPeriod.PREVIOUS) Modifier.border(2.dp, color, CircleShape)
            else Modifier.background(color, RoundedCornerShape(2.dp))
        Box(Modifier.size(8.dp).then(shape))
        Text(text, color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
    }
}

internal fun localDay(time: Long) = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()

internal fun LongRange.calendarDays() = localDay(last).toEpochDay() - localDay(first).toEpochDay() + 1

internal fun comparisonRanges(
    period: YearMonth,
    startDay: Int,
    today: LocalDate
): Pair<LongRange, LongRange> {
    val previous = period.minusMonths(1)
    val (start, end) = DateUtils.getCustomMonthPeriod(period.year, period.monthValue, startDay)
    val (before, beforeEnd) = DateUtils.getCustomMonthPeriod(previous.year, previous.monthValue, startDay)
    val zone = ZoneId.systemDefault()
    val tomorrow = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val current = start..minOf(end, tomorrow - 1)
    val cutoff = localDay(before).plusDays(current.calendarDays()).atStartOfDay(zone).toInstant().toEpochMilli()
    // 29~31일이 없는 달에는 말일로 보정한 시작일이 전월의 끝과 겹칠 수 있다.
    return current to (before..minOf(beforeEnd, start - 1, cutoff - 1))
}

@Composable
internal fun shortPeriod(range: LongRange): String {
    val first = localDay(range.first)
    val last = localDay(range.last)
    val start = stringResource(R.string.analysis_month_day, first.monthValue, first.dayOfMonth)
    if (first == last) return start
    val end = if (first.monthValue == last.monthValue) stringResource(R.string.analysis_day, last.dayOfMonth)
        else stringResource(R.string.analysis_month_day, last.monthValue, last.dayOfMonth)
    return stringResource(R.string.analysis_short_period, start, end)
}

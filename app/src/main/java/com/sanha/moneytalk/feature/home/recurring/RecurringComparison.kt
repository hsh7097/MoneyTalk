package com.sanha.moneytalk.feature.home.recurring

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors
import com.sanha.moneytalk.feature.chat.analysis.AnalysisPeriod
import com.sanha.moneytalk.feature.chat.analysis.PeriodLabel
import kotlin.math.abs

/** 소비 분석과 같은 색·도형을 사용하고 두 막대에 동일한 금액 축을 적용한다. */
@Composable
internal fun RecurringComparison(
    comparison: RecurringPaidComparison,
    canCompare: Boolean,
    hasUnconfirmed: Boolean
) {
    if (!canCompare) {
        Text(
            stringResource(R.string.home_fixed_compare_unavailable),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    val maximum = maxOf(comparison.previous.amount, comparison.current.amount)
    if (maximum == 0L) return
    Column(
        Modifier.fillMaxWidth().background(FriendlyMoneyColors.cardBackground, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            stringResource(R.string.home_fixed_compare), style = MaterialTheme.typography.titleSmall,
            color = FriendlyMoneyColors.textPrimary, fontWeight = FontWeight.Bold
        )
        PaidBar(AnalysisPeriod.PREVIOUS, comparison.previous, maximum)
        PaidBar(AnalysisPeriod.CURRENT, comparison.current, maximum)
        val difference = recurringAmount(abs(comparison.change))
        Text(
            when {
                hasUnconfirmed -> stringResource(R.string.home_fixed_compare_unconfirmed)
                comparison.change < 0 -> stringResource(R.string.home_fixed_compare_less, difference)
                comparison.change > 0 -> stringResource(R.string.home_fixed_compare_more, difference)
                else -> stringResource(R.string.home_fixed_compare_same)
            },
            style = MaterialTheme.typography.bodyMedium, color = FriendlyMoneyColors.textPrimary,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun PaidBar(period: AnalysisPeriod, window: PaidWindow, maximum: Long) {
    val label = stringResource(
        R.string.home_fixed_compare_range, stringResource(period.label),
        window.start.monthValue, window.start.dayOfMonth, window.endInclusive.monthValue, window.endInclusive.dayOfMonth
    )
    val amount = recurringAmount(window.amount)
    val color = period.ink()
    val style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 288.dp || LocalDensity.current.fontScale > 1.15f || amount.length > 12) {
                Column {
                    PeriodLabel(period, label)
                    Text(amount, style = style, color = color)
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(end = 8.dp)) { PeriodLabel(period, label) }
                    Text(amount, style = style, color = color)
                }
            }
        }
        val shape = RoundedCornerShape(4.dp)
        Box(Modifier.fillMaxWidth().height(8.dp).background(period.background(), shape)) {
            Box(Modifier.fillMaxWidth(window.amount.toFloat() / maximum).height(8.dp).background(color, shape))
        }
    }
}

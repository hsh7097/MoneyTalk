package com.sanha.moneytalk.feature.chat.analysis

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors
import com.sanha.moneytalk.core.ui.component.FittedText
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AnalysisSummary(
    data: SpendingAnalysis,
    state: AnalysisState,
    compare: Boolean,
    onIncludeRefunds: (Boolean) -> Unit,
    onCurrentEntries: () -> Unit
) {
    val basis = stringResource(if (data.includeRefunds) R.string.home_net_spending else R.string.analysis_payment_total)
    Surface(
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
        color = FriendlyMoneyColors.Forest, contentColor = Color.White
    ) {
        Column(
            Modifier.padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    Modifier.heightIn(min = 48.dp).padding(end = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    PeriodLabel(AnalysisPeriod.CURRENT, shortPeriod(state.current), onForest = true)
                }
                Row(
                    Modifier.testTag("analysis-refunds").toggleable(
                        value = data.includeRefunds,
                        role = Role.Checkbox,
                        onValueChange = onIncludeRefunds
                    ).heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Checkbox(
                        checked = data.includeRefunds, onCheckedChange = null,
                        colors = CheckboxDefaults.colors(
                            checkedColor = FriendlyMoneyColors.Lime, uncheckedColor = Color.White,
                            checkmarkColor = FriendlyMoneyColors.Forest
                        )
                    )
                    Text(stringResource(R.string.analysis_include_refunds), style = MaterialTheme.typography.labelLarge)
                }
            }
            val open = if (!compare && data.current.isNotEmpty()) {
                Modifier.clickable(onClickLabel = stringResource(R.string.analysis_evidence), onClick = onCurrentEntries)
            } else Modifier
            Column(open) {
                Text(basis, style = MaterialTheme.typography.titleSmall)
                FittedText(
                    text = won(data.total),
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold, color = Color.White),
                    align = TextAlign.Start
                )
            }
            if (data.includeRefunds && (data.gross != data.total || (compare && data.refundEffect))) {
                Text(
                    stringResource(R.string.analysis_refund_paid, won(data.gross), won(data.gross - data.total)),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (compare) {
                Text(comparisonMessage(data, state), color = FriendlyMoneyColors.Lime, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PeriodLabel(AnalysisPeriod.PREVIOUS, shortPeriod(state.previous), onForest = true)
                    Text(
                        stringResource(R.string.analysis_previous_amount, basis, won(data.previousTotal)),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                Text(stringResource(R.string.analysis_missing), style = MaterialTheme.typography.bodyMedium)
            }
            if (!data.includeRefunds) {
                Text(
                    stringResource(if (compare) R.string.analysis_payments_only else R.string.analysis_paid_only),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (data.current.isEmpty() && !compare) {
                Text(stringResource(R.string.analysis_empty), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun comparisonMessage(data: SpendingAnalysis, state: AnalysisState): String {
    val format = when {
        data.delta == 0L -> if (data.includeRefunds) R.string.analysis_same_spend else R.string.analysis_same_paid
        data.refundOnlyChange -> if (data.delta < 0) R.string.analysis_refund_down else R.string.analysis_refund_up
        data.refundEffect -> if (data.delta < 0) R.string.analysis_net_down else R.string.analysis_net_up
        data.delta < 0 -> R.string.analysis_decrease
        else -> R.string.analysis_increase
    }
    val sameDays = state.current.calendarDays() == state.previous.calendarDays()
    if (sameDays && data.delta == 0L) return stringResource(format)
    val relativeTo = if (sameDays) stringResource(R.string.analysis_compare)
        else stringResource(R.string.analysis_compare_dates, shortPeriod(state.previous))
    val change = if (data.delta == 0L) stringResource(R.string.analysis_unchanged)
        else stringResource(format, won(abs(data.delta)))
    return stringResource(R.string.analysis_compare_result, relativeTo, change)
}

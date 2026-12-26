package com.sanha.moneytalk.feature.chat.analysis

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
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
    onCurrentEntries: () -> Unit
) {
    val basis = stringResource(R.string.home_expense)
    Surface(
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
        color = FriendlyMoneyColors.Forest, contentColor = Color.White
    ) {
        Column(
            Modifier.padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            PeriodLabel(AnalysisPeriod.CURRENT, shortPeriod(state.current), onForest = true)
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
            if (data.current.isEmpty() && !compare) {
                Text(stringResource(R.string.analysis_empty), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun comparisonMessage(data: SpendingAnalysis, state: AnalysisState): String {
    val format = when {
        data.delta == 0L -> R.string.analysis_same_spend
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

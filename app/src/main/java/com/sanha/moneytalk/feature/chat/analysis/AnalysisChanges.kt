package com.sanha.moneytalk.feature.chat.analysis

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors
import kotlin.math.abs

private const val PREVIEW_SIZE = 3

@Composable
internal fun AnalysisChanges(
    state: AnalysisState,
    data: SpendingAnalysis,
    onEntry: (SpendingEntry) -> Unit,
    onCategory: (String) -> Unit
) {
    val changes = data.changes
    val first = changes.firstOrNull()?.category
    var selection by remember(state.current) { mutableStateOf(first) }
    val selected = selection?.let { name -> name.takeIf { changes.any { it.category == name } } ?: first }
    var expanded by remember(state.current) { mutableStateOf(false) }
    // 비교 기준을 바꿔 순위가 내려가도 보고 있던 카테고리는 계속 보여준다.
    val showAll = expanded || changes.drop(PREVIEW_SIZE).any { it.category == selected }
    AnalysisCard {
        val heading = when {
            data.refundOnlyChange -> R.string.analysis_gross_same
            !data.includeRefunds && changes.isNotEmpty() && changes.all { it.change == 0L } ->
                R.string.analysis_all_payments_title
            else -> R.string.analysis_changes
        }
        Text(stringResource(heading), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        if (changes.isEmpty()) AnalysisNote(stringResource(R.string.analysis_no_changes))
        val visible = if (showAll) changes else changes.take(PREVIEW_SIZE)
        visible.forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider()
            val open = selected == row.category
            CategoryDifference(row, open) { selection = row.category.takeUnless { open } }
            if (open) {
                PeriodComparison(state, row, onEntry)
                if (maxOf(row.currentRows.size, row.previousRows.size) > PREVIEW_SIZE) {
                    TextButton(onClick = { onCategory(row.category) }) {
                        Text(stringResource(R.string.analysis_period_detail, row.category))
                    }
                }
            }
        }
        if (changes.size > PREVIEW_SIZE) {
            TextButton(onClick = {
                if (showAll && changes.take(PREVIEW_SIZE).none { it.category == selected }) selection = null
                expanded = !showAll
            }) {
                Text(
                    if (showAll) stringResource(R.string.analysis_fewer_changes)
                    else stringResource(R.string.analysis_more_changes, changes.size)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryDifference(row: CategoryChange, open: Boolean, onToggle: () -> Unit) {
    val dark = FriendlyMoneyColors.isDark
    val tone = when {
        row.change > 0L -> if (dark) Color(0xFFFFAB94) else Color(0xFFAD442F)
        row.change < 0L -> if (dark) Color(0xFF86E3BD) else Color(0xFF076B57)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val action = stringResource(if (open) R.string.analysis_collapse else R.string.analysis_expand)
    Column(
        Modifier.fillMaxWidth().testTag("category-difference-${row.category}")
            .clickable(onClickLabel = action, onClick = onToggle)
            .heightIn(min = 48.dp).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)
    ) {
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(row.category, Modifier.padding(end = 8.dp), fontWeight = FontWeight.Bold)
            val amount = when {
                row.change == 0L -> stringResource(R.string.analysis_unchanged)
                row.change < 0L -> stringResource(R.string.analysis_difference_down, won(abs(row.change)))
                else -> stringResource(R.string.analysis_difference_up, won(row.change))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(amount, Modifier.weight(1f, fill = false), color = tone, fontWeight = FontWeight.Bold)
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
        }
        if (!open) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PeriodLabel(AnalysisPeriod.PREVIOUS, stringResource(R.string.analysis_previous_amount,
                    stringResource(R.string.analysis_previous), won(row.previous)))
                PeriodLabel(AnalysisPeriod.CURRENT, stringResource(R.string.analysis_previous_amount,
                    stringResource(R.string.analysis_current), won(row.total)))
            }
        }
    }
}

@Composable
private fun PeriodComparison(
    state: AnalysisState,
    row: CategoryChange,
    onEntry: (SpendingEntry) -> Unit
) {
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val before = AnalysisPeriod.PREVIOUS
        val after = AnalysisPeriod.CURRENT
        if (maxWidth >= (292 * scale).dp) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val pane = Modifier.weight(1f).fillMaxHeight()
                PeriodPane(before, state.previous, row.previous, row.previousRows, pane, onEntry)
                PeriodPane(after, state.current, row.total, row.currentRows, pane, onEntry)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PeriodPane(before, state.previous, row.previous, row.previousRows, Modifier.fillMaxWidth(), onEntry)
                PeriodPane(after, state.current, row.total, row.currentRows, Modifier.fillMaxWidth(), onEntry)
            }
        }
    }
}

@Composable
private fun PeriodPane(
    period: AnalysisPeriod,
    range: LongRange,
    total: Long,
    rows: List<SpendingEntry>,
    modifier: Modifier,
    onEntry: (SpendingEntry) -> Unit
) {
    val ink = period.ink()
    Column(
        modifier.testTag("analysis-period-${period.name}").background(period.background(), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        PeriodLabel(period, stringResource(period.label))
        Text(shortPeriod(range), color = ink, style = MaterialTheme.typography.bodySmall)
        Text(won(total), color = ink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        HorizontalDivider(color = ink.copy(alpha = 0.2f))
        if (rows.isEmpty()) Text(stringResource(R.string.analysis_no_entries), color = ink)
        rows.take(PREVIEW_SIZE).forEach { entry ->
            Column(
                Modifier.fillMaxWidth().clickable { onEntry(entry) }.heightIn(min = 48.dp),
                verticalArrangement = Arrangement.Center
            ) {
                val day = localDay(entry.date)
                val merchant = if (entry.refund == null) entry.payment.storeName
                    else stringResource(R.string.analysis_refund, entry.payment.storeName)
                Text(
                    stringResource(R.string.analysis_entry, day.monthValue, day.dayOfMonth, merchant),
                    color = ink, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Text(won(entry.amount), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

package com.sanha.moneytalk.feature.chat.analysis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.feature.review.ReviewEntry
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditActivity

internal sealed interface EvidenceSelection {
    data object All : EvidenceSelection
    data object Unclassified : EvidenceSelection
    data object Duplicates : EvidenceSelection
    data class Category(val name: String) : EvidenceSelection
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnalysisEvidence(
    selection: EvidenceSelection,
    state: AnalysisState,
    data: SpendingAnalysis,
    compare: Boolean,
    onRefund: (IncomeEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val title = when (selection) {
        EvidenceSelection.All -> stringResource(R.string.analysis_evidence)
        EvidenceSelection.Duplicates -> stringResource(R.string.analysis_duplicates)
        EvidenceSelection.Unclassified -> stringResource(R.string.analysis_unclassified)
        is EvidenceSelection.Category -> selection.name
    }
    val open: (SpendingEntry) -> Unit = { entry ->
        if (entry.refund != null) onRefund(entry.refund)
        else TransactionEditActivity.open(context, expenseId = entry.payment.id)
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (selection) {
                EvidenceSelection.Unclassified -> entries(state.current, data.unclassified, open)
                EvidenceSelection.Duplicates -> {
                    item { AnalysisNote(stringResource(R.string.analysis_duplicate_note)) }
                    data.duplicates.forEach { group ->
                        item { Text(group.first().payment.storeName, fontWeight = FontWeight.Bold) }
                        items(group) { entry -> EvidenceRow(entry) { open(entry) } }
                    }
                }
                else -> {
                    fun matches(row: SpendingEntry) = selection !is EvidenceSelection.Category ||
                        row.payment.category == selection.name
                    entries(state.current, data.current.filter(::matches), open)
                    if (compare) {
                        entries(state.previous, data.previous.filter(::matches), open, AnalysisPeriod.PREVIOUS)
                    }
                }
            }
        }
    }
}

private fun LazyListScope.entries(
    range: LongRange,
    rows: List<SpendingEntry>,
    open: (SpendingEntry) -> Unit,
    period: AnalysisPeriod = AnalysisPeriod.CURRENT
) {
    item {
        PeriodLabel(period, stringResource(R.string.analysis_previous_amount, stringResource(period.label), periodText(range)))
        Text(
            won(rows.sumOf { it.amount }), color = period.ink(), fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleLarge
        )
    }
    if (rows.isEmpty()) item { AnalysisNote(stringResource(R.string.analysis_no_entries)) }
    items(rows) { entry -> EvidenceRow(entry) { open(entry) } }
}

@Composable
private fun EvidenceRow(entry: SpendingEntry, onClick: () -> Unit) {
    val payment = entry.payment
    ReviewEntry(
        title = if (entry.refund != null) stringResource(R.string.analysis_refund, payment.storeName)
            else payment.storeName,
        time = entry.date,
        amount = entry.refund?.amount ?: payment.spendingAmount,
        detail = listOf(payment.category, payment.cardName).filter { it.isNotBlank() }.joinToString(" · "),
        action = if (entry.refund != null) stringResource(R.string.history_refund_link)
            else stringResource(R.string.review_edit),
        onClick = onClick
    )
}

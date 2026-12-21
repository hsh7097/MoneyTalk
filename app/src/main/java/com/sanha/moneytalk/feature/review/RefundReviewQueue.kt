package com.sanha.moneytalk.feature.review

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.refund.RefundLedger
import com.sanha.moneytalk.core.refund.RefundRecord
import com.sanha.moneytalk.core.util.DateUtils

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RefundQueueTabs(ledger: RefundLedger, dismissed: Boolean, onTab: (Boolean) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = !dismissed,
            onClick = { onTab(false) },
            label = { Text(stringResource(R.string.review_queue_pending, ledger.reviewCount)) }
        )
        FilterChip(
            selected = dismissed,
            onClick = { onTab(true) },
            label = { Text(stringResource(R.string.review_queue_hidden, ledger.dismissedCount)) }
        )
    }
    if (dismissed && ledger.dismissedCount == 0) ReviewHint(stringResource(R.string.review_hidden_none))
    if (!dismissed && ledger.reviewCount == 0) ReviewHint(stringResource(R.string.review_todo_none))
}

@Composable
internal fun RefundQueueRow(
    record: RefundRecord,
    onSelect: (RefundRecord) -> Unit,
    onChange: (RefundRecord) -> Unit
) {
    val row = record.refund
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f).clickable { onSelect(record) }.padding(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(row.refundTitle(), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.review_money, row.amount), fontWeight = FontWeight.Bold)
            ReviewHint(DateUtils.formatDateTime(row.dateTime))
        }
        if (record.canDismiss || record.isDismissed) {
            RefundQueueAction(record) { onChange(record) }
        } else {
            TextButton(onClick = { onSelect(record) }) { Text(stringResource(R.string.review_select)) }
        }
    }
}

@Composable
internal fun RefundQueueAction(record: RefundRecord, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.testTag("refund-review-${record.refund.id}")) {
        Text(stringResource(if (record.isDismissed) R.string.review_show_again else R.string.review_hide))
    }
}

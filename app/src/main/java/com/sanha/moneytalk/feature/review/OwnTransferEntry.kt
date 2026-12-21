package com.sanha.moneytalk.feature.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.sms.SmsFilter
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors
import com.sanha.moneytalk.core.transfer.OwnTransferMatcher
import com.sanha.moneytalk.core.transfer.OwnTransferPair
import com.sanha.moneytalk.core.transfer.TransferAction
import com.sanha.moneytalk.core.transfer.TransferReview
import com.sanha.moneytalk.core.util.DateUtils
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val noticeTimeFormat = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.KOREA)

internal fun LazyListScope.transferEntries(
    review: TransferReview,
    showCandidates: Boolean,
    showLinked: Boolean,
    showDismissed: Boolean,
    toggleCandidates: () -> Unit,
    toggleLinked: () -> Unit,
    toggleDismissed: () -> Unit,
    onTransfer: (OwnTransferPair, TransferAction) -> Unit
) {
    if (review.candidates.isNotEmpty()) {
        val multiple = review.candidates.size > 1
        val expanded = !multiple || showCandidates
        item {
            val title = stringResource(R.string.transfer_candidates, review.pendingCount)
            if (multiple) TransferToggle(title, expanded, toggleCandidates) else ReviewHeader(title)
            if (expanded) ReviewHint(stringResource(R.string.transfer_review_hint))
        }
        if (expanded) {
            items(review.candidates, key = { "pair-${it.withdrawal.id}-${it.deposit.id}" }) {
                OwnTransferEntry(it, TransferAction.LINK, onTransfer)
            }
        }
    }
    if (review.linked.isNotEmpty()) {
        item {
            TransferToggle(stringResource(R.string.transfer_grouped, review.linked.size), showLinked, toggleLinked)
        }
        if (showLinked) items(review.linked, key = { "linked-${it.withdrawal.id}" }) {
            OwnTransferEntry(it, TransferAction.UNLINK, onTransfer)
        }
    }
    if (review.dismissed.isNotEmpty()) {
        item {
            TransferToggle(stringResource(R.string.transfer_dismissed), showDismissed, toggleDismissed)
        }
        if (showDismissed) items(review.dismissed, key = { "hidden-${it.withdrawal.id}-${it.deposit.id}" }) {
            OwnTransferEntry(it, TransferAction.SHOW_AGAIN, onTransfer)
        }
    }
}

@Composable
private fun TransferToggle(title: String, expanded: Boolean, onToggle: () -> Unit) {
    OutlinedButton(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
        Text(title, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Text(stringResource(if (expanded) R.string.transfer_fold else R.string.transfer_expand))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OwnTransferEntry(
    pair: OwnTransferPair,
    action: TransferAction,
    onTransfer: (OwnTransferPair, TransferAction) -> Unit
) {
    var confirm by remember(pair) { mutableStateOf(false) }
    var showSms by remember(pair) { mutableStateOf(false) }
    val choosing = action == TransferAction.LINK
    Surface(
        color = FriendlyMoneyColors.controlSurface,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().testTag("transfer-${pair.withdrawal.id}-${pair.deposit.id}")
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (choosing) {
                val reason = if (pair.gapMillis <= OwnTransferMatcher.PRIORITY_MS) {
                    stringResource(R.string.transfer_priority)
                } else {
                    stringResource(R.string.transfer_delayed, (pair.gapMillis + 999) / 1000)
                }
                Text(reason, color = FriendlyMoneyColors.action, style = MaterialTheme.typography.labelLarge)
            }
            TransferSummary(pair)
            if (pair.ambiguous) ReviewHint(stringResource(R.string.transfer_ambiguous))
            if (pair.linked) ReviewHint(stringResource(R.string.transfer_review_status))
            TextButton(onClick = { showSms = !showSms }) {
                Text(stringResource(if (showSms) R.string.transfer_hide_sms else R.string.transfer_read_sms))
            }
            if (showSms) {
                Text(pair.withdrawal.originalSms, style = MaterialTheme.typography.bodyMedium)
                Text(pair.deposit.originalSms.orEmpty(), style = MaterialTheme.typography.bodyMedium)
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                if (choosing) {
                    TextButton(onClick = { onTransfer(pair, TransferAction.DISMISS) }) {
                        Text(stringResource(R.string.transfer_no))
                    }
                    Button(onClick = { if (pair.ambiguous) confirm = true else onTransfer(pair, action) }) {
                        Text(stringResource(if (pair.ambiguous) R.string.transfer_select else R.string.transfer_link))
                    }
                } else {
                    OutlinedButton(onClick = { onTransfer(pair, action) }) {
                        Text(stringResource(if (pair.linked) R.string.transfer_unlink else R.string.transfer_restore))
                    }
                }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.transfer_confirm)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { TransferSummary(pair) } },
            confirmButton = {
                Button(onClick = { confirm = false; onTransfer(pair, TransferAction.LINK) }) {
                    Text(stringResource(R.string.transfer_link))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

@Composable
private fun TransferSummary(pair: OwnTransferPair) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.review_money, pair.withdrawal.amount),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        TransferSide(
            stringResource(R.string.transfer_direction_withdrawal), pair.withdrawal.senderAddress,
            pair.withdrawal.cardName, pair.withdrawal.storeName, pair.withdrawal.dateTime,
            pair.withdrawalSmsTime.takeIf { pair.ambiguous }
        )
        TransferSide(
            stringResource(R.string.transfer_direction_deposit), pair.deposit.senderAddress,
            pair.deposit.senderAddress, pair.deposit.source, pair.deposit.dateTime,
            pair.depositSmsTime.takeIf { pair.ambiguous }
        )
    }
}

@Composable
private fun TransferSide(
    direction: String, sender: String, fallback: String, name: String, time: Long, smsTime: Long?
) {
    val label = when (SmsFilter.bankSender(sender)) {
        "15993333" -> stringResource(R.string.history_search_kakao)
        in SmsFilter.kbBankSenders -> stringResource(R.string.history_search_kb_bank)
        else -> fallback.ifBlank { sender }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(direction, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.SemiBold)
            val date = DateUtils.formatDateTime(time)
            ReviewHint(if (name.isBlank()) date else stringResource(R.string.transfer_details, name, date))
            if (smsTime != null) {
                val received = Instant.ofEpochMilli(smsTime).atZone(ZoneId.systemDefault())
                ReviewHint(stringResource(R.string.transfer_notice_time, noticeTimeFormat.format(received)))
            }
        }
    }
}

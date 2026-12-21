package com.sanha.moneytalk.feature.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.dao.LedgerSearchTerm
import com.sanha.moneytalk.core.refund.RefundChoice
import com.sanha.moneytalk.core.refund.RefundRecord
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors
import com.sanha.moneytalk.core.util.DateUtils

private enum class RefundAction { LINK, UNLINK, CORRECT }

@Composable
internal fun RefundDetails(
    state: ReviewState,
    record: RefundRecord,
    onLink: (RefundChoice) -> Unit,
    onUnlink: () -> Unit,
    onCorrect: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    onChangeReview: ((RefundRecord) -> Unit)? = null,
    onFindStore: (String) -> Unit = {}
) {
    val manual = state.manualStore
    var query by remember(record, manual) { mutableStateOf("") }
    var store by remember(record, manual) { mutableStateOf(manual.orEmpty()) }
    var selected by remember(record) { mutableStateOf<RefundChoice?>(null) }
    var action by remember(record) { mutableStateOf<RefundAction?>(null) }
    val filtered = remember(query, state.choices) {
        val search = query.trim()
        val term = LedgerSearchTerm.parse(search)
        state.choices.filter {
            val purchase = it.purchase
            purchase.storeName.contains(search, true) || term.matchesIssuer(purchase.cardName, purchase.senderAddress) ||
                purchase.amount == term.amount || it.remaining == term.amount
        }
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { RefundEntry(record) }
        if (onChangeReview != null && (record.isDismissed || record.canDismiss)) {
            item {
                RefundQueueAction(record) { onChangeReview(record) }
                ReviewHint(stringResource(R.string.review_queue_hint))
            }
        }
        state.correction?.let { corrected ->
            item {
                ReviewHint(stringResource(R.string.review_correct_hint))
                ReviewEntry(
                    title = stringResource(R.string.review_proposed),
                    time = corrected.dateTime,
                    amount = corrected.amount,
                    action = stringResource(R.string.review_correct),
                    onClick = { action = RefundAction.CORRECT }
                )
            }
        }
        record.purchase?.let { purchase ->
            item {
                ReviewHeader(stringResource(R.string.review_matched))
                ReviewEntry(purchase.storeName, purchase.dateTime, purchase.amount, purchase.cardName)
            }
        }
        if (record.refund.refundExpenseSmsId != null) {
            item {
                OutlinedButton(onClick = { action = RefundAction.UNLINK }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.review_unlink_action))
                }
            }
        }
        item {
            TextButton(onClick = onEdit) { Text(stringResource(R.string.review_edit)) }
        }
        if (record.needsReview && record.refund.refundExpenseSmsId == null) {
            if (manual != null) {
                item { RefundStoreSearch(store, onChange = { store = it }, onFind = onFindStore) }
                if (manual.isBlank() || manual != store.trim()) return@LazyColumn
            }
            if (state.choices.isEmpty()) {
                item { ReviewHint(stringResource(R.string.review_no_choices)) }
            } else {
                item {
                    ReviewHeader(stringResource(R.string.review_possible, filtered.size))
                    ReviewHint(stringResource(R.string.review_possible_hint))
                }
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(R.string.review_search)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (filtered.isEmpty()) item { ReviewHint(stringResource(R.string.review_search_empty)) }
                items(filtered, key = { it.purchase.id }) { choice ->
                    val purchase = choice.purchase
                    val balance = stringResource(R.string.review_money, choice.remaining)
                    ReviewEntry(
                        title = purchase.storeName,
                        time = purchase.dateTime,
                        amount = purchase.amount,
                        detail = listOf(purchase.cardName, stringResource(R.string.review_remaining, balance))
                            .filter { it.isNotBlank() }.joinToString(" · "),
                        action = stringResource(R.string.review_link_action),
                        onClick = {
                            selected = choice
                            action = RefundAction.LINK
                        }
                    )
                }
            }
        }
    }
    action?.let { pending ->
        val title = when (pending) {
            RefundAction.LINK -> R.string.review_confirm
            RefundAction.UNLINK -> R.string.review_unlink_confirm
            RefundAction.CORRECT -> R.string.review_correct_title
        }
        val verb = when (pending) {
            RefundAction.LINK -> R.string.review_link_action
            RefundAction.UNLINK -> R.string.review_unlink_action
            RefundAction.CORRECT -> R.string.review_correct
        }
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surface,
            onDismissRequest = { action = null },
            title = { Text(stringResource(title)) },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val refund = record.refund
                    val amount = stringResource(R.string.review_money, refund.amount)
                    when (pending) {
                        RefundAction.LINK -> selected?.let { choice ->
                            val purchase = choice.purchase
                            ReviewHeader(purchase.storeName)
                            ReviewHint(listOf(purchase.cardName, DateUtils.formatDateTime(purchase.dateTime))
                                .filter { it.isNotBlank() }.joinToString(" · "))
                            if (choice.manualStore != null) ReviewHint(stringResource(R.string.review_verify_store))
                            if (!choice.matchesIssuer) ReviewHint(stringResource(R.string.review_verify_issuer))
                            HorizontalDivider(color = FriendlyMoneyColors.border)
                            Text(stringResource(
                                R.string.review_original_price, stringResource(R.string.review_money, purchase.amount)
                            ))
                            if (choice.remaining < purchase.amount) {
                                Text(stringResource(
                                    R.string.review_previously_returned,
                                    stringResource(R.string.review_money, purchase.amount - choice.remaining)
                                ))
                            }
                            Text(stringResource(R.string.review_this_refund, amount))
                            HorizontalDivider(color = FriendlyMoneyColors.border)
                            Text(
                                text = stringResource(
                                    R.string.review_after, stringResource(R.string.review_money, choice.remaining - refund.amount)
                                ),
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleMedium,
                                color = FriendlyMoneyColors.action
                            )
                        }
                        RefundAction.UNLINK -> {
                            ReviewHeader(stringResource(R.string.review_this_refund, amount))
                            ReviewHint(stringResource(R.string.review_unlink_body))
                        }
                        RefundAction.CORRECT -> state.correction?.let { row ->
                            ReviewHint(stringResource(R.string.review_before))
                            Text(DateUtils.formatDateTime(refund.dateTime))
                            ReviewHeader(amount)
                            HorizontalDivider(color = FriendlyMoneyColors.border)
                            ReviewHint(stringResource(R.string.review_proposed))
                            Text(DateUtils.formatDateTime(row.dateTime))
                            ReviewHeader(stringResource(R.string.review_money, row.amount))
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = FriendlyMoneyColors.action, contentColor = FriendlyMoneyColors.onAction
                    ),
                    onClick = {
                        action = null
                        when (pending) {
                            RefundAction.LINK -> selected?.let(onLink)
                            RefundAction.UNLINK -> onUnlink()
                            RefundAction.CORRECT -> onCorrect()
                        }
                    }
                ) { Text(stringResource(verb)) }
            },
            dismissButton = {
                TextButton(onClick = { action = null }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

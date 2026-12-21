package com.sanha.moneytalk.feature.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.refund.RefundRecord
import com.sanha.moneytalk.core.refund.refundMerchant
import com.sanha.moneytalk.core.ui.component.transaction.card.refundIssuerRes
import com.sanha.moneytalk.core.refund.refundStatus
import com.sanha.moneytalk.core.sms.RefundSmsPolicy
import com.sanha.moneytalk.core.sms.SmsReviewItem
import com.sanha.moneytalk.core.sms.SmsReviewKind
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors
import com.sanha.moneytalk.core.util.DateUtils

@Composable
internal fun ReviewHint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun ReviewHeader(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

@Composable
internal fun ReviewEntry(
    title: String,
    time: Long,
    amount: Int,
    detail: String = "",
    body: String? = null,
    action: String? = null,
    onClick: (() -> Unit)? = null
) {
    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ReviewHint(DateUtils.formatDateTime(time))
            ReviewHeader(title)
            if (amount > 0) {
                Text(
                    stringResource(R.string.review_money, amount),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
            if (detail.isNotBlank()) ReviewHint(detail)
            if (action != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        action,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = FriendlyMoneyColors.action
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                        modifier = Modifier.size(20.dp), tint = FriendlyMoneyColors.action
                    )
                }
            }
            if (!body.isNullOrBlank()) RawMessage(body)
        }
    }
    val shape = RoundedCornerShape(18.dp)
    val color = if (onClick != null) FriendlyMoneyColors.controlSurface else MaterialTheme.colorScheme.surfaceVariant
    if (onClick != null) {
        Surface(onClick = onClick, modifier = Modifier.fillMaxWidth(), color = color, shape = shape, content = content)
    } else {
        Surface(modifier = Modifier.fillMaxWidth(), color = color, shape = shape, content = content)
    }
}

@Composable
private fun RawMessage(body: String) {
    var expanded by remember(body) { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) {
        Text(stringResource(if (expanded) R.string.review_hide_sms else R.string.review_view_sms))
    }
    if (expanded) {
        SelectionContainer { Text(body, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
internal fun RefundEntry(
    record: RefundRecord,
    onClick: (() -> Unit)? = null
) {
    val row = record.refund
    val status = when {
        record.isLinked -> R.string.review_link_state
        record.isDismissed -> R.string.review_hidden_label
        row.refundStatus == RefundSmsPolicy.Status.PENDING -> R.string.review_pending
        row.refundStatus == RefundSmsPolicy.Status.REJECTED -> R.string.review_rejected
        else -> R.string.review_unlinked_state
    }
    ReviewEntry(
        title = row.refundTitle(),
        time = row.dateTime,
        amount = row.amount,
        detail = listOfNotNull(stringResource(status), record.purchase?.storeName).joinToString(" · "),
        body = row.originalSms.takeIf { onClick == null },
        action = if (onClick != null && record.needsReview) stringResource(R.string.review_unmatched) else null,
        onClick = onClick
    )
}

@Composable
internal fun IncomeEntity.refundTitle(): String =
    listOfNotNull(refundIssuerRes()?.let { stringResource(it) }, stringResource(R.string.review_refund), refundMerchant)
        .filter { it.isNotBlank() }.distinct().joinToString(" · ")

@Composable
internal fun MessageEntry(item: SmsReviewItem, onClick: (() -> Unit)? = null) {
    val kind = when (item.kind) {
        SmsReviewKind.PAYMENT -> R.string.review_payment
        SmsReviewKind.INCOME -> R.string.review_income
        SmsReviewKind.REFUND -> R.string.review_refund
        SmsReviewKind.PENDING -> R.string.review_pending
        SmsReviewKind.REJECTED -> R.string.review_rejected
        SmsReviewKind.UNRESOLVED -> if (item.queued) R.string.review_queue else R.string.review_unknown
    }
    ReviewEntry(
        title = listOf(stringResource(kind), item.label).filter { it.isNotBlank() }.distinct().joinToString(" · "),
        time = item.transactionAt,
        amount = item.amount,
        detail = item.payment?.analysis?.cardName.orEmpty(),
        body = item.input.body.takeIf { onClick == null },
        action = if (onClick != null) stringResource(R.string.review_add) else null,
        onClick = onClick
    )
}

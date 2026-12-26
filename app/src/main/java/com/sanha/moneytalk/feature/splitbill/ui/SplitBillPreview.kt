package com.sanha.moneytalk.feature.splitbill.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors
import com.sanha.moneytalk.core.ui.component.FittedText
import com.sanha.moneytalk.feature.splitbill.model.SplitBillCharge
import com.sanha.moneytalk.feature.splitbill.model.SplitBillResult
import com.sanha.moneytalk.feature.splitbill.model.formatSplitWon

@Composable
internal fun SplitBillPreview(message: String, result: SplitBillResult, modifier: Modifier = Modifier) {
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val accent = FriendlyMoneyColors.action
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(stringResource(R.string.split_shared_text), style = type.titleMedium)
            Surface(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                shape = MaterialTheme.shapes.extraLarge
            ) {
                // Style the actual outgoing text. The private breakdown below never enters the Intent.
                val styled = buildAnnotatedString {
                    append(message)
                    addStyle(SpanStyle(fontWeight = FontWeight.Bold), 0, message.indexOf('\n'))
                    if (result.equalShare != null) {
                        addStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold,
                            fontSize = type.headlineSmall.fontSize), message.lastIndexOf('\n') + 1, length)
                    }
                }
                Text(styled, Modifier.padding(20.dp).testTag("split_bill_message"), style = type.bodyLarge)
            }
        }
        item {
            Text(stringResource(R.string.split_private_summary), Modifier.padding(top = 12.dp), style = type.titleMedium)
            Text(
                stringResource(when {
                    !result.canApply && result.receivable > 0 -> R.string.split_over_limit
                    !result.canApply -> R.string.split_no_change
                    result.hasAdjustedAmounts -> R.string.split_apply_partial
                    else -> R.string.split_apply_note
                }),
                modifier = Modifier.padding(top = 4.dp),
                style = type.bodyMedium, color = colors.onSurfaceVariant
            )
        }
        if (result.canApply) {
            items(result.charges, key = { it.line.expense.id }) { charge -> SpendingChange(charge) }
        }
    }
}

@Composable
private fun SpendingChange(charge: SplitBillCharge) {
    val payment = charge.line.expense
    val type = MaterialTheme.typography
    val muted = FriendlyMoneyColors.textSecondary
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = FriendlyMoneyColors.controlSurface,
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(payment.merchant, style = type.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.split_paid), style = type.bodySmall, color = muted)
                    FittedText(formatSplitWon(payment.originalAmount),
                        type.titleLarge.copy(color = FriendlyMoneyColors.textPrimary), TextAlign.Start)
                }
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = muted)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(stringResource(R.string.split_ledger_amount), style = type.bodySmall, color = muted)
                    FittedText(formatSplitWon(payment.originalAmount - charge.deduction),
                        type.titleLarge.copy(fontWeight = FontWeight.Bold, color = FriendlyMoneyColors.action),
                        TextAlign.End)
                }
            }
            if (payment.originalAmount != payment.amount) {
                Text(stringResource(R.string.split_after_refund, formatSplitWon(charge.remainingShare)),
                    style = type.bodySmall, color = muted)
            }
        }
    }
}

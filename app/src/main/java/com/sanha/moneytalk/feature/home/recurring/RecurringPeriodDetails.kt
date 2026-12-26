package com.sanha.moneytalk.feature.home.recurring

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors

private enum class PaymentFilter(val label: Int) {
    ALL(R.string.home_fixed_all),
    PAID(R.string.home_fixed_paid),
    REMAINING(R.string.home_fixed_remaining)
}

/** 목록은 회계월로 한정한다. 미리보기의 다음 기간 예상은 별도로만 열 수 있다. */
@Composable
internal fun ColumnScope.RecurringPeriodDetails(
    forecast: RecurringExpenseForecast,
    onClose: () -> Unit,
    onTransactionClick: (Long) -> Unit,
    canCompare: Boolean = false
) {
    val period = forecast.period
    var selected by remember(period.start) { mutableStateOf(PaymentFilter.ALL) }
    var more by remember(period.start) { mutableStateOf(false) }
    val expanded = remember(period.start, period.endInclusive) { mutableStateMapOf<String, Boolean>() }
    val rows = when (selected) {
        PaymentFilter.ALL -> period.counted
        PaymentFilter.PAID -> period.paid
        PaymentFilter.REMAINING -> period.remaining
    }
    val groups = remember(period, selected) { period.groupPayments(rows) }
    val upcoming = remember(forecast) { forecast.items.filter { it.expectedDate > period.endInclusive } }
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.home_fixed_title), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                stringResource(
                    R.string.home_fixed_period, recurringDate(period.start), recurringDate(period.endInclusive)
                ),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton(onClick = onClose) { Text(stringResource(R.string.common_close)) }
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().testTag("fixed-period-list"),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            RecurringPeriodSummary(period, selected) { selected = it }
        }
        if (selected == PaymentFilter.ALL && period.comparison != null) {
            item {
                RecurringComparison(
                    period.comparison, canCompare,
                    hasUnconfirmed = period.unconfirmed.any { it.date <= period.comparison.current.endInclusive }
                )
            }
        }
        item {
            Text(
                stringResource(R.string.home_fixed_note), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val showChecks = selected == PaymentFilter.ALL && period.unconfirmed.isNotEmpty()
        if (showChecks) {
            item {
                Text(
                    stringResource(R.string.home_fixed_unconfirmed, period.unconfirmed.size),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold
                )
            }
            items(period.unconfirmed, key = { it.sourceExpenseId }) { payment ->
                RecurringPaymentRow(payment, onTransactionClick)
                HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
            }
        }
        if (rows.isEmpty() && !showChecks) item {
            val message = when (selected) {
                PaymentFilter.ALL -> R.string.home_fixed_empty
                PaymentFilter.PAID -> R.string.home_fixed_empty_paid
                PaymentFilter.REMAINING -> R.string.home_fixed_empty_remaining
            }
            Text(stringResource(message), style = MaterialTheme.typography.bodyMedium)
        }
        items(groups, key = { it.bundleKey ?: it.first.sourceExpenseId }) { group ->
            val key = group.bundleKey
            if (key != null) {
                InsurancePayments(
                    group = group,
                    canCompare = canCompare,
                    expanded = expanded[key] == true,
                    onToggle = { expanded[key] = expanded[key] != true },
                    onOpen = onTransactionClick
                )
            } else {
                RecurringPaymentRow(group.first, onTransactionClick)
            }
            HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
        }
        if (selected == PaymentFilter.ALL && upcoming.isNotEmpty()) {
            item {
                TextButton(onClick = { more = !more }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (more) stringResource(R.string.home_fixed_hide_next)
                        else stringResource(R.string.home_fixed_show_next, upcoming.size)
                    )
                }
            }
            if (more) items(upcoming, key = { "upcoming-${it.sourceExpenseId}" }) {
                RecurringExpenseRow(it, onTransactionClick)
            }
        }
    }
}

@Composable
private fun RecurringPeriodSummary(
    period: RecurringExpensePeriod,
    selected: PaymentFilter,
    onSelect: (PaymentFilter) -> Unit
) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (filter in PaymentFilter.entries) {
            val (count, total) = when (filter) {
                PaymentFilter.ALL -> period.counted.size to period.totalAmount
                PaymentFilter.PAID -> period.paid.size to period.paidAmount
                PaymentFilter.REMAINING -> period.remaining.size to period.remainingAmount
            }
            val active = selected == filter
            val foreground = if (active) FriendlyMoneyColors.onAction else FriendlyMoneyColors.textPrimary
            val shape = RoundedCornerShape(16.dp)
            BoxWithConstraints(
                Modifier.fillMaxWidth().clip(shape)
                    .background(if (active) FriendlyMoneyColors.action else FriendlyMoneyColors.cardBackground)
                    .border(1.dp, if (active) FriendlyMoneyColors.action else FriendlyMoneyColors.border, shape)
                    .selectable(active, role = Role.Tab) { onSelect(filter) }
                    .heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                val label = stringResource(R.string.home_fixed_count, stringResource(filter.label), count)
                val amount = recurringAmount(total)
                val style = if (filter == PaymentFilter.ALL) {
                    MaterialTheme.typography.titleLarge
                } else MaterialTheme.typography.titleMedium
                if (maxWidth < 280.dp || LocalDensity.current.fontScale > 1.15f || amount.length > 12) {
                    Column {
                        Text(label, style = MaterialTheme.typography.labelLarge, color = foreground)
                        Text(amount, style = style, color = foreground, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            label, Modifier.weight(1f).padding(end = 8.dp),
                            style = MaterialTheme.typography.labelLarge, color = foreground
                        )
                        Text(amount, style = style, color = foreground, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (period.totalAmount > 0 && period.unconfirmed.isEmpty()) {
            val fraction = period.paidAmount.toFloat() / period.totalAmount
            LinearProgressIndicator(
                progress = { fraction }, modifier = Modifier.fillMaxWidth().height(6.dp),
                color = FriendlyMoneyColors.action, trackColor = FriendlyMoneyColors.border
            )
            Text(
                stringResource(R.string.home_fixed_paid_percent, (period.paidAmount * 100 / period.totalAmount).toInt()),
                style = MaterialTheme.typography.labelMedium, color = FriendlyMoneyColors.action
            )
        }
    }
}

@Composable
internal fun RecurringPaymentRow(payment: RecurringPayment, onTransactionClick: (Long) -> Unit) {
    val label = when (payment.status) {
        PaymentStatus.PAID -> R.string.home_fixed_status_paid
        PaymentStatus.EXPECTED -> R.string.home_fixed_status_expected
        PaymentStatus.CHECK -> R.string.home_fixed_status_check
    }
    val color = when (payment.status) {
        PaymentStatus.PAID -> FriendlyMoneyColors.action
        PaymentStatus.EXPECTED -> MaterialTheme.colorScheme.onSurfaceVariant
        PaymentStatus.CHECK -> MaterialTheme.colorScheme.error
    }
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { onTransactionClick(payment.sourceExpenseId) }
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        val paid = payment.status == PaymentStatus.PAID
        Text(
            stringResource(label, recurringDate(payment.date)),
            modifier = if (paid) {
                Modifier.background(FriendlyMoneyColors.mintTint, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            } else Modifier,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (paid) FontWeight.Bold else null,
            color = color
        )
        Text(
            payment.storeName.ifBlank { stringResource(R.string.home_fixed_unnamed) },
            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold
        )
        val detail = listOf(payment.cardName, payment.category).filter { it.isNotBlank() }.joinToString(" · ")
        if (detail.isNotEmpty()) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(recurringAmount(payment.amount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (payment.isVariableAmount) {
            Text(
                stringResource(R.string.home_fixed_variable_estimate),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        payment.matchedFrom?.let { source ->
            Text(
                stringResource(R.string.home_fixed_matched, source),
                style = MaterialTheme.typography.bodySmall, color = FriendlyMoneyColors.action
            )
        }
    }
}

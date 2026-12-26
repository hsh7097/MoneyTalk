package com.sanha.moneytalk.feature.home.recurring

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.moneyTalkColors
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale

/** 이번 회계월 전체의 납부 현황과 가까운 예정 내역. 카드 전체에서 상세 시트를 연다. */
@Composable
fun RecurringExpenseForecastCard(
    forecast: RecurringExpenseForecast,
    onTransactionClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
    canCompare: Boolean = false
) {
    if (forecast.items.isEmpty() && forecast.period.payments.isEmpty()) return
    var showAll by remember(forecast.asOfDate, forecast.period.start) { mutableStateOf(false) }

    Card(
        modifier = modifier.fillMaxWidth().clickable(
            role = Role.Button, onClickLabel = stringResource(R.string.home_recurring_show_all)
        ) { showAll = true },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        val period = forecast.period
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            RecurringExpenseHeader(period)
            if (period.remaining.isNotEmpty()) {
                UpcomingPayments(forecast)
                Text(
                    text = stringResource(R.string.home_recurring_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = { showAll = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.home_recurring_show_all))
            }
        }
    }

    if (showAll) {
        RecurringPeriodSheet(onDismiss = { showAll = false }) {
            RecurringPeriodDetails(
                forecast = forecast,
                canCompare = canCompare,
                onClose = { showAll = false },
                onTransactionClick = { id ->
                    showAll = false
                    onTransactionClick(id)
                }
            )
        }
    }
}

@Composable
private fun RecurringExpenseHeader(period: RecurringExpensePeriod) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.home_fixed_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            stringResource(R.string.home_fixed_period, recurringDate(period.start), recurringDate(period.endInclusive)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        RecurringSummaryLine(stringResource(R.string.home_fixed_all), recurringAmount(period.totalAmount), total = true)
        RecurringSummaryLine(stringResource(R.string.home_fixed_paid), recurringAmount(period.paidAmount))
        RecurringSummaryLine(
            stringResource(R.string.home_remaining_fixed),
            stringResource(R.string.home_expected_total, recurringAmount(period.remainingAmount))
        )
        if (period.unconfirmed.isNotEmpty()) {
            Text(
                stringResource(R.string.home_fixed_unconfirmed, period.unconfirmed.size),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecurringSummaryLine(label: String, amount: String, total: Boolean = false) {
    val style = if (total) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium
    val color = if (total) MaterialTheme.moneyTalkColors.expense else MaterialTheme.colorScheme.onSurface
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, Modifier.padding(end = 12.dp), style = style, color = color)
        Text(amount, style = style, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpcomingPayments(forecast: RecurringExpenseForecast) {
    // 기간 내 납부 예정 순서는 상세와 같다. 30일 예상 목록은 관측 개월 수에만 사용한다.
    val remaining = forecast.period.remaining
    val preview = remaining.take(3)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            stringResource(R.string.home_fixed_upcoming), Modifier.padding(end = 12.dp),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
        )
        if (remaining.size > preview.size) {
            Text(
                stringResource(R.string.home_fixed_preview_count, remaining.size, preview.size),
                Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    preview.forEachIndexed { index, payment ->
        if (index > 0) HorizontalDivider()
        val evidence = forecast.items.firstOrNull {
            it.sourceExpenseId == payment.sourceExpenseId && it.expectedDate == payment.date
        }
        RecurringExpenseContent(
            storeName = payment.storeName,
            cardName = payment.cardName,
            category = payment.category,
            date = stringResource(R.string.home_recurring_expected_date, recurringDate(payment.date)),
            amount = payment.amount,
            variable = payment.isVariableAmount,
            observedMonths = evidence?.observedMonthCount
        )
    }
}

@Composable
internal fun RecurringExpenseRow(
    item: RecurringExpenseForecastItem,
    onTransactionClick: (Long) -> Unit,
    nextPeriod: Boolean = false
) {
    RecurringExpenseContent(
        storeName = item.storeName,
        cardName = item.cardName,
        category = item.category,
        date = stringResource(
            if (nextPeriod) R.string.home_recurring_next_date else R.string.home_recurring_expected_date,
            recurringDate(item.expectedDate)
        ),
        amount = item.expectedAmount,
        variable = item.isVariableAmount,
        observedMonths = item.observedMonthCount,
        modifier = Modifier.clickable(role = Role.Button) { onTransactionClick(item.sourceExpenseId) }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecurringExpenseContent(
    storeName: String,
    cardName: String,
    category: String,
    date: String,
    amount: Long,
    variable: Boolean,
    observedMonths: Int?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = storeName.ifBlank { stringResource(R.string.home_fixed_unnamed) },
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = stringResource(R.string.home_recurring_card_category, cardName, category),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(date, Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium)
            Text(
                text = recurringAmount(amount),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.moneyTalkColors.expense
            )
        }
        val evidence = when {
            observedMonths != null -> stringResource(
                if (variable) R.string.home_recurring_variable_evidence else R.string.home_recurring_evidence,
                observedMonths
            )
            variable -> stringResource(R.string.home_fixed_variable_estimate)
            else -> null
        }
        if (evidence != null) {
            Text(evidence, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun recurringDate(date: LocalDate): String =
    stringResource(R.string.home_recurring_date, date.monthValue, date.dayOfMonth)

@Composable
internal fun recurringAmount(amount: Long): String = stringResource(
    R.string.home_recurring_amount,
    NumberFormat.getNumberInstance(Locale.getDefault()).format(amount)
)

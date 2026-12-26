package com.sanha.moneytalk.feature.home.recurring

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.moneyTalkColors
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale

/** 이번 회계월에 남은 예상액. 전체 내역은 기존 상세 시트에서 확인한다. */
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
        val amount = stringResource(R.string.home_expected_total, recurringAmount(forecast.period.remainingAmount))
        val stack = LocalDensity.current.fontScale > 1.3f || amount.length > 15
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.home_remaining_fixed),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
                )
                if (stack) Text(amount, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            }
            if (!stack) Text(amount, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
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
internal fun RecurringExpenseRow(
    item: RecurringExpenseForecastItem,
    onTransactionClick: (Long) -> Unit,
    nextPeriod: Boolean = false
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { onTransactionClick(item.sourceExpenseId) }
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = item.storeName,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = stringResource(R.string.home_recurring_card_category, item.cardName, item.category),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = stringResource(
                    if (nextPeriod) R.string.home_recurring_next_date else R.string.home_recurring_expected_date,
                    recurringDate(item.expectedDate)
                ),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = recurringAmount(item.expectedAmount),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.moneyTalkColors.expense
            )
        }
        Text(
            text = stringResource(
                if (item.isVariableAmount) R.string.home_recurring_variable_evidence else R.string.home_recurring_evidence,
                item.observedMonthCount
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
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

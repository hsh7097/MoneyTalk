package com.sanha.moneytalk.feature.home.recurring

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors

@Composable
internal fun InsurancePayments(
    group: PaymentGroup,
    canCompare: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpen: (Long) -> Unit
) {
    val name = when (group.insurer) {
        "삼성화" -> stringResource(R.string.fixed_samsung_fire)
        "현대해" -> stringResource(R.string.fixed_hyundai_marine)
        "흥국화" -> stringResource(R.string.fixed_heungkuk_fire)
        else -> group.insurer.orEmpty()
    }
    val count = group.payments.size
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            Modifier.fillMaxWidth().background(FriendlyMoneyColors.cardBackground, RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClick = onToggle).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                stringResource(R.string.fixed_group_title, name, count, group.first.cardName),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
            )
            Text(recurringAmount(group.total), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.fixed_group_breakdown, group.paidCount, count - group.paidCount),
                style = MaterialTheme.typography.bodyMedium
            )
            if (canCompare && group.matchedCount > 0) {
                Text(
                    stringResource(R.string.fixed_group_matches, group.matchedCount),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Text(
                stringResource(if (expanded) R.string.fixed_group_hide else R.string.fixed_group_show),
                color = FriendlyMoneyColors.action, style = MaterialTheme.typography.labelLarge
            )
        }
        if (expanded) group.payments.forEach { RecurringPaymentRow(it, onOpen) }
    }
}

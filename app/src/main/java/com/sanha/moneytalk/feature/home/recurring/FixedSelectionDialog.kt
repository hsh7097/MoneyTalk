package com.sanha.moneytalk.feature.home.recurring

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.recurring.FixedChargePattern.Kind
import com.sanha.moneytalk.core.recurring.RecurringSuggestion

@Composable
internal fun FixedSelectionDialog(
    suggestion: RecurringSuggestion,
    onCancel: () -> Unit,
    onAction: (FixedReviewAction) -> Unit
) {
    var selected by remember(suggestion) { mutableStateOf(emptySet<Long>()) }
    var future by remember(suggestion) { mutableStateOf(false) }
    val ids = suggestion.pendingIds
    val rule = suggestion.rule
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.fixed_review_hint, rule.label)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FixedPhraseHeader(rule)
                val reason = when {
                    suggestion.kind == Kind.TELECOM && '•' in rule.label -> R.string.fixed_review_carrier
                    suggestion.kind == Kind.INSURANCE -> R.string.fixed_review_policy
                    else -> R.string.fixed_review_ai_caution
                }
                Text(stringResource(reason), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.fixed_review_choose))
                FixedCheck(selected == ids, {
                    selected = if (it) ids else emptySet()
                }) { Text(stringResource(R.string.fixed_review_all)) }
                HorizontalDivider()
                suggestion.records.forEach { row ->
                    FixedCheck(row.isFixed || row.id in selected, {
                        selected = if (it) selected + row.id else selected - row.id
                    }, enabled = !row.isFixed) {
                        Column {
                            Text(stringResource(R.string.fixed_review_date, row.date.monthValue, row.date.dayOfMonth))
                            Text(recurringAmount(row.amount.toLong()))
                            if (row.isFixed) Text(stringResource(R.string.fixed_review_already))
                        }
                    }
                }
                HorizontalDivider()
                FixedCheck(future, { future = it }) { Text(stringResource(R.string.fixed_review_allow_rule)) }
                if (future && rule.amount != null) {
                    Text(stringResource(R.string.fixed_review_rule_note, recurringAmount(rule.amount.toLong())),
                        style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { onAction(FixedReviewAction.Hide(rule.id)) }) {
                    Text(stringResource(R.string.fixed_review_decline))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected.isNotEmpty(),
                onClick = { onAction(FixedReviewAction.Confirm(suggestion, selected, future)) }
            ) { Text(stringResource(R.string.fixed_review_save, selected.size)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.fixed_review_later)) }
        }
    )
}

@Composable
private fun FixedCheck(
    checked: Boolean,
    change: (Boolean) -> Unit,
    enabled: Boolean = true,
    text: @Composable () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = change)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Checkbox(checked = checked, enabled = enabled, onCheckedChange = null)
        text()
    }
}

package com.sanha.moneytalk.feature.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.feature.chat.data.ChatChange
import com.sanha.moneytalk.feature.chat.data.ChatChangePlan

@Composable
internal fun ChatChangeDialog(plan: ChatChangePlan, busy: Boolean, onResolve: (Set<Int>) -> Unit) {
    var selected by remember(plan) { mutableStateOf(emptySet<Int>()) }
    val deleting = plan.changes.any { it is ChatChange.Payment && it.after == null }
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surface,
        onDismissRequest = { if (!busy) onResolve(emptySet()) },
        title = { Text(stringResource(R.string.analysis_chat_action_review)) },
        text = {
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text(stringResource(R.string.change_summary, plan.changes.size, selected.size), fontWeight = FontWeight.Bold)
                    Text(stringResource(if (deleting) R.string.change_note else R.string.change_select_hint))
                }
                itemsIndexed(plan.changes) { index, change ->
                    val checked = index in selected
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().toggleable(checked, enabled = !busy, role = Role.Checkbox) {
                            selected = if (it) selected + index else selected - index
                        }.padding(vertical = 12.dp)
                    ) {
                        Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(end = 10.dp))
                        ChangeDetails(change)
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = selected.isNotEmpty() && !busy, onClick = { onResolve(selected) }) {
                Text(stringResource(R.string.change_selected, selected.size))
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { onResolve(emptySet()) }) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

@Composable
private fun ChangeDetails(change: ChatChange) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (change) {
            is ChatChange.Payment -> {
                val label = when {
                    change.after == null -> R.string.analysis_chat_action_remove
                    change.before == null -> R.string.analysis_chat_action_new
                    else -> R.string.analysis_chat_action_update
                }
                Text(
                    stringResource(label), fontWeight = FontWeight.Bold,
                    color = if (change.after == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
                change.before?.let { Text(paymentText(it)) }
                change.after?.let {
                    if (change.before != null) Text(stringResource(R.string.change_new), fontWeight = FontWeight.Bold)
                    Text(paymentText(it))
                }
            }
            is ChatChange.Keyword -> {
                Text(stringResource(if (change.add) R.string.change_exclude else R.string.change_restore))
                Text(change.keyword, fontWeight = FontWeight.Bold)
            }
            is ChatChange.Budget -> {
                Text(stringResource(R.string.change_budget) + " · " + change.after.category)
                val old = change.before?.let { stringResource(R.string.review_money, it.monthlyLimit) }
                    ?: stringResource(R.string.change_empty)
                Text(old + " → " + stringResource(R.string.review_money, change.after.monthlyLimit))
            }
        }
    }
}

@Composable
private fun paymentText(row: ExpenseEntity) = listOfNotNull(
    DateUtils.formatDateTime(row.dateTime), row.storeName, stringResource(R.string.review_money, row.amount),
    row.cardName, row.category, row.memo
).filter { it.isNotBlank() }.joinToString(" · ")

package com.sanha.moneytalk.feature.splitbill.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.feature.splitbill.model.SplitBillLine
import com.sanha.moneytalk.feature.splitbill.model.SplitBillMember
import com.sanha.moneytalk.feature.splitbill.model.calculateSplitBill
import com.sanha.moneytalk.feature.splitbill.model.defaultSplitBillName

@Composable
internal fun SplitBillNamesDialog(
    members: List<SplitBillMember>,
    onDismiss: () -> Unit,
    onApply: (Map<Int, String>) -> Unit
) {
    var edits by rememberSaveable { mutableStateOf(hashMapOf<Int, String>()) }
    SplitBillEditDialog(
        title = stringResource(R.string.split_bill_edit_names), onDismiss = onDismiss,
        onApply = {
            onApply(members.mapNotNull { member ->
                val name = (edits[member.id] ?: member.name).trim()
                if (name.isBlank() || name == defaultSplitBillName(member.id)) null else member.id to name
            }.toMap())
        }
    ) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(members, key = { it.id }) { member ->
                OutlinedTextField(
                    value = edits[member.id] ?: member.name,
                    onValueChange = { edits = HashMap(edits).apply { put(member.id, it) } },
                    label = { Text(defaultSplitBillName(member.id)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("split_bill_name_${member.id}")
                )
            }
        }
    }
}

@Composable
internal fun SplitBillAmountsDialog(
    lines: List<SplitBillLine>,
    members: List<SplitBillMember>,
    onDismiss: () -> Unit,
    onApply: (Map<Long, Long>) -> Unit
) {
    var edits by rememberSaveable { mutableStateOf(hashMapOf<Long, String>()) }
    val changedLines = remember(lines, edits) {
        lines.map { line ->
            val input = edits[line.expense.id]
            if (input == null) line else line.copy(expense = line.expense.copy(amount = input.toLongOrNull() ?: 0L))
        }
    }
    val valid = remember(changedLines, members) { calculateSplitBill(members, changedLines) != null }
    SplitBillEditDialog(
        title = stringResource(R.string.split_bill_edit_amounts), onDismiss = onDismiss, enabled = valid,
        onApply = { onApply(changedLines.associate { it.expense.id to it.expense.amount }) }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.split_bill_amount_note), style = MaterialTheme.typography.bodyMedium)
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(lines, key = { it.expense.id }) { line ->
                    val expense = line.expense
                    val value = edits[expense.id] ?: expense.amount.toString()
                    OutlinedTextField(
                        value = value,
                        onValueChange = { input -> edits = HashMap(edits).apply { put(expense.id, input) } },
                        label = { Text(expense.merchant) }, suffix = { Text(stringResource(R.string.common_suffix_won)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true, isError = (value.toLongOrNull() ?: 0L) <= 0L,
                        modifier = Modifier.fillMaxWidth().testTag("split_bill_amount_${expense.id}")
                    )
                }
            }
            if (!valid) Text(stringResource(R.string.split_bill_invalid_amounts), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
internal fun SplitBillParticipantsDialog(
    line: SplitBillLine,
    members: List<SplitBillMember>,
    onDismiss: () -> Unit,
    onApply: (Set<Int>) -> Unit
) {
    var selected by rememberSaveable(line.expense.id) {
        mutableStateOf(ArrayList(line.participantIds ?: members.map { it.id }))
    }
    SplitBillEditDialog(
        title = stringResource(R.string.split_bill_edit_participants),
        onDismiss = onDismiss, enabled = selected.isNotEmpty(), onApply = { onApply(selected.toSet()) }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(line.expense.merchant, style = MaterialTheme.typography.titleMedium)
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(members, key = { it.id }) { member ->
                    val checked = member.id in selected
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("split_bill_person_${member.id}")
                            .toggleable(checked, role = Role.Checkbox) { include ->
                                selected = ArrayList(selected).apply {
                                    if (include) add(member.id) else remove(member.id)
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Text(member.name, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
            if (selected.isEmpty()) Text(stringResource(R.string.split_bill_need_member), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun SplitBillEditDialog(
    title: String,
    onDismiss: () -> Unit,
    enabled: Boolean = true,
    onApply: () -> Unit,
    content: @Composable () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) }, text = content,
        confirmButton = {
            TextButton(onClick = onApply, enabled = enabled) { Text(stringResource(R.string.common_apply)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

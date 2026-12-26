package com.sanha.moneytalk.feature.splitbill.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.feature.splitbill.model.SplitBillExpense
import com.sanha.moneytalk.feature.splitbill.model.SplitBillLine
import com.sanha.moneytalk.feature.splitbill.model.SplitBillMember
import com.sanha.moneytalk.feature.splitbill.model.SplitBillResult
import com.sanha.moneytalk.feature.splitbill.model.calculateSplitBill
import com.sanha.moneytalk.feature.splitbill.model.formatSplitWon
import java.io.Serializable

// Keep only overrides in saved state. The History selection owns the original snapshots.
private data class SplitBillDraft(
    val count: Int = 2,
    val names: Map<Int, String> = emptyMap(),
    val amounts: Map<Long, Long> = emptyMap(),
    val participants: Map<Long, Set<Int>> = emptyMap()
) : Serializable {
    fun resize(newCount: Int): SplitBillDraft = copy(
        count = newCount,
        names = names.filterKeys { it < newCount },
        participants = participants.mapValues { (_, ids) -> ids.filterTo(mutableSetOf()) { it < newCount } }
    )
}

@Composable
fun SplitBillScreen(
    transactions: List<SplitBillExpense>,
    onBack: () -> Unit,
    onApply: (SplitBillResult) -> Unit,
    validateForShare: suspend () -> Boolean
) {
    var draft by rememberSaveable { mutableStateOf(SplitBillDraft()) }
    var preview by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var editingNames by rememberSaveable { mutableStateOf(false) }
    var editingAmounts by rememberSaveable { mutableStateOf(false) }
    var editingParticipants by rememberSaveable { mutableStateOf<Long?>(null) }

    val expenses = remember(transactions) { transactions.distinctBy { it.id } }
    val members = remember(draft.count, draft.names) {
        List(draft.count) { id -> draft.names[id]?.let { SplitBillMember(id, it) } ?: SplitBillMember(id) }
    }
    val lines = remember(expenses, draft.amounts, draft.participants) {
        expenses.map { original ->
            SplitBillLine(original, draft.participants[original.id], amountOverride = draft.amounts[original.id])
        }
    }
    val result = remember(members, lines) { calculateSplitBill(members, lines) }
    val showPreview = preview && result != null
    val goBack: () -> Unit = { if (showPreview) preview = false else onBack() }
    BackHandler(onBack = goBack)
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.testTag(if (showPreview) "split_bill_preview" else "split_bill_editor")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = goBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                }
                Text(
                    stringResource(if (showPreview) R.string.split_bill_preview else R.string.split_bill_title),
                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge
                )
                if (showPreview) {
                    TextButton(onClick = { editingAmounts = true }) { Text(stringResource(R.string.split_bill_edit_amounts)) }
                } else {
                    TextButton(onClick = { preview = true }, enabled = result != null) {
                        Text(stringResource(R.string.split_bill_preview))
                    }
                }
            }
            if (showPreview) {
                val message = remember(result) { result.shareText() }
                SplitBillPreview(message, result, Modifier.weight(1f))
                SplitBillPreviewActions(message, result, validateForShare, !editingAmounts)
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        MemberCountSection(members.size) { draft = draft.resize(it) }
                    }
                    item {
                        if (result != null) {
                            SplitBillSummary(result)
                        } else {
                            val error = when {
                                lines.isEmpty() -> R.string.split_bill_empty
                                lines.any { it.participantIds?.isEmpty() == true } -> R.string.split_bill_need_member
                                else -> R.string.split_bill_invalid_amounts
                            }
                            Text(stringResource(error), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.split_bill_payments), Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium
                            )
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(stringResource(if (expanded) R.string.split_close_options else R.string.split_options))
                            }
                        }
                        if (expanded) {
                            Row {
                                TextButton(onClick = { editingNames = true }) {
                                    Text(stringResource(R.string.split_bill_edit_names))
                                }
                                TextButton(onClick = { editingAmounts = true }) {
                                    Text(stringResource(R.string.split_bill_edit_amounts))
                                }
                            }
                        }
                    }
                    items(lines, key = { it.expense.id }) { line ->
                        SplitBillExpenseRow(line, members, expanded) { editingParticipants = line.expense.id }
                    }
                }
                SplitBillApplyButton(result, validateForShare, onApply)
            }
        }
    }

    if (editingNames) {
        SplitBillNamesDialog(members, onDismiss = { editingNames = false }) { newNames ->
            draft = draft.copy(names = newNames)
            editingNames = false
        }
    }
    if (editingAmounts) {
        SplitBillAmountsDialog(lines, members, onDismiss = { editingAmounts = false }) { amounts ->
            draft = draft.copy(amounts = expenses.mapNotNull { expense ->
                amounts[expense.id]?.takeIf { it != expense.amount }?.let { expense.id to it }
            }.toMap())
            editingAmounts = false
        }
    }
    val target = editingParticipants?.let { id -> lines.find { it.expense.id == id } }
    if (target != null) {
        SplitBillParticipantsDialog(target, members, onDismiss = { editingParticipants = null }) { ids ->
            val overrides = if (ids.size == members.size) draft.participants - target.expense.id
                else draft.participants + (target.expense.id to ids)
            draft = draft.copy(participants = overrides)
            editingParticipants = null
        }
    }
}

@Composable
private fun MemberCountSection(count: Int, onChange: (Int) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.split_bill_member_count_label), Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium
        )
        IconButton(onClick = { onChange(count - 1) }, enabled = count > 2) {
            Icon(Icons.Default.Remove, stringResource(R.string.split_bill_fewer))
        }
        Text(stringResource(R.string.split_bill_member_count, count), style = MaterialTheme.typography.titleLarge)
        IconButton(onClick = { onChange(count + 1) }) {
            Icon(Icons.Default.Add, stringResource(R.string.split_bill_more))
        }
    }
}

@Composable
private fun SplitBillExpenseRow(
    line: SplitBillLine,
    members: List<SplitBillMember>,
    expanded: Boolean,
    onEditParticipants: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().testTag("split_bill_line_${line.expense.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(line.expense.merchant, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(formatSplitWon(line.amountToSplit), style = MaterialTheme.typography.bodyLarge)
        }
        val ids = line.participantIds
        if (expanded || ids != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val participants = when {
                    ids == null -> stringResource(R.string.split_bill_all_members, members.size)
                    ids.isEmpty() -> stringResource(R.string.split_bill_need_member)
                    else -> members.filter { it.id in ids }.joinToString { it.name }
                }
                Text(
                    participants, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                    color = if (ids?.isEmpty() == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = onEditParticipants) { Text(stringResource(R.string.split_bill_edit_participants)) }
            }
        }
        HorizontalDivider(Modifier.padding(top = 10.dp))
    }
}

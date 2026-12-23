package com.sanha.moneytalk.feature.splitbill.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.ui.component.transaction.card.TransactionCardCompose
import com.sanha.moneytalk.core.ui.component.transaction.card.TransactionCardInfo
import com.sanha.moneytalk.feature.splitbill.model.SplitBillExpense
import com.sanha.moneytalk.feature.splitbill.model.toSplitBillExpense
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.feature.transactionactions.model.SelectedTransaction
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import java.text.NumberFormat
import java.util.Locale

internal data class SelectedListRow(val source: SelectedTransaction, val payment: SplitBillExpense? = null)

internal fun ExpenseEntity.selectionRow(returned: Int) =
    SelectedListRow(SelectedTransaction.Expense(this, returned), toSplitBillExpense(returned))

internal fun IncomeEntity.selectionRow() = SelectedListRow(SelectedTransaction.Income(this))

internal fun selectedRows(
    keys: Set<TransactionTarget>?,
    expenses: Sequence<ExpenseEntity>,
    incomes: Sequence<IncomeEntity>,
    returned: Map<String, Int>
): Map<TransactionTarget, SelectedListRow> = buildMap {
    if (keys != null && keys.isEmpty()) return@buildMap
    expenses.forEach { expense ->
        val key = TransactionTarget.Expense(expense.id)
        if (keys == null || key in keys) put(key, expense.selectionRow(returned[expense.smsId] ?: 0))
    }
    incomes.forEach { income ->
        val key = TransactionTarget.Income(income.id)
        if (keys == null || key in keys) put(key, income.selectionRow())
    }
}

/** Keep table identity and the displayed record together until the action is confirmed. */
internal class SplitBillSelection {
    var isActive by mutableStateOf(false)
        private set
    var isEditing by mutableStateOf(false)
        private set
    var rows by mutableStateOf<Map<TransactionTarget, SelectedListRow>>(emptyMap())
        private set
    val expenses by derivedStateOf {
        rows.values.mapNotNull { it.payment }.associateBy { it.id }
    }
    var isLoading by mutableStateOf(false)
        private set
    var isSaving by mutableStateOf(false)
        private set
    @get:StringRes
    var reviewNotice by mutableStateOf<Int?>(null)
        private set
    val canSplit get() = !isLoading && !isSaving && rows.isNotEmpty() && expenses.size == rows.size

    fun toggle(item: SelectedListRow) {
        if (isLoading || isSaving || isEditing) return
        isActive = true
        val key = item.source.target
        rows = if (key in rows) rows - key else rows + (key to item)
    }

    fun selectAllVisible(visible: Map<TransactionTarget, SelectedListRow>?) {
        if (!isActive || isSaving || isEditing || isLoading) return
        if (visible == null) {
            pageLoading()
            return
        }
        rows = visible.toMap()
        reviewNotice = null
    }

    fun clearChecked() {
        if (!isActive || isSaving || isEditing) return
        rows = emptyMap()
        reviewNotice = null
    }

    fun edit() {
        if (!canSplit) return
        reviewNotice = null
        isEditing = true
    }

    fun returnToList() { isEditing = false }

    fun cancel() {
        if (isSaving) return
        isEditing = false
        isActive = false
        isLoading = false
        reviewNotice = null
        rows = emptyMap()
    }

    fun pageLoading() {
        if (!isActive) return
        isLoading = true
        if (isEditing) requireReview(R.string.split_selection_recheck)
    }

    fun refresh(latest: Map<TransactionTarget, SelectedListRow>?) {
        if (!isActive || isSaving) return
        if (latest == null) {
            pageLoading()
            return
        }
        isLoading = false
        val surviving = rows.keys.mapNotNull { key ->
            latest[key]?.takeUnless { isEditing && it.payment == null }?.let { key to it }
        }.toMap()
        if (rows != surviving) {
            rows = surviving
            requireReview(R.string.split_selection_changed)
        }
    }

    fun applyShareCheck(latest: Map<Long, SplitBillExpense>?): Boolean {
        if (!isEditing || !canSplit) return false
        if (latest == null) {
            requireReview(R.string.split_selection_recheck)
            return false
        }
        if (expenses == latest) return true
        // Only keep rows whose original source still agrees with the DB and current page.
        rows = rows.filterValues { item -> item.payment?.let { latest[it.id] == it } == true }
        requireReview(R.string.split_selection_changed)
        return false
    }

    fun beginBulk(expected: Map<TransactionTarget, SelectedListRow>, visible: Map<TransactionTarget, SelectedListRow>?): Boolean {
        if (!isActive || isEditing || isSaving || isLoading || rows.isEmpty() || rows !== expected) return false
        refresh(visible)
        if (isLoading || rows !== expected) return false
        isSaving = true
        return true
    }

    fun finishBulk(@StringRes error: Int? = null, stale: Boolean = false) {
        isSaving = false
        if (error == null) cancel() else {
            if (stale) rows = emptyMap()
            requireReview(error)
        }
    }

    private fun requireReview(@StringRes message: Int) {
        isEditing = false
        reviewNotice = message
    }
}

/** Keep the list's pager, filters and scroll position alive underneath the settlement screen. */
@Composable
internal fun SplitBillListHost(
    selection: SplitBillSelection,
    validateForShare: suspend () -> Boolean,
    modifier: Modifier = Modifier,
    bulkActions: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    BackHandler(enabled = selection.isActive && !selection.isEditing, onBack = selection::cancel)
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().layout { measurable, constraints ->
            val page = measurable.measure(constraints)
            layout(page.width, page.height) {
                if (!selection.isEditing) page.placeRelative(0, 0)
            }
        }) {
            Box(Modifier.weight(1f)) { content() }
            if (selection.isActive) SplitBillSelectionBar(selection, bulkActions)
        }
        if (selection.isEditing) {
            SplitBillScreen(
                transactions = selection.expenses.values.toList(),
                onBack = selection::returnToList,
                validateForShare = validateForShare
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SplitBillSelectionBar(selection: SplitBillSelection, bulkActions: (@Composable () -> Unit)?) {
    val total = NumberFormat.getIntegerInstance(Locale.KOREA).format(selection.expenses.values.sumOf { it.amount })
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (selection.isLoading) {
                Text(stringResource(R.string.split_selection_loading, selection.rows.size),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            } else {
                selection.reviewNotice?.let { message ->
                    Text(stringResource(message), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                val summary = when {
                    selection.isSaving -> stringResource(R.string.bulk_saving)
                    selection.expenses.size == selection.rows.size -> stringResource(R.string.split_selection_summary, selection.rows.size, total)
                    else -> stringResource(R.string.bulk_selection_count, selection.rows.size)
                }
                Text(summary, style = MaterialTheme.typography.titleSmall)
                if (selection.rows.size > selection.expenses.size) {
                    Text(stringResource(R.string.split_selection_ineligible), style = MaterialTheme.typography.bodySmall)
                }
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = selection::cancel, enabled = !selection.isSaving) { Text(stringResource(R.string.common_cancel)) }
                bulkActions?.invoke()
                Button(onClick = selection::edit, enabled = selection.canSplit) {
                    Text(stringResource(R.string.split_bill_title))
                }
            }
        }
    }
}

/** In selection mode the card itself is the checkbox, with a single accessible click target. */
@Composable
internal fun SelectablePaymentCard(
    info: TransactionCardInfo,
    source: SelectedTransaction,
    selection: SplitBillSelection?,
    onLongClick: (() -> Unit)?,
    onClick: () -> Unit
) {
    if (selection == null || !selection.isActive) {
        TransactionCardCompose(info = info, onClick = onClick, onLongClick = onLongClick)
        return
    }
    val checked = source.target in selection.rows
    TransactionCardCompose(
        info = info,
        modifier = Modifier.semantics {
            role = Role.Checkbox
            if (selection.isSaving || selection.isLoading) disabled()
            toggleableState = ToggleableState(checked)
        },
        onClick = {
            selection.toggle(when (source) {
                is SelectedTransaction.Expense -> source.row.selectionRow(info.returnedAmount)
                is SelectedTransaction.Income -> source.row.selectionRow()
            })
        },
        leadingContent = { Checkbox(checked = checked, enabled = !selection.isSaving && !selection.isLoading, onCheckedChange = null) }
    )
}

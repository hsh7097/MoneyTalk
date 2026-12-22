package com.sanha.moneytalk.feature.splitbill.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.ui.component.transaction.card.TransactionCardCompose
import com.sanha.moneytalk.core.ui.component.transaction.card.TransactionCardInfo
import com.sanha.moneytalk.feature.splitbill.model.SplitBillExpense
import com.sanha.moneytalk.feature.splitbill.model.toSplitBillExpense
import java.text.NumberFormat
import java.util.Locale

/** Screen-scoped selection. Only shareable payment fields survive a configuration change. */
internal class SplitBillSelection {
    var isActive by mutableStateOf(false)
        private set
    var isEditing by mutableStateOf(false)
        private set
    var expenses by mutableStateOf<Map<Long, SplitBillExpense>>(emptyMap())
        private set

    var isLoading by mutableStateOf(false)
        private set
    @get:StringRes
    var reviewNotice by mutableStateOf<Int?>(null)
        private set

    fun toggle(item: SplitBillExpense) {
        if (isLoading) return
        isActive = true
        expenses = if (item.id in expenses) expenses - item.id else expenses + (item.id to item)
    }

    fun edit() {
        if (isLoading || expenses.isEmpty()) return
        reviewNotice = null
        isEditing = true
    }

    fun returnToList() { isEditing = false }

    fun cancel() {
        isEditing = false
        isActive = false
        isLoading = false
        reviewNotice = null
        expenses = emptyMap()
    }

    /** A missing/loading page cannot authorize an old preview, nor prove that an ID disappeared. */
    fun pageLoading() {
        if (!isActive) return
        isLoading = true
        if (isEditing) requireReview(R.string.split_selection_recheck)
    }

    fun refresh(visible: Sequence<ExpenseEntity>, returnedByPurchase: Map<String, Int>) {
        if (!isActive) return
        isLoading = false
        if (expenses.isEmpty()) return
        val latest = visible.filter { it.id in expenses }
            .mapNotNull { it.toSplitBillExpense(returnedByPurchase[it.smsId] ?: 0) }
            .associateBy { it.id }
        reconcile(latest)
    }

    /** Compare fresh visible source values with the originals, independent of any draft overrides. */
    fun applyShareCheck(latest: Map<Long, SplitBillExpense>?): Boolean {
        if (!isEditing || !isActive || expenses.isEmpty()) return false
        if (latest == null || isLoading) {
            requireReview(R.string.split_selection_recheck)
            return false
        }
        return reconcile(latest)
    }

    private fun reconcile(latest: Map<Long, SplitBillExpense>): Boolean {
        // List ordering can change independently of the selection's original order.
        val surviving = expenses.keys.mapNotNull { id -> latest[id]?.let { id to it } }.toMap()
        if (surviving == expenses) return true
        expenses = surviving
        requireReview(R.string.split_selection_changed)
        return false
    }

    private fun requireReview(@StringRes message: Int) {
        isEditing = false
        reviewNotice = message
    }
}

internal fun SplitBillSelection.selectPayment(context: Context, item: SplitBillExpense?) {
    if (item != null) toggle(item)
    else Toast.makeText(context, R.string.split_selection_ineligible, Toast.LENGTH_LONG).show()
}

/** Keep the list's pager, filters and scroll position alive underneath the settlement screen. */
@Composable
internal fun SplitBillListHost(
    selection: SplitBillSelection,
    validateForShare: suspend () -> Boolean,
    modifier: Modifier = Modifier,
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
            if (selection.isActive) SplitBillSelectionBar(selection)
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

@Composable
private fun SplitBillSelectionBar(selection: SplitBillSelection) {
    val total = NumberFormat.getIntegerInstance(Locale.KOREA).format(selection.expenses.values.sumOf { it.amount })
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (selection.isLoading) {
                Text(stringResource(R.string.split_selection_loading, selection.expenses.size),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            } else {
                selection.reviewNotice?.let { message ->
                    Text(stringResource(message), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Text(stringResource(R.string.split_selection_summary, selection.expenses.size, total),
                    style = MaterialTheme.typography.titleSmall)
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = selection::cancel) { Text(stringResource(R.string.common_cancel)) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = selection::edit, enabled = !selection.isLoading && selection.expenses.isNotEmpty()) {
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
    expense: ExpenseEntity?,
    selection: SplitBillSelection?,
    onLongClick: (() -> Unit)?,
    onClick: () -> Unit
) {
    if (selection == null || !selection.isActive) {
        TransactionCardCompose(info = info, onClick = onClick, onLongClick = onLongClick)
        return
    }
    val context = LocalContext.current
    val payment = expense?.toSplitBillExpense(info.returnedAmount)
    val checked = payment != null && payment.id in selection.expenses
    val reason = if (payment == null) stringResource(R.string.split_selection_ineligible) else null
    TransactionCardCompose(
        info = info,
        modifier = Modifier.semantics {
            role = Role.Checkbox
            toggleableState = ToggleableState(checked)
            if (reason != null) stateDescription = reason
        },
        onClick = { selection.selectPayment(context, payment) },
        leadingContent = { Checkbox(checked = checked, enabled = payment != null, onCheckedChange = null) }
    )
}

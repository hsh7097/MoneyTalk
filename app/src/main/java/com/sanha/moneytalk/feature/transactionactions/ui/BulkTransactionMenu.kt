package com.sanha.moneytalk.feature.transactionactions.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.model.CategoryInfo
import com.sanha.moneytalk.core.ui.component.CategorySelectDialog
import com.sanha.moneytalk.feature.splitbill.ui.SelectedListRow
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillSelection
import com.sanha.moneytalk.feature.transactionactions.model.BulkTransactionAction
import com.sanha.moneytalk.feature.transactionactions.model.SelectedTransaction
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import com.sanha.moneytalk.feature.transactionactions.model.bulkCapabilities
import kotlinx.coroutines.CancellationException
import java.text.NumberFormat
import java.util.Locale

private enum class BulkPanel { MENU, CATEGORIES }

@Composable
internal fun BulkTransactionMenu(
    selection: SplitBillSelection,
    quickActions: TransactionQuickActionViewModel,
    visibleRows: (Set<TransactionTarget>?) -> Map<TransactionTarget, SelectedListRow>?,
    onReload: () -> Unit
) {
    val rows = selection.rows
    val enabled = !selection.isLoading && !selection.isSaving
    // A changed selection or an unavailable page dismisses any earlier confirmation.
    var panel by remember(rows, enabled) { mutableStateOf<BulkPanel?>(null) }
    var action by remember(rows, enabled) { mutableStateOf<BulkTransactionAction?>(null) }
    val summary = if (selection.canSplit) {
        val total = remember(rows) {
            val net = rows.values.sumOf { item ->
                val source = item.source as SelectedTransaction.Expense
                source.row.spendingAmount.toLong() - source.returnedAmount
            }
            NumberFormat.getIntegerInstance(Locale.KOREA).format(net)
        }
        stringResource(R.string.split_selection_summary, rows.size, total)
    } else {
        stringResource(R.string.bulk_selection_count, rows.size)
    }
    TransactionSelectionBar(
        selection = selection,
        summary = summary,
        onSelectAll = { selection.selectAllVisible(visibleRows(null)) },
        onBulkActions = { panel = BulkPanel.MENU }
    )

    val pending = action
    if (pending != null) {
        val description = when (pending) {
            is BulkTransactionAction.Category -> stringResource(R.string.bulk_category_value, pending.name)
            is BulkTransactionAction.Fixed -> stringResource(if (pending.value) R.string.bulk_fixed_on else R.string.bulk_fixed_off)
            is BulkTransactionAction.StatsExcluded -> stringResource(if (pending.value) R.string.bulk_stats_out else R.string.bulk_stats_in)
            BulkTransactionAction.Delete -> stringResource(R.string.common_delete)
        }
        val deleting = pending == BulkTransactionAction.Delete
        AlertDialog(
            onDismissRequest = { action = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(description, style = MaterialTheme.typography.titleLarge) },
            text = { Text(stringResource(if (deleting) R.string.bulk_confirm_delete else R.string.bulk_confirm_apply, rows.size)) },
            confirmButton = {
                TextButton(onClick = {
                    action = null
                    quickActions.applyBulk(selection, rows, pending, visibleRows(rows.keys), onReload)
                }) {
                    if (deleting) Text(stringResource(R.string.common_delete), color = bulkDeleteColor())
                    else Text(stringResource(R.string.common_apply))
                }
            },
            dismissButton = { TextButton(onClick = { action = null }) { Text(stringResource(R.string.common_cancel)) } }
        )
        return
    }

    val currentPanel = panel ?: return
    val selected = remember(rows) { rows.values.map { it.source } }
    val capabilities = remember(selected) { bulkCapabilities(selected) }
    val category = remember(selected) {
        selected.commonValue {
            when (it) {
                is SelectedTransaction.Expense -> it.row.category
                is SelectedTransaction.Income -> it.row.category
            }
        }
    }
    val categoryType = capabilities.categoryType
    if (currentPanel == BulkPanel.CATEGORIES && categoryType != null) {
        var choices by remember(rows) { mutableStateOf<List<CategoryInfo>?>(null) }
        var failed by remember(rows) { mutableStateOf(false) }
        LaunchedEffect(rows) {
            try {
                choices = quickActions.categoriesForBulk(categoryType)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            }
        }
        val loaded = choices
        if (loaded != null) {
            CategorySelectDialog(
                currentCategory = category, categoryType = categoryType, customCategories = loaded,
                onDismiss = { panel = null },
                onCategorySelected = { name ->
                    panel = null
                    if (name != null && name != category) action = BulkTransactionAction.Category(name)
                }
            )
            return
        }
        if (failed) {
            AlertDialog(
                onDismissRequest = { panel = null },
                text = { Text(stringResource(R.string.quick_transaction_load_failed)) },
                confirmButton = { TextButton(onClick = { panel = null }) { Text(stringResource(R.string.common_cancel)) } }
            )
            return
        }
    }

    BulkActionSheet(
        summary = summary,
        capabilities = capabilities,
        category = category,
        loadingCategories = currentPanel == BulkPanel.CATEGORIES,
        fixed = selected.commonValue {
            when (it) {
                is SelectedTransaction.Expense -> it.row.isFixed
                is SelectedTransaction.Income -> it.row.isRecurring
            }
        },
        included = selected.commonValue {
            it is SelectedTransaction.Expense && !it.row.isExcludedFromStats
        },
        onDismiss = { panel = null },
        onCategory = { panel = BulkPanel.CATEGORIES },
        onChoose = {
            panel = null
            action = it
        }
    )
}

/** Null means the checked rows differ. Never use the first row as the whole selection's value. */
private inline fun <T> List<SelectedTransaction>.commonValue(read: (SelectedTransaction) -> T): T? {
    val first = read(firstOrNull() ?: return null)
    return first.takeIf { all { row -> read(row) == first } }
}

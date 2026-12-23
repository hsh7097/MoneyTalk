package com.sanha.moneytalk.feature.transactionactions.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.model.CategoryInfo
import com.sanha.moneytalk.core.ui.component.CategorySelectDialog
import com.sanha.moneytalk.feature.splitbill.ui.SelectedListRow
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillSelection
import com.sanha.moneytalk.feature.transactionactions.model.BulkTransactionAction
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import com.sanha.moneytalk.feature.transactionactions.model.bulkCapabilities
import kotlinx.coroutines.CancellationException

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
    TextButton(onClick = { panel = BulkPanel.MENU }, enabled = enabled) {
        Text(stringResource(R.string.bulk_actions))
    }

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
            title = { Text(description) },
            text = { Text(stringResource(if (deleting) R.string.bulk_confirm_delete else R.string.bulk_confirm_apply, rows.size)) },
            confirmButton = {
                TextButton(onClick = {
                    action = null
                    quickActions.applyBulk(selection, rows, pending, visibleRows(rows.keys), onReload)
                }) { Text(stringResource(if (deleting) R.string.common_delete else R.string.common_apply)) }
            },
            dismissButton = { TextButton(onClick = { action = null }) { Text(stringResource(R.string.common_cancel)) } }
        )
        return
    }

    val currentPanel = panel ?: return
    val capabilities = remember(rows) { bulkCapabilities(rows.values.map { it.source }) }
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
                currentCategory = null, categoryType = categoryType, customCategories = loaded,
                onDismiss = { panel = null },
                onCategorySelected = { name ->
                    panel = null
                    if (name != null) action = BulkTransactionAction.Category(name)
                }
            )
        } else {
            AlertDialog(
                onDismissRequest = { panel = null },
                text = { Text(stringResource(if (failed) R.string.quick_transaction_load_failed else R.string.bulk_loading_categories)) },
                confirmButton = { TextButton(onClick = { panel = null }) { Text(stringResource(R.string.common_cancel)) } }
            )
        }
        return
    }

    fun choose(next: BulkTransactionAction) {
        panel = null
        action = next
    }
    AlertDialog(
        onDismissRequest = { panel = null },
        title = { Text(stringResource(R.string.bulk_selection_count, rows.size)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                BulkOption(R.string.bulk_select_all, true) {
                    panel = null
                    selection.selectAllVisible(visibleRows(null))
                }
                BulkOption(R.string.bulk_clear_all, rows.isNotEmpty()) {
                    panel = null
                    selection.clearChecked()
                }
                if (rows.isNotEmpty()) {
                    BulkOption(R.string.bulk_category, categoryType != null) { panel = BulkPanel.CATEGORIES }
                    if (categoryType == null) Text(stringResource(R.string.bulk_category_limit), style = MaterialTheme.typography.bodySmall)
                    BulkOption(R.string.bulk_fixed_on, capabilities.canSetFixed) { choose(BulkTransactionAction.Fixed(true)) }
                    BulkOption(R.string.bulk_fixed_off, capabilities.canSetFixed) { choose(BulkTransactionAction.Fixed(false)) }
                    BulkOption(R.string.bulk_stats_out, capabilities.canSetStats) { choose(BulkTransactionAction.StatsExcluded(true)) }
                    BulkOption(R.string.bulk_stats_in, capabilities.canSetStats) { choose(BulkTransactionAction.StatsExcluded(false)) }
                    if (!capabilities.canSetStats) Text(stringResource(R.string.bulk_stats_limit), style = MaterialTheme.typography.bodySmall)
                    BulkOption(R.string.common_delete, capabilities.canDelete) { choose(BulkTransactionAction.Delete) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { panel = null }) { Text(stringResource(R.string.common_cancel)) } }
    )
}

@Composable
private fun BulkOption(@StringRes label: Int, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(label))
    }
}

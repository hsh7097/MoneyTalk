package com.sanha.moneytalk.feature.history.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillSelection
import com.sanha.moneytalk.feature.splitbill.ui.selectedRows
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import com.sanha.moneytalk.feature.transactionactions.ui.TransactionQuickActionDialog
import com.sanha.moneytalk.feature.transactionactions.ui.TransactionQuickActionViewModel

@Composable
internal fun HistoryPaymentSelectionMenu(
    quickActions: TransactionQuickActionViewModel,
    selection: SplitBillSelection,
    currentPage: HistoryPageData?
) {
    TransactionQuickActionDialog(quickActions) { target ->
        currentPage.selectedRows(setOf(target))?.get(target)?.let(selection::toggle)
    }
    LaunchedEffect(currentPage, selection.isActive, selection.isSaving) {
        selection.refresh(currentPage.selectedRows(selection.rows.keys))
    }
}

internal fun HistoryPageData?.selectedRows(keys: Set<TransactionTarget>?) =
    this?.takeUnless { it.isLoading }?.let { page ->
        selectedRows(
            keys,
            page.transactionListItems.asSequence().filterIsInstance<TransactionListItem.ExpenseItem>().map { it.expense },
            page.transactionListItems.asSequence().filterIsInstance<TransactionListItem.IncomeItem>().map { it.income },
            page.returnedByPurchase
        )
    }

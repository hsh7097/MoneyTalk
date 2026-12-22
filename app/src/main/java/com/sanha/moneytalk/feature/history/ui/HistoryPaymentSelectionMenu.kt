package com.sanha.moneytalk.feature.history.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.sanha.moneytalk.feature.splitbill.model.toSplitBillExpense
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillSelection
import com.sanha.moneytalk.feature.splitbill.ui.selectPayment
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import com.sanha.moneytalk.feature.transactionactions.ui.TransactionQuickActionDialog
import com.sanha.moneytalk.feature.transactionactions.ui.TransactionQuickActionViewModel

@Composable
internal fun HistoryPaymentSelectionMenu(
    quickActions: TransactionQuickActionViewModel,
    selection: SplitBillSelection,
    currentPage: HistoryPageData?
) {
    val context = LocalContext.current
    TransactionQuickActionDialog(quickActions) { target ->
        val row = currentPage?.transactionListItems?.asSequence()
            ?.filterIsInstance<TransactionListItem.ExpenseItem>()
            ?.firstOrNull { target is TransactionTarget.Expense && it.expense.id == target.id }
        selection.selectPayment(context, row?.expense?.toSplitBillExpense(row.cardInfo.returnedAmount))
    }
    LaunchedEffect(currentPage, selection.isActive) {
        if (currentPage == null || currentPage.isLoading) selection.pageLoading()
        else {
            selection.refresh(
                currentPage.transactionListItems.asSequence().filterIsInstance<TransactionListItem.ExpenseItem>().map { it.expense },
                currentPage.returnedByPurchase
            )
        }
    }
}

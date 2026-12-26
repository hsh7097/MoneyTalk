package com.sanha.moneytalk.feature.transactionlist.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sanha.moneytalk.R
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import com.sanha.moneytalk.feature.transactionactions.ui.TransactionQuickActionDialog
import com.sanha.moneytalk.feature.transactionactions.ui.TransactionQuickActionViewModel
import com.sanha.moneytalk.core.ui.component.transaction.card.ExpenseTransactionCardInfo
import com.sanha.moneytalk.core.ui.component.transaction.card.IncomeTransactionCardInfo
import com.sanha.moneytalk.feature.splitbill.ui.SelectablePaymentCard
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillListHost
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillSelection
import com.sanha.moneytalk.feature.transactionactions.model.SelectedTransaction
import com.sanha.moneytalk.feature.transactionactions.ui.BulkTransactionMenu
import com.sanha.moneytalk.feature.splitbill.ui.selectedRows
import com.sanha.moneytalk.core.refund.isRefund
import com.sanha.moneytalk.feature.review.ReviewPeriod
import com.sanha.moneytalk.feature.review.TransactionReviewSheet
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditActivity

/**
 * 날짜별 거래 상세 목록 화면.
 *
 * 달력에서 특정 날짜 클릭 시 해당 날짜의 지출+수입 목록을 표시.
 * 아이템 클릭 시 TransactionEditActivity로 이동 (지출/수입 모두 편집 가능).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionDetailListScreen(
    onBack: () -> Unit,
    viewModel: TransactionDetailListViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val quickActions: TransactionQuickActionViewModel = hiltViewModel(key = "DateQuickActions")
    val selection = viewModel.splitBillSelection
    TransactionQuickActionDialog(
        quickActions,
        onSelect = if (uiState.fromSpendingAlert) null else { target ->
            uiState.selectedRows(setOf(target))?.get(target)?.let(selection::toggle)
        }
    )
    LaunchedEffect(uiState, selection.isActive, selection.isSaving) {
        selection.refresh(uiState.selectedRows(selection.rows.keys))
    }
    var review by remember(uiState.dateString) { mutableStateOf<ReviewPeriod?>(null) }
    review?.let { TransactionReviewSheet(period = it, onDismiss = { review = null }) }

    SplitBillListHost(
        selection, validateForShare = viewModel::validateSplitBillForShare,
        applySplit = {
            quickActions.applySplit(selection, it, viewModel.uiState.value.selectedRows(selection.rows.keys), viewModel::loadTransactions)
        },
        modifier = Modifier.windowInsetsPadding(WindowInsets.systemBars),
        selectionBar = {
            BulkTransactionMenu(selection, quickActions, { viewModel.uiState.value.selectedRows(it) }, viewModel::loadTransactions)
        }
    ) {
        TransactionDetailListContent(
            uiState = uiState,
            selection = selection,
            onBack = if (selection.isActive) selection::cancel else onBack,
            onLongClick = quickActions::open,
            onRefund = { id -> review = uiState.reviewPeriod?.copy(focusRefundId = id) }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TransactionDetailListContent(
    uiState: TransactionDetailListUiState,
    selection: SplitBillSelection,
    onBack: () -> Unit,
    onLongClick: (TransactionTarget) -> Unit,
    onRefund: (Long) -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // TopBar
        TopAppBar(
            title = {
                val group = uiState.spendingGroup
                Text(
                    text = when {
                        group != null -> stringResource(R.string.spending_alert_history_title, group)
                        uiState.fromSpendingAlert -> stringResource(R.string.spending_alert_locked_title)
                        else -> stringResource(R.string.transaction_list_title, uiState.monthStr, uiState.dayNum)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.action_back)
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                navigationIconContentColor = MaterialTheme.colorScheme.onSurface
            )
        )

        if (uiState.isLoading) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
            return
        }

        val hasTransactions = uiState.items.isNotEmpty()

        if (!hasTransactions) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.transaction_list_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            return
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item { Spacer(modifier = Modifier.height(4.dp)) }

            items(
                items = uiState.items,
                key = {
                    when (it) {
                        is TransactionDetailListItem.Expense -> "expense_${it.expense.id}"
                        is TransactionDetailListItem.Income -> "income_${it.income.id}"
                    }
                }
            ) { item ->
                when (item) {
                    is TransactionDetailListItem.Expense -> SelectablePaymentCard(
                        source = SelectedTransaction.Expense(item.expense),
                        selection = selection,
                        info = ExpenseTransactionCardInfo(
                            item.expense, uiState.returnedByPurchase[item.expense.smsId] ?: 0,
                            includeDate = uiState.fromSpendingAlert
                        ),
                        onLongClick = { onLongClick(TransactionTarget.Expense(item.expense.id)) },
                        onClick = {
                            TransactionEditActivity.open(context, expenseId = item.expense.id)
                        }
                    )
                    is TransactionDetailListItem.Income -> SelectablePaymentCard(
                        source = SelectedTransaction.Income(item.income),
                        selection = selection,
                        info = IncomeTransactionCardInfo(item.income, item.income.id in uiState.linkedRefundIds),
                        onLongClick = { onLongClick(TransactionTarget.Income(item.income.id)) },
                        onClick = {
                            if (item.income.isRefund) {
                                onRefund(item.income.id)
                            } else {
                                TransactionEditActivity.open(context, incomeId = item.income.id)
                            }
                        }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

private fun TransactionDetailListUiState.selectedRows(keys: Set<TransactionTarget>?) =
    if (isLoading || fromSpendingAlert) null else selectedRows(
        keys,
        items.asSequence().filterIsInstance<TransactionDetailListItem.Expense>().map { it.expense },
        items.asSequence().filterIsInstance<TransactionDetailListItem.Income>().map { it.income },
        returnedByPurchase
    )

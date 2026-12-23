package com.sanha.moneytalk.feature.transactionlist.ui

import androidx.compose.runtime.Stable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.review.ReviewPeriod
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import com.sanha.moneytalk.feature.splitbill.data.SplitBillSourceCheck
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillSelection
import javax.inject.Inject

private const val EXTRA_DATE = "extra_date"

@Stable
data class TransactionDetailListUiState(
    val isLoading: Boolean = true,
    val fromSpendingAlert: Boolean = false,
    val spendingGroup: String? = null,
    val dateString: String = "",
    val monthStr: String = "",
    val dayNum: Int = 0,
    val items: List<TransactionDetailListItem> = emptyList(),
    val reviewPeriod: ReviewPeriod? = null,
    val linkedRefundIds: Set<Long> = emptySet(),
    val returnedByPurchase: Map<String, Int> = emptyMap()
)

/**
 * 날짜별 거래 목록 ViewModel.
 *
 * 특정 날짜의 지출+수입 목록을 조회.
 * DataRefreshEvent 구독으로 다른 화면에서의 변경을 반영.
 */
@HiltViewModel
class TransactionDetailListViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val ownedCardRepository: OwnedCardRepository,
    private val smsExclusionRepository: SmsExclusionRepository,
    private val dataRefreshEvent: DataRefreshEvent
) : ViewModel() {

    internal val splitBillSelection = SplitBillSelection()
    private val splitBillSource = SplitBillSourceCheck(
        expenseRepository, incomeRepository, smsExclusionRepository, ownedCardRepository
    )

    internal suspend fun validateSplitBillForShare(): Boolean {
        val snapshot = splitBillSelection.expenses
        val latest = splitBillSource.read(snapshot.keys) {
            uiState.value.takeUnless { it.isLoading }?.items?.asSequence()
                ?.filterIsInstance<TransactionDetailListItem.Expense>()?.map { it.expense }
        }
        if (!splitBillSelection.isEditing || splitBillSelection.expenses !== snapshot) return false
        val verified = splitBillSelection.applyShareCheck(latest)
        if (!verified) loadTransactions()
        return verified
    }


    private val dateString: String =
        savedStateHandle[EXTRA_DATE] ?: ""
    private val filter = TransactionDetailFilter.fromSavedStateHandle(savedStateHandle)
    private val spendingIds: LongArray? = savedStateHandle[TransactionDetailListActivity.EXTRA_SPENDING_IDS]
    private val spendingHistory = spendingIds?.let { SpendingHistoryFilter.from(savedStateHandle) }

    private val _uiState = MutableStateFlow(
        TransactionDetailListUiState(fromSpendingAlert = spendingIds != null, spendingGroup = spendingHistory?.group)
    )
    val uiState: StateFlow<TransactionDetailListUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        parseDateAndLoad()
        observeRefreshEvents()
    }

    private fun parseDateAndLoad() {
        val parts = dateString.split("-")
        val monthStr = (parts.getOrNull(1)?.toIntOrNull() ?: 0).toString()
        val dayNum = parts.getOrNull(2)?.toIntOrNull() ?: 0

        _uiState.update {
            it.copy(dateString = dateString, monthStr = monthStr, dayNum = dayNum)
        }

        loadTransactions()
    }

    internal fun loadTransactions() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (spendingIds != null) {
                val visible = VisibleTransactions.load(smsExclusionRepository, ownedCardRepository)
                val expenses = visible.expenses(expenseRepository.getExpensesByIds(spendingIds.asList()))
                val returned = incomeRepository.returnedByPurchase(expenses, visible::incomes)
                val selected = if (spendingHistory == null) expenses else expenses.filter {
                    spendingHistory.includes(it, returned)
                }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        items = selected.map { row -> TransactionDetailListItem.Expense(row) },
                        returnedByPurchase = returned
                    )
                }
                return@launch
            }
            val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.KOREA)
            val date = try {
                dateFormat.parse(dateString)
            } catch (_: Exception) {
                null
            }

            if (date == null) {
                _uiState.update { it.copy(isLoading = false) }
                return@launch
            }

            val cal = Calendar.getInstance().apply { time = date }
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            val startTime = cal.timeInMillis

            cal.set(Calendar.HOUR_OF_DAY, 23)
            cal.set(Calendar.MINUTE, 59)
            cal.set(Calendar.SECOND, 59)
            cal.set(Calendar.MILLISECOND, 999)
            val endTime = cal.timeInMillis

            val excludedCardNames = ownedCardRepository.getExcludedCardNames()
            val exclusionKeywords = if (filter != null) {
                smsExclusionRepository.getAllKeywordStrings()
            } else {
                emptySet()
            }
            val visible = VisibleTransactions(exclusionKeywords, excludedCardNames)
            val expenses = expenseRepository.getExpensesByDateRangeOnce(startTime, endTime)
            val incomes = incomeRepository.getIncomesByDateRangeOnce(startTime, endTime)
            val ledger = incomeRepository.refundLedger(visible.incomes(incomes), visible::expenses)
            val returned = incomeRepository.returnedByPurchase(visible.expenses(expenses), visible::incomes)
            val items = TransactionDetailListFilters.buildItems(
                expenses, incomes, filter, exclusionKeywords, excludedCardNames, ledger
            )

            _uiState.update {
                it.copy(
                    isLoading = false,
                    items = items,
                    reviewPeriod = ReviewPeriod(startTime, endTime, allowScan = false),
                    linkedRefundIds = ledger.records.filter { it.isLinked }.map { it.refund.id }.toSet(),
                    returnedByPurchase = returned
                )
            }
        }
    }

    private fun observeRefreshEvents() {
        viewModelScope.launch {
            dataRefreshEvent.refreshEvent.collect {
                loadTransactions()
            }
        }
    }
}

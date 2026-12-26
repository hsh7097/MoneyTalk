package com.sanha.moneytalk.feature.chat.analysis

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.util.VisibleTransactions
import com.sanha.moneytalk.core.transfer.OwnTransferMatcher
import com.sanha.moneytalk.core.transfer.OwnTransferService
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

data class AnalysisState(
    val period: YearMonth = YearMonth.now(),
    val startDay: Int = 1,
    val current: LongRange = LongRange.EMPTY,
    val previous: LongRange = LongRange.EMPTY,
    val analysis: SpendingAnalysis? = null,
    val failed: Boolean = false,
    val transferCount: Int = 0
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AnalysisViewModel @Inject constructor(
    private val settings: SettingsDataStore,
    private val events: DataRefreshEvent,
    private val expenses: ExpenseRepository,
    private val incomes: IncomeRepository,
    private val transfers: OwnTransferService,
    private val cards: OwnedCardRepository,
    private val exclusions: SmsExclusionRepository
) : ViewModel() {
    private val reload = MutableStateFlow(0)

    val state = combine(
        settings.monthStartDayFlow.distinctUntilChanged(), reload,
        events.refreshEvent.onStart { emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED) }
    ) { day, _, _ -> day }
        .flatMapLatest { startDay ->
            val (year, month) = DateUtils.getEffectiveCurrentMonth(startDay)
            val period = YearMonth.of(year, month)
            val (currentRange, previousRange) = comparisonRanges(period, startDay, LocalDate.now())
            val visible = VisibleTransactions.load(exclusions, cards)
            val margin = OwnTransferMatcher.DATE_MARGIN_MS
            val window = currentRange.first - margin..currentRange.last + margin
            combine(
                expenses.getExpensesByDateRange(previousRange.first, window.last),
                incomes.getIncomesByDateRange(previousRange.first, window.last),
                transfers.observeDismissed()
            ) { payments, receipts, dismissed ->
                val rows = visible.incomes(receipts)
                val expenses = visible.expenses(payments)
                val result = SpendingAnalysis.build(expenses, rows, currentRange, previousRange)
                val review = transfers.review(
                    expenses.filter { it.dateTime in window }, rows.filter { it.dateTime in window },
                    currentRange, dismissed
                )
                AnalysisState(period, startDay, currentRange, previousRange, result, transferCount = review.pendingCount)
            }
        }
        .catch { emit(AnalysisState(failed = true)) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AnalysisState())

    fun refresh() = reload.update { it + 1 }
}

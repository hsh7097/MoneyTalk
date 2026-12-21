package com.sanha.moneytalk.feature.chat.analysis

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.refund.RefundLinkService
import com.sanha.moneytalk.core.refund.RefundRecord
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.core.transfer.OwnTransferMatcher
import com.sanha.moneytalk.core.transfer.OwnTransferService
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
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
    private val links: RefundLinkService,
    private val expenses: ExpenseRepository,
    private val incomes: IncomeRepository,
    private val transfers: OwnTransferService,
    private val cards: OwnedCardRepository,
    private val exclusions: SmsExclusionRepository
) : ViewModel() {
    private val reload = MutableStateFlow(0)
    private val notices = Channel<Int>(Channel.BUFFERED)
    val messages = notices.receiveAsFlow()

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
                val ledger = incomes.refundLedger(rows, visible::expenses)
                val result = SpendingAnalysis.build(expenses, rows, ledger, currentRange, previousRange)
                val review = transfers.review(
                    expenses.filter { it.dateTime in window }, rows.filter { it.dateTime in window },
                    currentRange, dismissed
                )
                AnalysisState(period, startDay, currentRange, previousRange, result, transferCount = review.pendingCount)
            }
        }
        .combine(settings.analysisIncludeRefundsFlow.distinctUntilChanged()) { original, include ->
            if (include) original else original.copy(analysis = original.analysis?.paymentsOnly())
        }
        .catch { emit(AnalysisState(failed = true)) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AnalysisState())

    fun refresh() = reload.update { it + 1 }

    fun includeRefunds(enabled: Boolean) {
        viewModelScope.launch {
            try {
                settings.saveAnalysisIncludeRefunds(enabled)
            } catch (_: IOException) {
                notices.send(R.string.analysis_payment_change_error)
            }
        }
    }

    fun changeRefundReview(record: RefundRecord) {
        viewModelScope.launch {
            try {
                val changed = links.setReviewDismissed(record.refund, !record.isDismissed)
                if (changed) events.emitSuspend(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
                notices.send(
                    when {
                        !changed -> R.string.review_changed
                        record.isDismissed -> R.string.review_show_message
                        else -> R.string.review_hidden_message
                    }
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                notices.send(R.string.review_error)
            }
        }
    }
}

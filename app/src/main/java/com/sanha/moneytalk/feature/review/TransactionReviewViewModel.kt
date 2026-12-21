package com.sanha.moneytalk.feature.review

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.refund.RefundChoice
import com.sanha.moneytalk.core.refund.RefundLedger
import com.sanha.moneytalk.core.refund.RefundLinkService
import com.sanha.moneytalk.core.refund.RefundPurchaseMatcher
import com.sanha.moneytalk.core.refund.RefundRecord
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.core.sms.SmsReviewItem
import com.sanha.moneytalk.core.sms.SmsReviewResult
import com.sanha.moneytalk.core.sms.SmsReviewService
import com.sanha.moneytalk.core.transfer.OwnTransferPair
import com.sanha.moneytalk.core.transfer.OwnTransferService
import com.sanha.moneytalk.core.transfer.TransferAction
import com.sanha.moneytalk.core.transfer.TransferReview
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class ReviewPeriod(
    val start: Long,
    val end: Long,
    val allowScan: Boolean,
    val focusRefundId: Long? = null,
    val refundsOnly: Boolean = false,
    val showDismissedRefunds: Boolean = false
) {
    companion object {
        fun forRefund(refund: IncomeEntity, startDay: Int): ReviewPeriod {
            val date = java.time.Instant.ofEpochMilli(refund.dateTime).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            val period = if (startDay > 1 && date.dayOfMonth >= startDay) date.plusMonths(1) else date
            return month(period.year, period.monthValue, startDay, allowScan = false, focus = refund.id)
                .copy(refundsOnly = true, showDismissedRefunds = refund.refundReviewDismissed)
        }

        fun month(year: Int, month: Int, startDay: Int, allowScan: Boolean, focus: Long? = null): ReviewPeriod {
            val (start, end) = DateUtils.getCustomMonthPeriod(year, month, startDay)
            return ReviewPeriod(start, end, allowScan, focus)
        }
    }
}

data class ReviewState(
    val busy: Boolean = true,
    val ledger: RefundLedger = RefundLedger(),
    val transfers: TransferReview = TransferReview(),
    val result: SmsReviewResult? = null,
    val permissionMissing: Boolean = false,
    val selected: RefundRecord? = null,
    val correction: IncomeEntity? = null,
    val choices: List<RefundChoice> = emptyList(),
    val manualStore: String? = null,
    val message: Int? = null
)

@HiltViewModel
class TransactionReviewViewModel @Inject constructor(
    private val incomes: IncomeRepository,
    private val expenses: ExpenseRepository,
    private val links: RefundLinkService,
    private val transfers: OwnTransferService,
    private val review: SmsReviewService,
    private val exclusions: SmsExclusionRepository,
    private val cards: OwnedCardRepository,
    private val events: DataRefreshEvent
) : ViewModel() {
    private val mutableState = MutableStateFlow(ReviewState())
    val state = mutableState.asStateFlow()
    private var operation: Job? = null
    private var period: ReviewPeriod? = null
    private var scanRequested = false

    fun open(range: ReviewPeriod) {
        clear()
        period = range
        scanRequested = range.allowScan && range.focusRefundId == null
        runOperation { load(range, range.focusRefundId) }
    }

    fun clear() {
        operation?.cancel()
        period = null
        mutableState.value = ReviewState()
    }

    fun scan() {
        val range = period ?: return
        if (!range.allowScan || state.value.busy) return
        scanRequested = true
        runOperation { load(range) }
    }

    fun select(record: RefundRecord?) {
        if (state.value.busy) return
        val base = state.value.copy(
            selected = record, choices = emptyList(), manualStore = null, correction = null, message = null
        )
        if (record == null) mutableState.value = base else runOperation { details(base, record) }
    }

    fun findStore(name: String) {
        val base = state.value
        val record = base.selected ?: return
        if (base.busy || base.manualStore == null || name.isBlank()) return
        runOperation { details(base.copy(message = null), record, name.trim()) }
    }

    fun link(choice: RefundChoice) = changeLink(R.string.review_linked) { links.link(it, choice) }
    fun unlink() = changeLink(R.string.review_unlinked) { links.unlink(it) }
    fun correct() = changeLink(R.string.review_corrected, keepSelected = true) { links.correct(it) }

    fun changeRefundReview(record: RefundRecord) {
        val range = period ?: return
        val before = state.value
        if (before.busy || record !in before.ledger.records) return
        runOperation {
            val ok = links.setReviewDismissed(record.refund, !record.isDismissed)
            if (ok) events.emitSuspend(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
            // 확인 표시만 바꿀 때마다 문자함 전체를 다시 읽지 않는다.
            val visible = VisibleTransactions.load(exclusions, cards)
            val rows = visible.incomes(incomes.refundsInPeriod(range.start, range.end))
            before.copy(
                busy = false, selected = null, correction = null, choices = emptyList(), manualStore = null,
                ledger = incomes.refundLedger(rows, visible::expenses),
                message = when {
                    !ok -> R.string.review_changed
                    record.isDismissed -> R.string.review_show_message
                    else -> R.string.review_hidden_message
                }
            )
        }
    }

    fun changeTransfer(pair: OwnTransferPair, action: TransferAction) {
        val range = period ?: return
        val before = state.value
        val displayed = when (action) {
            TransferAction.LINK, TransferAction.DISMISS -> before.transfers.candidates
            TransferAction.UNLINK -> before.transfers.linked
            TransferAction.SHOW_AGAIN -> before.transfers.dismissed
        }
        if (before.busy || pair !in displayed) return
        runOperation {
            val changed = transfers.apply(pair, action)
            if (!changed) return@runOperation load(range).copy(message = R.string.review_changed)
            if (action == TransferAction.LINK || action == TransferAction.UNLINK) {
                events.emitSuspend(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
            }
            // 문자함은 바뀌지 않았다. 이전 문자 대조 결과를 재사용한다.
            val visible = VisibleTransactions.load(exclusions, cards)
            before.copy(
                transfers = transfers.load(range.start..range.end, visible),
                message = when (action) {
                    TransferAction.LINK -> R.string.transfer_linked
                    TransferAction.UNLINK -> R.string.transfer_unlinked
                    TransferAction.DISMISS -> R.string.transfer_skipped
                    TransferAction.SHOW_AGAIN -> R.string.transfer_restored
                }
            )
        }
    }

    fun restore(item: SmsReviewItem) {
        val range = period ?: return
        if (state.value.busy || state.value.result?.items?.contains(item) != true) return
        runOperation {
            val ok = review.restore(item)
            load(range).copy(message = if (ok) R.string.review_restored else R.string.review_changed)
        }
    }

    private fun changeLink(
        success: Int,
        keepSelected: Boolean = false,
        action: suspend (IncomeEntity) -> Boolean
    ) {
        val range = period ?: return
        val row = state.value.selected?.refund ?: return
        if (state.value.busy) return
        runOperation {
            val ok = action(row)
            if (ok) events.emitSuspend(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
            load(range, row.id.takeIf { ok && keepSelected }).copy(
                message = if (ok) success else R.string.review_changed
            )
        }
    }

    private suspend fun load(range: ReviewPeriod, focus: Long? = null): ReviewState {
        val visible = VisibleTransactions.load(exclusions, cards)
        val rows = visible.incomes(incomes.refundsInPeriod(range.start, range.end))
        val ledger = incomes.refundLedger(rows, visible::expenses)
        val canRead = review.canRead()
        val scan = if (scanRequested && canRead) {
            try {
                review.scan(range.start, range.end)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                SmsReviewResult(emptyList(), false)
            }
        } else null
        val base = ReviewState(
            busy = false,
            ledger = ledger,
            transfers = if (range.refundsOnly) TransferReview() else transfers.load(range.start..range.end, visible),
            result = scan,
            permissionMissing = scanRequested && !review.canRead()
        )
        val record = ledger.records.firstOrNull { it.refund.id == focus } ?: return base
        return details(base, record)
    }

    private suspend fun details(base: ReviewState, record: RefundRecord, enteredStore: String = ""): ReviewState {
        val refund = record.refund
        val matcher = if (record.needsReview && refund.refundExpenseSmsId == null) {
            RefundPurchaseMatcher(refund, enteredStore)
        } else null
        val options = if (matcher?.canSearch == true) {
            val visible = VisibleTransactions.load(exclusions, cards)
            val rows = expenses.getExpensesByDateRangeOnce(0L, refund.dateTime)
            links.choices(refund, visible.expenses(rows), enteredStore)
        } else emptyList()
        return base.copy(
            selected = record, choices = options, correction = links.correction(refund),
            manualStore = enteredStore.takeIf { matcher?.requiresStore == true }
        )
    }

    private fun runOperation(block: suspend () -> ReviewState) {
        mutableState.value = state.value.copy(busy = true, message = null)
        operation = viewModelScope.launch {
            mutableState.value = try {
                withContext(Dispatchers.IO) { block() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                state.value.copy(busy = false, message = R.string.review_error)
            }
        }
    }
}

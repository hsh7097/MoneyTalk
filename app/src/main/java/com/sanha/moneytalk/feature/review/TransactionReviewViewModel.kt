package com.sanha.moneytalk.feature.review

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.util.VisibleTransactions
import com.sanha.moneytalk.core.sms.SmsReviewItem
import com.sanha.moneytalk.core.sms.SmsReviewResult
import com.sanha.moneytalk.core.sms.SmsReviewService
import com.sanha.moneytalk.core.transfer.OwnTransferPair
import com.sanha.moneytalk.core.transfer.OwnTransferService
import com.sanha.moneytalk.core.transfer.TransferAction
import com.sanha.moneytalk.core.transfer.TransferReview
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.core.util.DateUtils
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
) {
    companion object {
        fun month(year: Int, month: Int, startDay: Int, allowScan: Boolean): ReviewPeriod {
            val (start, end) = DateUtils.getCustomMonthPeriod(year, month, startDay)
            return ReviewPeriod(start, end, allowScan)
        }
    }
}

data class ReviewState(
    val busy: Boolean = true,
    val transfers: TransferReview = TransferReview(),
    val result: SmsReviewResult? = null,
    val permissionMissing: Boolean = false,
    val message: Int? = null
)

@HiltViewModel
class TransactionReviewViewModel @Inject constructor(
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
        scanRequested = range.allowScan
        runOperation { load(range) }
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

    private suspend fun load(range: ReviewPeriod): ReviewState {
        val visible = VisibleTransactions.load(exclusions, cards)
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
        return ReviewState(
            busy = false,
            transfers = transfers.load(range.start..range.end, visible),
            result = scan,
            permissionMissing = scanRequested && !review.canRead()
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

package com.sanha.moneytalk.core.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.ui.ClassificationState
import com.sanha.moneytalk.core.util.CardNameNormalizer
import com.sanha.moneytalk.core.util.CardVisibilityFilter
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.core.util.DateUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class SmsReviewKind { PAYMENT, INCOME, REFUND, PENDING, REJECTED, UNRESOLVED }

data class SmsReviewItem(
    val input: SmsInput,
    val kind: SmsReviewKind,
    val epoch: Long,
    val amount: Int = 0,
    val label: String = "",
    val transactionAt: Long = input.date,
    val payment: SmsParseResult? = null,
    val queued: Boolean = false
) {
    val canSave: Boolean get() = amount > 0 && kind in setOf(
        SmsReviewKind.PAYMENT, SmsReviewKind.INCOME, SmsReviewKind.REFUND
    )
}

data class SmsReviewResult(
    val items: List<SmsReviewItem>,
    val smsReadSucceeded: Boolean
)

/** 명시적으로 선택한 기간만 기기에서 대조한다. 원격 분석과 마지막 동기화 시각을 건드리지 않는다. */
class SmsReviewService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val reader: SmsReaderV2,
    private val preFilter: SmsPreFilter,
    private val incomeFilter: SmsIncomeFilter,
    private val matcher: SmsRegexRuleMatcher,
    private val writer: SmsIngestionWriter,
    private val instant: SmsInstantProcessor,
    private val exclusions: SmsExclusionRepository,
    private val cards: OwnedCardRepository,
    private val queue: SmsFallbackQueue,
    private val classification: ClassificationState,
    private val events: DataRefreshEvent
) {
    fun canRead(): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    suspend fun scan(start: Long, end: Long): SmsReviewResult = withContext(Dispatchers.IO) {
        if (!canRead()) throw SecurityException()
        val epoch = classification.captureRegistrationEpoch() ?: return@withContext SmsReviewResult(emptyList(), false)
        val result = reader.readAllMessagesByDateRange(context.contentResolver, start, end)
        val keywords = exclusions.getAllKeywordStrings()
        val hidden = cards.getExcludedCardNames()
        val filtered = preFilter.filter(result.messages).filter { sms ->
            keywords.none { sms.body.contains(it, ignoreCase = true) } && !DeletedSmsTracker.isDeleted(sms.id)
        }
        val snapshot = writer.buildExistingSmsSnapshot(filtered, start to end)
        val newItems = writer.readAndFilterSms(filtered, emptyMap(), snapshot, preview = true)
        val pending = queue.pending().mapTo(mutableSetOf()) { it.id }
        val candidates = mutableListOf<SmsReviewItem>()
        val payments = mutableListOf<SmsInput>()
        val known = snapshot.incomes.groupByTo(mutableMapOf()) { it.amount }
        for (sms in newItems) {
            currentCoroutineContext().ensureActive()
            val (type, reason) = incomeFilter.classify(sms.body, sms.address)
            when (type) {
                SmsType.PAYMENT -> payments += sms
                SmsType.INCOME -> {
                    val amount = SmsIncomeParser.extractIncomeAmount(sms.body)
                    if (amount <= 0) continue
                    val incomeType = SmsIncomeParser.extractIncomeType(sms.body)
                    val source = SmsIncomeParser.extractIncomeSource(sms.body)
                    val date = DateUtils.parseDateTime(SmsIncomeParser.extractDateTime(sms.body, sms.date))
                    val parsed = IncomeEntity(
                        smsId = sms.id, amount = amount, type = incomeType, source = source,
                        description = incomeType, isRecurring = false, dateTime = date,
                        originalSms = sms.body, senderAddress = SmsFilter.normalizeAddress(sms.address)
                    )
                    val sameAmount = known.getOrPut(amount) { mutableListOf() }
                    val sameDeposit = DepositDedupe.find(parsed, sameAmount)
                    if (sameDeposit != null) {
                        sameAmount.remove(sameDeposit)
                        continue
                    }
                    val duplicate = sameAmount.firstOrNull { RefundIncomeSemanticDedupe.isPotentialDuplicate(parsed, it) }
                    if (duplicate != null) {
                        // 화면을 열기만 해서는 영구 출처 연결을 남기지 않는다. 이번 대조에서만 짝을 소진한다.
                        if (SmsFilter.bankSender(parsed.senderAddress) != SmsFilter.bankSender(duplicate.senderAddress)) {
                            sameAmount.remove(duplicate)
                        }
                        continue
                    }
                    sameAmount += parsed
                    val kind = if (incomeType == "환불") SmsReviewKind.REFUND else SmsReviewKind.INCOME
                    candidates += SmsReviewItem(sms, kind, epoch, amount, source, date)
                }
                SmsType.SKIP -> {
                    if (!isSupportedBank(sms)) continue
                    val kind = when (reason) {
                        "refundPending" -> SmsReviewKind.PENDING
                        "refundRejected" -> SmsReviewKind.REJECTED
                        "refundAmountUnknown" -> SmsReviewKind.UNRESOLVED
                        else -> continue
                    }
                    candidates += SmsReviewItem(sms, kind, epoch)
                }
            }
        }
        val parsed = matcher.previewPaymentCandidates(payments)
        for (payment in KbCheckCardPayments.reviewCandidates(parsed.matched, snapshot.expensesBySmsId.values)) {
            val sms = payment.input
            val card = CardNameNormalizer.normalizeWithFallback(payment.analysis.cardName, sms.body)
            if (CardVisibilityFilter.isExcluded(card, hidden)) continue
            candidates += SmsReviewItem(
                sms, SmsReviewKind.PAYMENT, epoch, payment.analysis.amount, payment.analysis.storeName,
                DateUtils.parseDateTime(payment.analysis.dateTime), payment
            )
        }
        parsed.unmatched.filter { it.id in pending || isSupportedBank(it) }.forEach {
            candidates += SmsReviewItem(it, SmsReviewKind.UNRESOLVED, epoch, queued = it.id in pending)
        }
        SmsReviewResult(
            candidates.sortedWith(compareByDescending<SmsReviewItem> { it.canSave }.thenByDescending { it.input.date }),
            result.inboxReadSucceeded
        )
    }

    /** 저장 직전 재조회로 원문 삭제, 차단 변경, 동시 동기화, 초기화 이후의 복원을 막는다. */
    suspend fun restore(item: SmsReviewItem): Boolean = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()[Job] ?: return@withContext false
        if (!item.canSave || !classification.tryRegisterJob(job, item.epoch)) return@withContext false
        val input = item.input
        val receivedAt = input.providerReceivedAt ?: input.date
        val check = scan(receivedAt - 1000, receivedAt + 1000)
        if (check.items.none { it == item } || !classification.isRegistrationEpochCurrent(item.epoch)) {
            return@withContext false
        }
        val generation = queue.generation()
        val result = instant.processAndSave(
            input.address, input.body, input.date, showUserNotification = false, reviewedPayment = item.payment
        )
        if (result !is SmsInstantProcessor.Result.Expense && result !is SmsInstantProcessor.Result.Income) {
            return@withContext false
        }
        if (result is SmsInstantProcessor.Result.Expense) {
            cards.registerCardsFromSync(listOf(result.entity.cardName))
        }
        queue.complete(input.id, generation)
        events.emitSuspend(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
        true
    }

    private fun isSupportedBank(input: SmsInput): Boolean =
        SmsFilter.bankSender(input.address) != null
}

package com.sanha.moneytalk.core.refund

import androidx.room.withTransaction
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.sms.RefundSmsPolicy
import com.sanha.moneytalk.core.sms.SmsIncomeParser
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import javax.inject.Inject

data class RefundChoice(
    val purchase: ExpenseEntity,
    val remaining: Int,
    val matchesIssuer: Boolean,
    val manualStore: String? = null
)

/** 연결은 명시적인 선택으로만 생성하며, 확인 화면을 열고 난 뒤의 변경도 다시 검증한다. */
class RefundLinkService @Inject constructor(
    private val database: AppDatabase,
    private val incomes: IncomeRepository
) {
    suspend fun choices(
        refund: IncomeEntity,
        purchases: List<ExpenseEntity>,
        enteredStore: String? = null
    ): List<RefundChoice> {
        if (refund.refundReviewDismissed || refund.refundExpenseSmsId != null) return emptyList()
        val matcher = RefundPurchaseMatcher(refund, enteredStore)
        if (!matcher.canSearch) return emptyList()
        val candidates = purchases.filter { it.spendingAmount >= refund.amount && matcher.matchesStore(it) }
        val totals = RefundLedger.totalsByPurchase(incomes.refundsForExpenses(candidates.map { it.smsId }))
        return candidates.mapNotNull { purchase ->
            val returned = totals[purchase.smsId] ?: 0L
            if (!RefundLedger.canApply(refund, purchase, returned)) return@mapNotNull null
            matcher.choice(purchase, purchase.spendingAmount - returned.toInt())
        }.sortedWith(
            compareByDescending<RefundChoice> { it.remaining == refund.amount }
                .thenByDescending { it.purchase.dateTime }
                .thenByDescending { it.purchase.id }
        )
    }

    suspend fun link(expected: IncomeEntity, choice: RefundChoice): Boolean = database.withTransaction {
        val current = database.incomeDao().getIncomeById(expected.id) ?: return@withTransaction false
        if (current != expected) return@withTransaction false
        val purchase = database.expenseDao().getExpenseById(choice.purchase.id) ?: return@withTransaction false
        if (purchase != choice.purchase) return@withTransaction false
        val latest = choices(current, listOf(purchase), choice.manualStore).singleOrNull()
        if (latest != choice) return@withTransaction false
        database.incomeDao().setRefundLink(current.id, purchase.smsId) == 1
    }

    suspend fun setReviewDismissed(expected: IncomeEntity, dismissed: Boolean): Boolean = database.withTransaction {
        val dao = database.incomeDao()
        val current = dao.getIncomeById(expected.id) ?: return@withTransaction false
        if (current != expected || current.refundExpenseSmsId != null || current.transferPeerSmsId != null ||
            current.refundStatus != RefundSmsPolicy.Status.CONFIRMED || current.refundReviewDismissed == dismissed
        ) return@withTransaction false
        dao.updateRow(current.copy(refundReviewDismissed = dismissed))
        true
    }

    suspend fun unlink(expected: IncomeEntity): Boolean = database.withTransaction {
        val current = database.incomeDao().getIncomeById(expected.id) ?: return@withTransaction false
        if (current != expected || current.refundExpenseSmsId == null) return@withTransaction false
        database.incomeDao().setRefundLink(current.id, null) == 1
    }

    /** 과거 파싱 오류는 기존 금액을 조용히 바꾸지 않고 확인 가능한 수정안으로 제시한다. */
    fun correction(row: IncomeEntity): IncomeEntity? {
        val text = row.originalSms ?: return null
        if (!row.isRefund || row.refundReviewDismissed || row.refundExpenseSmsId != null ||
            RefundSmsPolicy.status(text) != RefundSmsPolicy.Status.CONFIRMED
        ) return null
        val amount = SmsIncomeParser.extractIncomeAmount(text)
        if (amount <= 0) return null
        val date = if ("이용건" in text) {
            val received = row.smsId?.substringBeforeLast('_')?.substringAfterLast('_')?.toLongOrNull()
            DateUtils.parseDateTime(SmsIncomeParser.extractDateTime(text, received ?: row.dateTime))
        } else row.dateTime
        return row.copy(amount = amount, dateTime = date).takeIf { it != row }
    }

    suspend fun correct(expected: IncomeEntity): Boolean = database.withTransaction {
        val corrected = correction(expected) ?: return@withTransaction false
        if (database.incomeDao().getIncomeById(expected.id) != expected) return@withTransaction false
        database.incomeDao().update(corrected)
        true
    }
}

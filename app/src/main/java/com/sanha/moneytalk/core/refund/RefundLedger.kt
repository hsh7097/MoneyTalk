package com.sanha.moneytalk.core.refund

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.database.entity.isIncludedInExpenseStats
import com.sanha.moneytalk.core.sms.RefundSmsPolicy
import com.sanha.moneytalk.core.sms.SmsIncomeParser

/** 입금과 같은 저장 경로를 쓰되, 환불은 소득에 포함하지 않는다. */
val IncomeEntity.isRefund: Boolean get() = type == "환불"

/** 과거에 상호를 비워 둔 환불도 원문에서 표시용으로 보완한다. 저장된 값을 변경하지 않는다. */
val IncomeEntity.refundMerchant: String
    get() = source.takeUnless { it.isBlank() || it == type }
        ?: originalSms?.let(SmsIncomeParser::extractIncomeSource).orEmpty()

val IncomeEntity.isEarnedIncome: Boolean get() = !isRefund && transferPeerSmsId == null

fun Iterable<IncomeEntity>.earnedIncome(): Int = sumOf { if (it.isEarnedIncome) it.amount else 0 }

val IncomeEntity.refundStatus: RefundSmsPolicy.Status
    get() {
        if (!isRefund) return RefundSmsPolicy.Status.NONE
        // 취소 안내 대신 입금 문자가 정본이 되었거나 직접 입력한 환불도 있다.
        return when (val status = RefundSmsPolicy.status(originalSms.orEmpty())) {
            RefundSmsPolicy.Status.NONE -> RefundSmsPolicy.Status.CONFIRMED
            else -> status
        }
    }

data class RefundRecord(val refund: IncomeEntity, val purchase: ExpenseEntity?) {
    val isLinked get() = purchase != null
    val isConfirmed get() = refund.refundStatus == RefundSmsPolicy.Status.CONFIRMED
    val isDismissed get() = !isLinked && refund.refundReviewDismissed && isConfirmed
    val needsReview get() = !isLinked && !refund.refundReviewDismissed && isConfirmed
    val canDismiss get() = needsReview && refund.refundExpenseSmsId == null && refund.transferPeerSmsId == null
}

data class RefundLedger(val records: List<RefundRecord> = emptyList()) {
    val linkedAmount get() = records.sumOf { if (it.isLinked) it.refund.amount else 0 }
    val reviewCount get() = records.count { it.needsReview }
    val dismissedCount get() = records.count { it.isDismissed }

    fun reviewItems(dismissed: Boolean): List<RefundRecord> =
        records.filter { if (dismissed) it.isDismissed else it.needsReview }

    /** 통계 계산 전용. 원거래 금액, 날짜 및 DB 행은 수정하지 않는다. */
    fun adjustments(): List<ExpenseEntity> = records.mapNotNull { record ->
        record.purchase?.copy(amount = -record.refund.amount, dateTime = record.refund.dateTime, split = null)
    }

    companion object {
        fun reconcile(
            rows: List<IncomeEntity>,
            purchases: List<ExpenseEntity>,
            allLinkedRefunds: List<IncomeEntity>
        ): RefundLedger {
            val totals = totalsByPurchase(allLinkedRefunds)
            val byKey = purchases.associateBy { it.smsId }
            return RefundLedger(rows.filter { it.isRefund }.map { row ->
                val original = byKey[row.refundExpenseSmsId]?.takeIf { purchase ->
                    val total = totals[purchase.smsId] ?: return@takeIf false
                    canApply(row, purchase, total - row.amount)
                }
                RefundRecord(row, original)
            })
        }

        fun totalsByPurchase(rows: List<IncomeEntity>): Map<String, Long> = rows
            .filter { !it.refundExpenseSmsId.isNullOrBlank() && it.refundStatus == RefundSmsPolicy.Status.CONFIRMED }
            .groupBy { it.refundExpenseSmsId.orEmpty() }
            .mapValues { (_, items) -> items.sumOf { it.amount.toLong() } }

        fun canApply(refund: IncomeEntity, purchase: ExpenseEntity, alreadyReturned: Long): Boolean =
            refund.transferPeerSmsId == null && refund.refundStatus == RefundSmsPolicy.Status.CONFIRMED &&
                refund.amount > 0 &&
                purchase.smsId.isNotBlank() && purchase.isIncludedInExpenseStats() &&
                purchase.transactionType == "EXPENSE" && purchase.dateTime <= refund.dateTime &&
                alreadyReturned >= 0 && refund.amount + alreadyReturned <= purchase.spendingAmount.toLong()
    }
}

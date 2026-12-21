package com.sanha.moneytalk.feature.home.recurring

import com.sanha.moneytalk.core.recurring.FixedChargePattern

/** 묶음은 표시 전용이다. 행 ID와 월별 납부 횟수는 각각 유지한다. */
internal data class PaymentGroup(
    val payments: List<RecurringPayment>,
    val insurer: String?,
    val matchedCount: Int = 0
) {
    val first get() = payments.first()
    val total = payments.sumOf { it.amount }
    val paidCount = payments.count { it.status == PaymentStatus.PAID }
    val bundleKey = if (insurer != null && payments.size > 1) {
        "$insurer:${FixedChargePattern.normalized(first.cardName)}"
    } else null
}

private data class InsuranceKey(val stem: String, val card: String)

private fun RecurringPayment.insuranceKey(): InsuranceKey? =
    FixedChargePattern.insuranceStem(storeName)?.let { InsuranceKey(it, FixedChargePattern.normalized(cardName)) }

internal fun RecurringExpensePeriod.groupPayments(rows: List<RecurringPayment>): List<PaymentGroup> {
    val previous = previousPaid.filter { it.status == PaymentStatus.PAID }.groupBy { it.insuranceKey() }
    val groups = rows.groupBy { it.insuranceKey() }
    return rows.mapNotNull { payment ->
        val key = payment.insuranceKey() ?: return@mapNotNull PaymentGroup(listOf(payment), null)
        val group = groups.getValue(key)
        if (group.first().sourceExpenseId != payment.sourceExpenseId) return@mapNotNull null
        val counts = previous[key].orEmpty().groupingBy { it.amount }.eachCount()
        val matches = group.filter { it.status == PaymentStatus.PAID }.groupingBy { it.amount }.eachCount()
            .entries.sumOf { (amount, count) -> minOf(counts[amount] ?: 0, count) }
        PaymentGroup(group, key.stem, matches)
    }
}

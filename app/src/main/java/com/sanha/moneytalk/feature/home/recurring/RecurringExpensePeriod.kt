package com.sanha.moneytalk.feature.home.recurring

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** 회계월 기준. 납부 내역은 결제 원금, 남은 내역은 반복 결제의 추정치다. */
data class RecurringExpensePeriod(
    val start: LocalDate,
    val endInclusive: LocalDate,
    val payments: List<RecurringPayment>,
    val comparison: RecurringPaidComparison? = null,
    val previousPaid: List<RecurringPayment> = emptyList()
) {
    val paid = payments.filter { it.status == PaymentStatus.PAID }
    val remaining = payments.filter { it.status == PaymentStatus.EXPECTED }
    val unconfirmed = payments.filter { it.status == PaymentStatus.CHECK }
    val counted = remaining + paid
    val paidAmount = paid.sumOf { it.amount }
    val remainingAmount = remaining.sumOf { it.amount }
    val totalAmount = paidAmount + remainingAmount
}

enum class PaymentStatus { PAID, EXPECTED, CHECK }

data class RecurringPayment(
    val sourceExpenseId: Long,
    val storeName: String,
    val cardName: String,
    val category: String,
    val date: LocalDate,
    val amount: Long,
    val status: PaymentStatus,
    /** 원거래의 고정 설정을 바꾸지 않고 이번 화면에서만 연결한 이전 고정 거래처. */
    val matchedFrom: String? = null,
    val isVariableAmount: Boolean = false
)

/** 예상액 없이, 두 회계월에 모두 존재하는 같은 일수의 납부 원금만 비교한다. */
data class RecurringPaidComparison(
    val previous: PaidWindow,
    val current: PaidWindow
) {
    val change = current.amount - previous.amount

    companion object {
        internal fun calculate(
            paid: List<RecurringPayment>,
            previousStart: LocalDate,
            start: LocalDate,
            through: LocalDate
        ): RecurringPaidComparison? {
            val days = minOf(
                ChronoUnit.DAYS.between(previousStart, start),
                ChronoUnit.DAYS.between(start, through) + 1
            )
            if (days <= 0) return null
            fun window(first: LocalDate): PaidWindow {
                val last = first.plusDays(days - 1)
                return PaidWindow(first, last, paid.filter { it.date in first..last }.sumOf { it.amount })
            }
            return RecurringPaidComparison(window(previousStart), window(start))
        }
    }
}

data class PaidWindow(val start: LocalDate, val endInclusive: LocalDate, val amount: Long)

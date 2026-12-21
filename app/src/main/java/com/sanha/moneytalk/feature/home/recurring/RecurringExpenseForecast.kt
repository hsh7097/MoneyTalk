package com.sanha.moneytalk.feature.home.recurring

import java.time.LocalDate

/** 실제 거래를 만들거나 예산에서 차감하지 않는, 과거 고정 지출의 다음 결제 예상. */
data class RecurringExpenseForecast(
    val asOfDate: LocalDate,
    val untilDate: LocalDate,
    val items: List<RecurringExpenseForecastItem>,
    val period: RecurringExpensePeriod
) {
    val totalExpectedAmount = items.sumOf { it.expectedAmount }
    val variableCount = items.count { it.isVariableAmount }
    val variableAmount = items.sumOf { if (it.isVariableAmount) it.expectedAmount else 0L }
}

data class RecurringExpenseForecastItem(
    val sourceExpenseId: Long,
    val storeName: String,
    val cardName: String,
    val category: String,
    val expectedDate: LocalDate,
    val expectedAmount: Long,
    val lastPaymentDate: LocalDate,
    val observedMonthCount: Int,
    val isVariableAmount: Boolean = false
)

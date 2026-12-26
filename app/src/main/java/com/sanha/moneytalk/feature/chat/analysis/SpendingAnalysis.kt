package com.sanha.moneytalk.feature.chat.analysis

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.database.entity.isIncludedInExpenseStats
import com.sanha.moneytalk.core.database.entity.isIncludedInTransferIncomeStats
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.database.entity.earnedIncome

/** 원본을 가리키는 근거 행. 차감 행을 별도 지출로 저장하거나 편집하지 않는다. */
data class SpendingEntry(val payment: ExpenseEntity) {
    val amount get() = payment.spendingAmount.toLong()
    val date get() = payment.dateTime
}

data class CategoryChange(
    val category: String,
    val currentRows: List<SpendingEntry>,
    val previousRows: List<SpendingEntry>
) {
    val total = currentRows.sumOf { it.amount }
    val previous = previousRows.sumOf { it.amount }
    val change get() = total - previous
}

data class SpendingAnalysis(
    val current: List<SpendingEntry>,
    val previous: List<SpendingEntry>,
    val income: Long,
    val hasPrevious: Boolean = previous.isNotEmpty(),
) {
    val total = current.sumOf { it.amount }
    val previousTotal = previous.sumOf { it.amount }
    val delta = total - previousTotal
    val unclassified = current.filter { it.payment.category == Category.UNCLASSIFIED.displayName }
    val duplicates = current
        .groupBy { row ->
            val item = row.payment
            listOf(item.dateTime, item.amount, item.cardName, item.storeName.lowercase().replace(" ", ""))
        }.values.filter { it.size > 1 }
    // 지난달에만 결제한 항목도 이번 달 0원으로 비교해야 전체 증감과 일치한다.
    private val periods = run {
        val before = previous.groupBy { it.payment.category }
        val now = current.groupBy { it.payment.category }
        (now.keys + before.keys).map { name ->
            CategoryChange(name, now[name].orEmpty(), before[name].orEmpty())
        }
    }
    val categories = periods.filter { it.currentRows.isNotEmpty() }.sortedByDescending { it.total }
    val changes = periods.filter { it.change != 0L }
        .sortedByDescending { kotlin.math.abs(it.change) }

    companion object {
        fun build(
            expenses: List<ExpenseEntity>,
            incomes: List<IncomeEntity>,
            currentRange: LongRange,
            previousRange: LongRange
        ): SpendingAnalysis {
            val entries = expenses.filter { it.isIncludedInExpenseStats() }.map { SpendingEntry(it) }
            val rows = entries.sortedByDescending { it.date }
            val earned = incomes.filter { it.dateTime in currentRange }.earnedIncome()
            val deposits = expenses.filter {
                it.dateTime in currentRange && it.isIncludedInTransferIncomeStats()
            }.sumOf { it.amount.toLong() }
            return SpendingAnalysis(
                current = rows.filter { it.date in currentRange },
                previous = rows.filter { it.date in previousRange },
                income = earned + deposits
            )
        }
    }
}

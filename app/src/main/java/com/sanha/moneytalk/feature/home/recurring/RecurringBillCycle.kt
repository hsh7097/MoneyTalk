package com.sanha.moneytalk.feature.home.recurring

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.isIncludedInExpenseStats
import com.sanha.moneytalk.core.recurring.FixedChargePattern
import com.sanha.moneytalk.core.recurring.FixedChargePattern.Kind
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/** 납부일은 원거래 그대로 두고, 예상 주기를 찾을 때만 청구일을 보정한다. */
internal data class DatedExpense(
    val expense: ExpenseEntity,
    val date: LocalDate,
    val cycleDate: LocalDate = date
) {
    val isForecastEvidence: Boolean get() = expense.isFixed && expense.spendingAmount > 0 &&
        expense.transactionType == "EXPENSE" && expense.isIncludedInExpenseStats() && expense.category.isNotBlank()
}

internal data class BillingName(
    val stem: String,
    val monthOffset: Int,
    val prefix: Boolean,
    val kind: Kind
)

private val leadingMonth = Regex("""([0-9]{2})([^0-9]{2,})""")
private val trailingMonth = Regex("""([^0-9]{2,})([0-9]{2})""")
private val mobileNumber = Regex("""01[016789][0-9]{7,8}""")

/** 같은 결제수단 안에서만 비교한다. 번호의 일부를 임의로 잘라 다른 회선과 합치지 않는다. */
internal fun monthlyNames(rows: List<DatedExpense>): Map<Long, BillingName> {
    val candidates = mutableMapOf<BillingName, MutableList<DatedExpense>>()
    for (row in rows) {
        val name = row.expense.storeName
        if (name.none(Char::isDigit)) continue
        val patterns = FixedChargePattern.choices(name, row.date)
        val kind = patterns.firstOrNull()?.kind ?: continue
        if (kind == Kind.INSURANCE) continue
        // 월 표시가 없는 완전한 휴대폰 번호의 끝 두 자리는 청구월로 해석하지 않는다.
        if (kind == Kind.TELECOM && patterns.any { it.monthOffset == null } &&
            mobileNumber.matches(name.filter(Char::isDigit))
        ) continue
        val recognized = patterns.filter { it.monthOffset != null }
        if (recognized.isNotEmpty()) {
            for (pattern in recognized) {
                val key = BillingName(pattern.key, requireNotNull(pattern.monthOffset), false, pattern.kind)
                candidates.getOrPut(key) { mutableListOf() }.add(row)
            }
        } else {
            val key = numberedMonth(name, row.date) ?: continue
            candidates.getOrPut(key) { mutableListOf() }.add(row)
        }
    }
    val resolved = mutableMapOf<Long, MutableList<BillingName>>()
    for ((key, entries) in candidates) {
        val months = entries.filter { it.isForecastEvidence }.map { YearMonth.from(it.date) }.toSet()
        // 월 표시가 없는 일반 문구는 세 달 연속 앞/뒤 숫자만 바뀌어야 인정한다.
        val required = if (key.kind == Kind.OTHER) 3 else 2
        if (months.none { last -> (1 until required).all { last.minusMonths(it.toLong()) in months } }) continue
        for (entry in entries) resolved.getOrPut(entry.expense.id) { mutableListOf() }.add(key)
    }
    // 월 코드 해석이 여럿이면 회선 번호를 가장 많이 보존하는 해석을 우선한다.
    return resolved.mapValues { (_, keys) -> keys.maxBy { it.stem.length } }
}

private fun numberedMonth(store: String, date: LocalDate): BillingName? {
    val name = store.trim().lowercase().trimEnd('_', '-')
    val leading = leadingMonth.matchEntire(name)
    val match = leading ?: trailingMonth.matchEntire(name) ?: return null
    val stem = match.groupValues[if (leading != null) 2 else 1]
    if (stem.none(Char::isLetter)) return null
    val month = match.groupValues[if (leading != null) 1 else 2].toInt()
    val offset = (-1..1).firstOrNull { date.minusMonths(it.toLong()).monthValue == month } ?: return null
    return BillingName(stem, offset, leading != null, Kind.OTHER)
}

internal fun DatedExpense.billKind(): Kind? =
    FixedChargePattern.choices(expense.storeName, date).firstOrNull()?.kind

/** 관리비가 주말 말일 뒤 첫 월요일에 빠져나온 경우만 앞뒤 말일 기록과 대조한다. */
internal fun managementCycles(rows: List<DatedExpense>): List<DatedExpense> {
    val fixedDates = rows.filter { it.isForecastEvidence }.map { it.date }
    val monthEnds = fixedDates.filter { it.dayOfMonth == it.lengthOfMonth() }
    if (monthEnds.isEmpty()) return rows
    return rows.map { row ->
        val day = row.date
        if (day.dayOfMonth > 2 || day.dayOfWeek != DayOfWeek.MONDAY) return@map row
        val end = day.withDayOfMonth(1).minusDays(1)
        val previous = YearMonth.from(end)
        if (fixedDates.any { YearMonth.from(it) == previous } ||
            monthEnds.none { it == previous.minusMonths(1).atEndOfMonth() || it == previous.plusMonths(1).atEndOfMonth() }
        ) row else row.copy(cycleDate = end)
    }
}

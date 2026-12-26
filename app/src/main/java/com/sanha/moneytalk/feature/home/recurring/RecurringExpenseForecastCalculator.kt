package com.sanha.moneytalk.feature.home.recurring

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.isIncludedInExpenseStats
import com.sanha.moneytalk.core.model.TransferDirection
import com.sanha.moneytalk.core.recurring.FixedChargePattern
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

/**
 * 표시 가능한 거래에서 앞으로 30일의 미리보기와 현재 회계월의 납부 현황을 함께 계산한다.
 *
 * 최근 두 달의 고정 결제를 우선하고 앞선 기록도 일치할 때만 세 달을 근거로 표시한다.
 * 카드와 거래처별로 결제대행 표기 차이를 정리하되 금액만으로 사용처를 연결하지 않는다.
 * 호출부가 카드/문구 표시 필터와 coverage 안내를 담당하며 이 계산기는 저장소를 변경하지 않는다.
 */
object RecurringExpenseForecastCalculator {
    private const val FORECAST_DAYS = 30L
    private const val LOOKBACK_MONTHS = 6L
    private const val MAX_EVIDENCE_MONTHS = 3
    private const val MAX_DAY_VARIATION = 3
    private val whitespace = Regex("\\s+")
    private val gatewaySuffix = Regex("""[ _-]+(?:kg)?(?:inicis|이니시스)$""")

    fun calculate(
        expenses: List<ExpenseEntity>,
        now: Instant,
        zoneId: ZoneId,
        period: ClosedRange<LocalDate>? = null,
        previousStart: LocalDate? = null
    ): RecurringExpenseForecast {
        val today = now.atZone(zoneId).toLocalDate()
        val untilDate = today.plusDays(FORECAST_DAYS)
        val currentMonth = YearMonth.from(today)
        val firstDate = currentMonth.minusMonths(LOOKBACK_MONTHS - 1).atDay(1)
        val nowMillis = now.toEpochMilli()

        val range = period ?: (currentMonth.atDay(1)..currentMonth.atEndOfMonth())
        val before = previousStart ?: range.start.minusMonths(1)
        val history = expenses.asSequence()
            .filter { it.id > 0L && it.dateTime <= nowMillis }
            .distinctBy { it.id }
            .map { DatedExpense(it, Instant.ofEpochMilli(it.dateTime).atZone(zoneId).toLocalDate()) }
            .filter { it.date >= firstDate && it.date <= today }
            .toList()
        // 비고정/통계 제외도 먼저 묶는다. 실제 결제의 표기가 바뀌어도 이전 예상을 남기지 않는다.
        val groups = history.groupBy { normalize(it.expense.cardName) }
            .filterKeys { it.isNotBlank() }
            .values.flatMap { seriesForCard(it) }
        val matches = mutableMapOf<Long, String>()
        groups.forEach { (records, ambiguous) ->
            if (ambiguous || records.count { it.expense.isFixed } < 2) return@forEach
            records.groupBy { YearMonth.from(it.date) }.forEach month@{ (month, rows) ->
                val (expense, date) = rows.singleOrNull() ?: return@month
                if (date < before || expense.isFixed || expense.transactionType != "EXPENSE" ||
                    !expense.isIncludedInExpenseStats()
                ) return@month
                // 직전까지의 실제 고정 기록만 근거로 사용한다. 추정끼리 연결하지 않는다.
                val prior = records.filter { it.date < month.atDay(1) }
                val due = forecast(prior, date, date) ?: return@month
                if (expense.spendingAmount.toLong() == due.expectedAmount &&
                    normalize(expense.category) == normalize(due.category)
                ) matches[expense.id] = due.storeName
            }
        }
        val predicted = groups
            .mapNotNull { series -> forecast(series.rows, range.start, maxOf(untilDate, range.endInclusive)) }
            .sortedWith(
                compareBy<RecurringExpenseForecastItem> { it.expectedDate }
                    .thenBy { it.storeName }
                    .thenBy { it.cardName }
                    .thenBy { it.sourceExpenseId }
            )

        val paid = history.filter { (expense, date) ->
            date in before..range.endInclusive && (expense.isFixed || expense.id in matches) &&
                expense.spendingAmount > 0 && expense.isIncludedInExpenseStats() &&
                (expense.transactionType == "EXPENSE" || (expense.transactionType == "TRANSFER" &&
                    expense.transferDirection == TransferDirection.WITHDRAWAL.dbValue))
        }.sortedByDescending { it.expense.dateTime }.map { (expense, date) ->
            RecurringPayment(
                expense.id, expense.storeName, expense.cardName, expense.category, date,
                expense.spendingAmount.toLong(), PaymentStatus.PAID, matchedFrom = matches[expense.id]
            )
        }
        val estimates = predicted.filter { it.expectedDate in range && it.lastPaymentDate < range.start }
            .map { item ->
                RecurringPayment(
                    item.sourceExpenseId, item.storeName, item.cardName, item.category, item.expectedDate,
                    item.expectedAmount, if (item.expectedDate < today) PaymentStatus.CHECK else PaymentStatus.EXPECTED,
                    isVariableAmount = item.isVariableAmount
                )
            }
        return RecurringExpenseForecast(
            today, untilDate, predicted.filter { it.expectedDate in today..untilDate },
            RecurringExpensePeriod(
                range.start, range.endInclusive, estimates + paid.filter { it.date in range },
                RecurringPaidComparison.calculate(paid, before, range.start, minOf(today, range.endInclusive)),
                previousPaid = paid.filter { it.date < range.start }
            )
        )
    }

    private fun seriesForCard(rows: List<DatedExpense>): List<Series> {
        if (rows.count { it.expense.isFixed } < 2) return emptyList()
        val names = monthlyNames(rows)
        return rows.groupBy { row ->
            val name = row.expense.storeName
            val billing = names[row.expense.id]
            StoreKey(billing?.stem ?: FixedChargePattern.insuranceStem(name) ?: merchantKey(name), billing)
        }.filterKeys { it.name.isNotBlank() }.flatMap { (key, charges) ->
            when {
                charges.count { it.expense.isFixed } < 2 -> emptyList()
                FixedChargePattern.insuranceStem(key.name) != null -> insuranceSeries(charges)
                charges.first().billKind() == FixedChargePattern.Kind.MANAGEMENT -> listOf(Series(managementCycles(charges)))
                else -> listOf(Series(charges))
            }
        }
    }

    // 보험사 뒤의 접수번호가 바뀌어도 같은 보험료끼리만 대응한다. 같은 금액의
    // 계약이 두 개라면 이번 달의 결제 하나는 그중 한 자리만 차지한다.
    private fun insuranceSeries(rows: List<DatedExpense>): List<Series> =
        rows.groupBy { it.expense.spendingAmount }.values.flatMap { amountRows ->
            val months = amountRows.groupBy { YearMonth.from(it.date) }.values.map { month ->
                month.sortedWith(compareByDescending<DatedExpense> { it.expense.isFixed }
                    .thenBy { it.expense.dateTime }.thenBy { it.expense.id })
            }
            val count = months.maxOf { it.size }
            if (count > 1) {
                // 같은 금액의 납부일이 여러 개면 월별 결제 순서보다 날짜를 우선한다.
                val days = months.maxBy { it.size }.map { it.date.dayOfMonth }.toSet()
                if (days.size == count && months.all { month ->
                        month.all { it.date.dayOfMonth in days } && month.distinctBy { it.date }.size == month.size
                    }
                ) {
                    return@flatMap amountRows.groupBy { it.date.dayOfMonth }.values.map { Series(it) }
                }
            }
            (0 until count).map { index ->
                Series(months.mapNotNull { it.getOrNull(index) }, ambiguous = count > 1)
            }
        }

    private fun forecast(
        records: List<DatedExpense>,
        fromDate: LocalDate,
        untilDate: LocalDate
    ): RecurringExpenseForecastItem? {
        val byMonth = records.groupBy { YearMonth.from(it.cycleDate) }
        val months = byMonth.entries.filter { month -> month.value.any { it.expense.isFixed } }
            .sortedByDescending { it.key }
            .take(MAX_EVIDENCE_MONTHS)
        if (months.size < 2) return null
        val evidence = mutableListOf<DatedExpense>()
        for ((month, rows) in months) {
            if (month != months.first().key.minusMonths(evidence.size.toLong())) break
            // 다른 금액의 일반 결제는 분리한다. 같은 금액이 겹치면 임의로 하나를 고르지 않는다.
            val entry = rows.singleOrNull { it.expense.isFixed } ?: break
            val expense = entry.expense
            if (!entry.isForecastEvidence || rows.count { it.expense.spendingAmount == expense.spendingAmount } > 1) break
            val recent = evidence.firstOrNull()
            if (recent != null) {
                if (normalize(recent.expense.category) != normalize(expense.category)) break
                if (expense.spendingAmount != recent.expense.spendingAmount && !recent.acceptsVariableAmount()) break
                if (anchorDay(evidence + entry) == null) break
            }
            evidence.add(entry)
        }
        if (evidence.size < 2) return null
        val anchorDay = anchorDay(evidence) ?: return null
        val nextMonth = months.first().key.plusMonths(1)
        val expectedDate = nextMonth.atDay(anchorDay.coerceAtMost(nextMonth.lengthOfMonth()))
        // 이번 주기가 지났는데 기록이 없으면 다음 달로 임의 이월하지 않는다.
        if (expectedDate < fromDate || expectedDate > untilDate) return null

        val latest = evidence.first()
        // 다음 청구월 초의 별도 일반 결제는 정액 예상을 지우지 않는다. 결제일 근처나
        // 같은 금액, 변동 요금은 이미 납부했을 수 있으므로 중복으로 예상하지 않는다.
        val otherPayments = byMonth[nextMonth].orEmpty()
        if (otherPayments.isNotEmpty() && latest.acceptsVariableAmount()) return null
        for ((expense, date) in otherPayments) {
            if (expense.spendingAmount == latest.expense.spendingAmount || expense.transactionType != "EXPENSE" ||
                !expense.isIncludedInExpenseStats() || expense.spendingAmount <= 0 ||
                date >= expectedDate.minusDays(MAX_DAY_VARIATION.toLong())
            ) return null
        }
        return RecurringExpenseForecastItem(
            sourceExpenseId = latest.expense.id,
            storeName = latest.expense.storeName.trim(),
            cardName = latest.expense.cardName.trim(),
            category = latest.expense.category.trim(),
            expectedDate = expectedDate,
            expectedAmount = latest.expense.spendingAmount.toLong(),
            lastPaymentDate = latest.date,
            observedMonthCount = evidence.size,
            isVariableAmount = evidence.any { it.expense.spendingAmount != latest.expense.spendingAmount }
        )
    }

    private fun anchorDay(rows: List<DatedExpense>): Int? {
        if (rows.all { it.cycleDate.dayOfMonth == it.cycleDate.lengthOfMonth() }) return 31
        val days = rows.map { it.cycleDate.dayOfMonth }
        return days.max().takeIf { it - days.min() <= MAX_DAY_VARIATION }
    }

    private fun DatedExpense.acceptsVariableAmount(): Boolean = when (billKind()) {
        FixedChargePattern.Kind.MANAGEMENT, FixedChargePattern.Kind.TELECOM -> true
        else -> false
    }

    private fun normalize(value: String): String =
        value.trim().replace(whitespace, " ").lowercase(Locale.ROOT)

    // 검색용 부분 일치나 포괄적인 브랜드 별칭은 다른 상품까지 합칠 수 있어 쓰지 않는다.
    private fun merchantKey(value: String): String {
        val name = normalize(value).trimEnd('_', '-', ' ').replace(gatewaySuffix, "")
        return when (name) {
            "netflix.com", "넷플릭스" -> "netflix"
            else -> name
        }
    }

    private data class StoreKey(val name: String, val billing: BillingName?)
    private data class Series(val rows: List<DatedExpense>, val ambiguous: Boolean = false)
}

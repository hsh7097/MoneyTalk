package com.sanha.moneytalk.feature.chat.analysis

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.refund.RefundLedger
import com.sanha.moneytalk.core.refund.RefundRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Test

class SpendingComparisonTest {
    private val current = 1_000L..1_499L
    private val previous = 0L..499L

    private fun payment(time: Long, category: String, amount: Int) = ExpenseEntity(
        amount = amount, category = category, storeName = "테스트 가게", cardName = "카카오뱅크",
        dateTime = time, originalSms = "", smsId = "test-$time"
    )

    private fun returned(purchase: ExpenseEntity, time: Long, amount: Int) = RefundRecord(
        IncomeEntity(
            type = "환불", description = "테스트 환불", isRecurring = false,
            dateTime = time, amount = amount, refundExpenseSmsId = purchase.smsId
        ), purchase
    )

    private fun build(payments: List<ExpenseEntity>, vararg refunds: RefundRecord) =
        SpendingAnalysis.build(payments, refunds.map { it.refund }, RefundLedger(refunds.toList()), current, previous)

    @Test
    fun endOfFebruaryDoesNotAppearInBothPeriodsForLateStartDays() {
        for (year in listOf(2024, 2026)) {
            for (start in 29..31) {
                val (now, before) = comparisonRanges(YearMonth.of(year, 3), start, LocalDate.of(year, 3, start - 1))
                assertTrue(before.last < now.first)
                assertEquals(YearMonth.of(year, 2).atEndOfMonth(), localDay(now.first))
                // 1월 29일부터 29일만 비교할 때는 2월 26일까지다. 30·31일은 2월 말 경계가 먼저 온다.
                val lastDay = if (start == 29) 26 else if (year == 2024) 28 else 27
                assertEquals(LocalDate.of(year, 2, lastDay), localDay(before.last))
                assertTrue(before.calendarDays() <= now.calendarDays())
                val data = SpendingAnalysis.build(
                    listOf(payment(now.first, "식비", 18_000)), emptyList(), RefundLedger(), now, before
                )
                assertEquals(18_000L, data.total)
                assertEquals(0L, data.previousTotal)
            }
        }
    }

    @Test
    fun previousPeriodIsLimitedToElapsedDaysAndEndsBeforeNewPeriod() {
        val (jan, dec) = comparisonRanges(YearMonth.of(2026, 1), 1, LocalDate.of(2026, 1, 15))
        assertEquals(15L, jan.calendarDays())
        assertEquals(LocalDate.of(2025, 12, 15), localDay(dec.last))
        val (mar, feb) = comparisonRanges(YearMonth.of(2026, 3), 1, LocalDate.of(2026, 3, 31))
        assertEquals(31L, mar.calendarDays())
        assertEquals(28L, feb.calendarDays())
        assertEquals(mar.first - 1, feb.last)
    }

    @Test
    fun bothDirectionsAndPreviousOnlyCategoryExplainEntireDifference() {
        val data = build(
            listOf(
                payment(0, "식비", 156_000), payment(1_000, "식비", 118_000),
                payment(499, "문화생활", 20_000), payment(1_499, "교통", 10_000),
                payment(500, "지난달 뒷부분", 80_000), payment(1_500, "내일", 90_000),
                payment(1_100, "제외", 10_000).copy(isExcludedFromStats = true)
            )
        )
        assertEquals(listOf(-38_000L, -20_000L, 10_000L), data.changes.map { it.change })
        assertEquals(-48_000L, data.delta)
        assertEquals(data.delta, data.changes.sumOf { it.change })
        assertEquals(0L, data.changes.single { it.category == "문화생활" }.total)
        assertEquals(listOf("식비", "교통"), data.categories.map { it.category })
        assertFalse(data.refundEffect)
    }

    @Test
    fun bothMonthsUseTheSameBasisAndSourceIsIntact() {
        val a = payment(0, "쇼핑", 54_000)
        val b = payment(1_000, "쇼핑", 54_000)
        val data = build(listOf(a, b), returned(a, 400, 10_000), returned(b, 1_300, 48_000))
        assertTrue(data.refundOnlyChange)
        assertEquals(-38_000L, data.delta)
        val gross = data.paymentsOnly()
        assertEquals(54_000L, gross.previousTotal)
        assertEquals(54_000L, gross.total)
        assertEquals(0L, gross.changes.single().change)
        assertTrue((gross.current + gross.previous).all { it.refund == null })
        assertFalse(gross.refundOnlyChange)
        assertEquals(6_000L, data.total)
        assertEquals(44_000L, data.previousTotal)
        assertEquals(48_000, gross.ledger.linkedAmount)
        assertEquals(0L, data.income)
        assertEquals(data.ledger, gross.ledger)
    }

    @Test
    fun previousRefundOnlyKeepsPeriodAvailabilityAndUsesRefundDate() {
        val old = payment(-100, "반품", 24_000)
        val data = build(listOf(old), returned(old, 200, 12_000), returned(old, 1_100, 4_000))
        assertEquals(8_000L, data.delta)
        assertTrue(data.refundOnlyChange)
        val gross = data.paymentsOnly()
        assertEquals(0L, gross.delta)
        assertTrue(gross.hasPrevious)
        assertTrue(gross.current.isEmpty() && gross.previous.isEmpty())
        assertFalse(build(listOf(payment(1_000, "교통", 500))).hasPrevious)
    }

    @Test
    fun equalTotalsMayHaveOpposingChangesAndLargeSumsStayLong() {
        val max = Int.MAX_VALUE
        val data = build(listOf(
            payment(10, "1", max), payment(20, "1", max),
            payment(1_010, "2", max), payment(1_020, "1", max)
        ))
        assertEquals(2L * max, data.total)
        assertEquals(0L, data.delta)
        assertEquals(2, data.changes.size)
        assertEquals(0L, data.changes.sumOf { it.change })
    }
}

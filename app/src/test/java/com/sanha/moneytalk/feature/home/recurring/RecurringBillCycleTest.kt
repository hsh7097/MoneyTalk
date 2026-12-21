package com.sanha.moneytalk.feature.home.recurring

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecurringBillCycleTest {
    private val zone = ZoneId.of("Asia/Seoul")

    private fun charge(id: Long, date: String, name: String, amount: Int = 21_000) = ExpenseEntity(
        id = id, storeName = name, amount = amount, category = "생활", cardName = "예시카드",
        dateTime = LocalDate.parse(date).atTime(10, 0).atZone(zone).toInstant().toEpochMilli(),
        isFixed = true, originalSms = "", smsId = "fixture-$id", createdAt = 0L
    )

    private fun forecast(rows: List<ExpenseEntity>, today: String = "2026-12-16"): RecurringExpenseForecast {
        val date = LocalDate.parse(today)
        val start = date.withDayOfMonth(19).let { if (it > date) it.minusMonths(1) else it }
        return RecurringExpenseForecastCalculator.calculate(
            rows, date.atTime(18, 0).atZone(zone).toInstant(), zone,
            start..start.plusMonths(1).minusDays(1), start.minusMonths(1)
        )
    }

    @Test
    fun olderGapOrChangedOlderBillDoesNotInvalidateTwoLatestFixedCharges() {
        val latest = listOf(charge(2, "2026-10-26", "배움학원"), charge(3, "2026-11-26", "배움학원"))
        val old = charge(1, "2026-09-26", "배움학원")
        for (earlier in listOf(
            charge(1, "2026-08-26", "배움학원"), old.copy(amount = 30_000), old.copy(isFixed = false),
            old.copy(isExcludedFromStats = true), old.copy(category = "교육"), charge(1, "2026-09-17", "배움학원")
        )) {
            val item = forecast(latest + earlier).items.single()
            assertEquals(2, item.observedMonthCount)
            assertEquals(3L, item.sourceExpenseId)
            assertFalse(item.isVariableAmount)
        }
        assertTrue(forecast(latest + charge(4, "2026-12-16", "배움학원").copy(isFixed = false)).items.isEmpty())
        assertTrue(forecast(latest.map { it.copy(transferPeerSmsId = "peer") }).items.isEmpty())
    }

    @Test
    fun differentAmountOrdinaryPurchasesDoNotHideFixedChargeButSameAmountIsAmbiguous() {
        val fixed = listOf(
            charge(1, "2026-09-21", "빛은행"), charge(2, "2026-10-21", "빛은행"), charge(3, "2026-11-20", "빛은행")
        )
        val small = charge(4, "2026-10-22", "빛은행", 500).copy(isFixed = false)
        val result = forecast((fixed + small).reversed())
        assertEquals(21_000L, result.totalExpectedAmount)
        assertEquals(3, result.items.single().observedMonthCount)
        assertEquals(21_000L, result.period.paidAmount)
        assertTrue(result.period.remaining.isEmpty())
        assertTrue(forecast(fixed + small.copy(amount = 21_000)).items.isEmpty())
        assertTrue(forecast(fixed + small.copy(isFixed = true)).items.isEmpty())
    }

    @Test
    fun earlyUnrelatedPurchaseDoesNotCancelThisMonthsEstimate() {
        val fixed = listOf(charge(1, "2026-10-21", "빛은행"), charge(2, "2026-11-20", "빛은행"))
        val early = charge(3, "2026-12-03", "빛은행", 500).copy(isFixed = false)
        assertEquals(21_000L, forecast(fixed + early).totalExpectedAmount)
        assertTrue(forecast(fixed + early.copy(amount = 21_000)).items.isEmpty())
        assertTrue(forecast(fixed + early.copy(isExcludedFromStats = true)).items.isEmpty())
        assertTrue(forecast(fixed + early.copy(isFixed = true)).items.isEmpty())
        val close = charge(3, "2026-12-18", "빛은행", 500).copy(isFixed = false)
        assertTrue(forecast(fixed + close, "2026-12-19").items.isEmpty())
        assertTrue(forecast((fixed + early).map { it.copy(storeName = "빛 관리비") }).items.isEmpty())
    }

    @Test
    fun rotatingMonthAtEitherEndNeedsThreeCoherentMonthsAndRespectsYearBoundary() {
        val start = listOf(
            charge(1, "2026-10-01", "09이용료"), charge(2, "2026-11-02", "10이용료"),
            charge(3, "2026-12-01", "11이용료")
        )
        val end = listOf(
            charge(4, "2026-10-23", "교습소11"), charge(5, "2026-11-23", "교습소12"),
            charge(6, "2026-12-23", "교습소01")
        )
        val result = forecast(start + end, "2026-12-26")
        assertEquals(listOf(3L, 6L), result.items.map { it.sourceExpenseId })
        assertEquals(42_000L, result.totalExpectedAmount)
        assertTrue(forecast(start.takeLast(2)).items.isEmpty())
        assertTrue(forecast(start.takeLast(2) + start.first().copy(isExcludedFromStats = true)).items.isEmpty())
        assertTrue(forecast(start.takeLast(2) + start.first().copy(transferPeerSmsId = "peer")).items.isEmpty())
        assertTrue(forecast(start.dropLast(1) + start.last().copy(storeName = "12이용료")).items.isEmpty())
        assertTrue(forecast(start.dropLast(1) + start.last().copy(cardName = "다른카드")).items.isEmpty())
        assertTrue(forecast(start.map { it.copy(storeName = "계약1234" + it.storeName.take(2)) }).items.isEmpty())
    }

    @Test
    fun bareMobileNumbersThatEndInMonthDigitsAreDifferentLines() {
        val oct = charge(1, "2026-10-22", "KT01000000010")
        val nov = charge(2, "2026-11-22", "KT01000000011")
        assertTrue(forecast(listOf(oct, nov)).items.isEmpty())
        assertEquals(21_000L, forecast(listOf(oct, nov.copy(storeName = oct.storeName))).totalExpectedAmount)
        val sameLine = listOf(oct.copy(storeName = "KT0100000000010"), nov.copy(storeName = "KT0100000000011"))
        assertEquals(21_000L, forecast(sameLine).totalExpectedAmount)
    }

    @Test
    fun separatePhoneLinesAndLabelOnlyVariableFeesWithTheirLatestAmount() {
        fun line(baseId: Long, line: String, last: Int) = listOf(
            charge(baseId, "2026-09-21", "KT${line}09"),
            charge(baseId + 1, "2026-10-21", "KT${line}10"),
            charge(baseId + 2, "2026-11-23", "KT${line}11", last)
        )
        val rows = line(1, "00001234", 21_000) + line(4, "00001235", 22_000) + line(7, "통신요금", 19_000)
        val result = forecast(rows)
        assertEquals(setOf(3L, 6L, 9L), result.items.map { it.sourceExpenseId }.toSet())
        assertEquals(62_000L, result.totalExpectedAmount)
        assertEquals(41_000L, result.variableAmount)
        assertEquals(2, result.variableCount)
        assertFalse(result.items.first { it.sourceExpenseId == 3L }.isVariableAmount)
        val missing = line(1, "00001234", 21_000).take(1) + line(4, "00001235", 21_000).drop(1)
        assertTrue(forecast(missing).items.none { it.sourceExpenseId == 6L && it.observedMonthCount == 3 })
        assertTrue(forecast(rows.map { it.copy(isFixed = false) }).items.isEmpty())
    }

    @Test
    fun weekendManagementBillUsesBillingMonthOnlyForForecastAndKeepsActualPaymentDates() {
        val bills = listOf(
            charge(1, "2026-09-30", "한빛 관리비", 110_000),
            charge(2, "2026-11-02", "한빛 관리비", 120_000),
            charge(3, "2026-11-30", "한빛 관리비", 115_000)
        )
        val result = forecast(bills)
        val next = result.items.single()
        assertEquals(LocalDate.of(2026, 12, 31), next.expectedDate)
        assertEquals(LocalDate.of(2026, 11, 30), next.lastPaymentDate)
        assertEquals(3, next.observedMonthCount)
        assertEquals(115_000L, result.variableAmount)
        assertEquals(115_000L, result.period.paidAmount)
        assertEquals(LocalDate.of(2026, 11, 2), result.period.previousPaid.single().date)
        val december = forecast(bills, "2026-12-23")
        assertTrue(december.period.remaining.single().isVariableAmount)
        assertEquals(115_000L, december.period.remainingAmount)
        val posted = forecast(bills + charge(4, "2026-12-31", "한빛 관리비", 116_000), "2026-12-31")
        assertEquals(116_000L, posted.period.paidAmount)
        assertTrue(posted.period.remaining.isEmpty())
        assertTrue(forecast(bills + charge(4, "2026-10-31", "한빛 관리비")).items.isEmpty())
        assertTrue(forecast(bills.map { it.copy(storeName = "영상 구독") }).items.isEmpty())
    }
}

package com.sanha.moneytalk.core.recurring

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.feature.home.recurring.RecurringExpenseForecastCalculator
import com.sanha.moneytalk.feature.home.recurring.groupPayments
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecurringSuggestionsTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val now = LocalDate.of(2026, 12, 16).atTime(12, 0).atZone(zone).toInstant()

    private fun row(month: Int, id: Long, store: String, amount: Int = 31_000, day: Int = 6) = ExpenseEntity(
        id = id, storeName = store, cardName = "테스트카드", amount = amount, category = Category.ETC.displayName,
        dateTime = LocalDate.of(2026, month, day).atTime(9, 0).atZone(zone).toInstant().toEpochMilli(),
        originalSms = "", smsId = "example-$id"
    )

    private fun find(rows: List<ExpenseEntity>) = RecurringSuggestions.find(rows, now, zone)
    private fun bills(store: String) = (10..12).map { row(it, it.toLong(), store) }

    @Test
    fun threeConsecutiveChargesAreRequiredAndNoRecordIsAutomaticallyWritten() {
        val bills = bills("한빛관리비")
        assertTrue(find(bills.take(2)).isEmpty())
        assertTrue(find(bills.drop(1) + row(9, 1, "한빛관리비")).isEmpty())
        val candidate = find(bills + bills).single()
        assertEquals(setOf(10L, 11L, 12L), candidate.pendingIds)
        assertTrue(bills.none { it.isFixed })
        assertTrue(find(bills.map { it.copy(isFixed = true) }).isEmpty())
    }

    @Test
    fun ktKeepsSubscriberDropsMonthAndNeverSendsOrDisplaysTheNumber() {
        val a = (10..12).map { row(it, it.toLong(), "KT 010-0000-1234 " + it + "월", 10_000 + it) }
        val b = (10..12).map { row(it, 100L + it, "KT01000005678" + it, 40_000 + it) }
        val result = find(a + b)
        assertEquals(2, result.size)
        val first = result.single { it.rule.label.endsWith("1234") }
        val second = result.single { it.rule.label.endsWith("5678") }
        assertTrue(first.rule.key != second.rule.key)
        assertFalse(first.toString().contains("01000001234"))
        assertTrue(result.all { it.reviewName == null && it.rule.amount == null })
        assertTrue(first.rule.matches(a.last(), LocalDate.of(2026, 12, 6)))
        assertFalse(first.rule.matches(b.last(), LocalDate.of(2026, 12, 6)))
        assertFalse(first.rule.matches(a.last().copy(cardName = "다른카드"), LocalDate.of(2026, 12, 6)))
        assertFalse(first.rule.matches(a.last(), LocalDate.of(2026, 12, 12)))
    }

    @Test
    fun zeroPaddedMonthsShortAccountAndYearBoundaryAreHandledLocally() {
        val rows = (10..12).map { row(it, it.toLong(), "KT00001234" + (it - 1).toString().padStart(2, '0')) }
        val rule = find(rows).single().rule
        assertTrue(rule.label.endsWith("1234"))
        assertTrue(rule.matches(rows.last().copy(storeName = "KT0000123412"), LocalDate.of(2027, 1, 6)))
        assertFalse(rule.matches(rows.last().copy(storeName = "KT0000123512"), LocalDate.of(2027, 1, 6)))
        val short = find((10..12).map { row(it, it.toLong(), "KT통신요금$it") }).single()
        assertEquals("KT통신요금", short.rule.label)
    }

    @Test
    fun variableBillsAndSkTelecomAreKeptButRoutineShoppingAndFuelAreNot() {
        for (name in listOf("관리비", "SK텔레콤", "SK브로드밴드", "도시가스", "KT", "쿠팡와우")) {
            val charges = bills(name).map { it.copy(amount = 20_000 + it.id.toInt()) }
            assertEquals(name, 1, find(charges).size)
            assertEquals(null, find(charges).single().reviewName)
        }
        for (name in listOf("쿠팡", "쿠팡이츠", "카페", "SK에너지", "SK 주유소", "kt알파쇼핑")) {
            assertTrue(name, find(bills(name)).isEmpty())
        }
    }

    @Test
    fun onlyOnePaymentPerMonthAndCorrectDirectionCanQualify() {
        val rows = bills("강변아파트관리비")
        val last = rows.last()
        val withdrawn = rows.map { it.copy(transactionType = "TRANSFER", transferDirection = "WITHDRAWAL") }
        assertEquals(1, find(withdrawn).size)
        assertTrue(find(withdrawn.map { it.copy(transferDirection = "DEPOSIT") }).isEmpty())
        assertTrue(find(withdrawn.map { it.copy(transferPeerSmsId = "linked") }).isEmpty())
        assertTrue(find(rows + last.copy(id = 91)).isEmpty())
        for (bad in listOf(last.copy(amount = 0), last.copy(isExcludedFromStats = true),
            last.copy(cardName = "새카드"), row(12, 13, last.storeName, day = 13))) {
            assertTrue(find(rows.take(2) + bad).isEmpty())
        }
    }

    @Test
    fun actualMonthEndsAndWeekendCarryDoNotAllowArbitraryDateDrift() {
        assertEquals(31, FixedChargePattern.billingDay(listOf("2026-02-28", "2026-03-31", "2026-04-30").map(LocalDate::parse)))
        assertEquals(6, FixedChargePattern.billingDay(listOf("2026-10-06", "2026-11-06", "2026-12-07").map(LocalDate::parse)))
        assertEquals(null, FixedChargePattern.billingDay(listOf("2026-10-07", "2026-11-06", "2026-12-06").map(LocalDate::parse)))
    }

    @Test
    fun sameInsurerDifferentPricesStayIndependentAndOnePaymentCannotSettleTwo() {
        val insurance = (10..12).flatMap {
            listOf(row(it, it.toLong(), "삼성화" + (10000 + it), 30_000), row(it, 20L + it, "삼성화재" + (20000 + it), 50_000))
        }
        val result = find(insurance)
        assertEquals(listOf(30_000, 50_000), result.map { it.latest.amount }.sorted())
        assertTrue(result.all { it.rule.label == "삼성화" && it.reviewName == null })
        val posted = insurance.dropLast(1).map { it.copy(isFixed = true) }
        val summary = RecurringExpenseForecastCalculator.calculate(posted, now, zone).period
        assertEquals(30_000L, summary.paidAmount)
        assertEquals(50_000L, summary.unconfirmed.single().amount)
        val paidBoth = RecurringExpenseForecastCalculator.calculate(insurance.map { it.copy(isFixed = true) }, now, zone).period
        val combined = paidBoth.groupPayments(paidBoth.counted).single()
        assertEquals(2, combined.paidCount)
        assertEquals(2, combined.matchedCount)
        assertEquals(80_000L, combined.total)
        assertEquals(2, combined.payments.map { it.sourceExpenseId }.distinct().size)
        val repeated = posted.map { it.copy(amount = 30_000) }
        val onePaid = RecurringExpenseForecastCalculator.calculate(repeated, now, zone).period
        assertEquals(1, onePaid.paid.size)
        assertEquals(1, onePaid.unconfirmed.size)
        assertEquals(30_000L, onePaid.totalAmount)
        assertTrue(find(insurance.map { it.copy(amount = 30_000) }).isEmpty())
    }

    @Test
    fun latestPaymentAlreadyFixedDoesNotPromptForOldTransactions() {
        val rows = bills("강변 관리비")
        assertTrue(find(rows.dropLast(1) + rows.last().copy(isFixed = true)).isEmpty())
        assertEquals(setOf(12L), find(rows.map { it.copy(isFixed = it.id != 12L) }).single().pendingIds)
    }

    @Test
    fun equalPremiumsOnDifferentDaysKeepTheUnpaidSlotOnItsActualDay() {
        val prior = (10..11).flatMap {
            listOf(row(it, it.toLong(), "삼성화0001", day = 3), row(it, 100L + it, "삼성화0002", day = 12))
        }.map { it.copy(isFixed = true) }
        val second = row(12, 112, "삼성화재12345", day = 12)
        val result = RecurringExpenseForecastCalculator.calculate(prior + second, now, zone).period
        assertEquals(112L, result.paid.single().sourceExpenseId)
        assertEquals("삼성화0002", result.paid.single().matchedFrom)
        assertEquals(3, result.unconfirmed.single().date.dayOfMonth)
        assertEquals(31_000L, result.totalAmount)
        assertFalse(second.isFixed)
        val two = result.copy(payments = result.paid + result.paid.single().copy(sourceExpenseId = 200L),
            previousPaid = result.previousPaid.take(1))
        assertEquals(1, two.groupPayments(two.counted).single().matchedCount)
    }

    @Test
    fun uncertainMerchantIsReviewableWithoutEverIncludingSmsOrNumbers() {
        val example = bills("한빛온라인").map { it.copy(originalSms = "비공개 문자", memo = "메모") }
        val single = find(example).single()
        assertEquals("한빛온라인", single.reviewName)
        assertTrue(find(bills("한빛온라인1234")).single().reviewName == null)
        assertTrue(find(bills("김가상")).single().reviewName == null)
        assertTrue(find(example.map { it.copy(category = Category.SUBSCRIPTION.displayName) }).single().reviewName == null)
    }
}

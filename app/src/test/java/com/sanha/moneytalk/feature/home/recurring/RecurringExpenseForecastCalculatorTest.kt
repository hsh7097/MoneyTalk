package com.sanha.moneytalk.feature.home.recurring

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecurringExpenseForecastCalculatorTest {
    private val seoul = ZoneId.of("Asia/Seoul")

    @Test
    fun twoConsecutiveMonthlyPayments_forecastNextDateAndKeepRealSourceId() {
        val result = calculate(listOf(expense(1, "2026-07-15"), expense(2, "2026-08-15")))

        val item = result.items.single()
        assertEquals(LocalDate.of(2026, 9, 15), item.expectedDate)
        assertEquals(2L, item.sourceExpenseId)
        assertEquals(14_500L, item.expectedAmount)
        assertEquals(LocalDate.of(2026, 8, 15), item.lastPaymentDate)
        assertEquals(2, item.observedMonthCount)
        assertEquals(14_500L, result.totalExpectedAmount)
    }

    @Test
    fun singleMonthAndRepeatedPurchases_doNotBecomeMonthlySchedules() {
        assertTrue(calculate(listOf(expense(1, "2026-08-15"))).items.isEmpty())
        assertTrue(calculate(listOf(
            expense(1, "2026-07-15"), expense(2, "2026-08-15"), expense(3, "2026-08-16")
        )).items.isEmpty())
    }

    @Test
    fun nonFixedPurchaseInSameMonth_alsoMakesPatternAmbiguous() {
        val expenses = listOf(
            expense(1, "2026-07-15"),
            expense(2, "2026-08-15"),
            expense(3, "2026-08-16").copy(isFixed = false)
        )

        assertTrue(calculate(expenses).items.isEmpty())
    }

    @Test
    fun missingMonthAndStaleHistory_areNotCarriedForward() {
        assertTrue(calculate(listOf(expense(1, "2026-06-15"), expense(2, "2026-08-15"))).items.isEmpty())
        assertTrue(calculate(listOf(expense(1, "2026-05-15"), expense(2, "2026-06-15"))).items.isEmpty())
        // September 5 already passed without a new payment; do not invent an October payment.
        assertTrue(calculate(listOf(expense(1, "2026-07-05"), expense(2, "2026-08-05"))).items.isEmpty())
    }

    @Test
    fun latestPaymentMustStillBeFixedIncludedExpense() {
        val previous = expense(1, "2026-07-15")
        val latest = expense(2, "2026-08-15")
        val invalidLatest = listOf(
            latest.copy(isFixed = false),
            latest.copy(isExcludedFromStats = true),
            latest.copy(transactionType = "TRANSFER", transferDirection = "DEPOSIT"),
            latest.copy(transactionType = "TRANSFER", transferDirection = "WITHDRAWAL"),
            latest.copy(amount = 0)
        )

        invalidLatest.forEach { item ->
            assertTrue(calculate(listOf(previous, item)).items.isEmpty())
        }
    }

    @Test
    fun changedCategoryOrAmount_doesNotPretendToBeSameSubscription() {
        val previous = expense(1, "2026-07-15")
        val latest = expense(2, "2026-08-15")

        assertTrue(calculate(listOf(previous, latest.copy(category = "쇼핑"))).items.isEmpty())
        assertTrue(calculate(listOf(previous, latest.copy(amount = 17_000))).items.isEmpty())
    }

    @Test
    fun latestMonthCategoryChange_preventsOldCategoryFromForecastingAgain() {
        val expenses = listOf(
            expense(1, "2026-06-15"),
            expense(2, "2026-07-15"),
            expense(3, "2026-08-15").copy(category = "쇼핑")
        )

        assertTrue(calculate(expenses).items.isEmpty())
    }

    @Test
    fun smallDateVariation_isAllowedButWideSpreadIsRejected() {
        val previous = expense(1, "2026-07-15")

        assertEquals(LocalDate.of(2026, 9, 18), calculate(listOf(
            previous, expense(2, "2026-08-18")
        )).items.single().expectedDate)
        assertTrue(calculate(listOf(previous, expense(2, "2026-08-19"))).items.isEmpty())
    }

    @Test
    fun alreadyPaidThisCycle_onlyForecastsTheNextCycleWithinThirtyDays() {
        val result = calculate(
            listOf(expense(1, "2026-07-15"), expense(2, "2026-08-15"), expense(3, "2026-09-15")),
            today = "2026-09-15"
        )

        assertEquals(LocalDate.of(2026, 10, 15), result.items.single().expectedDate)
        assertEquals(3L, result.items.single().sourceExpenseId)
        assertEquals(3, result.items.single().observedMonthCount)
        assertEquals(result.untilDate, result.items.single().expectedDate)
    }

    @Test
    fun todayIsIncluded_butThirtyOneDaysAheadIsNot() {
        val dueToday = calculate(
            listOf(expense(1, "2026-07-08"), expense(2, "2026-08-08"))
        )
        assertEquals(dueToday.asOfDate, dueToday.items.single().expectedDate)

        val outsideHorizon = calculate(
            listOf(expense(1, "2025-12-01"), expense(2, "2026-01-01")),
            today = "2026-01-01"
        )
        assertTrue(outsideHorizon.items.isEmpty())
    }

    @Test
    fun monthEndPattern_handlesFebruaryAndRestoresThirtyFirst() {
        val february = calculate(
            listOf(expense(1, "2025-12-31"), expense(2, "2026-01-31")),
            today = "2026-02-01"
        )
        assertEquals(LocalDate.of(2026, 2, 28), february.items.single().expectedDate)

        val march = calculate(
            listOf(expense(1, "2026-01-31"), expense(2, "2026-02-28")),
            today = "2026-03-01"
        )
        assertEquals(LocalDate.of(2026, 3, 31), march.items.single().expectedDate)

        val leapYear = calculate(
            listOf(expense(1, "2023-12-31"), expense(2, "2024-01-31")),
            today = "2024-02-01"
        )
        assertEquals(LocalDate.of(2024, 2, 29), leapYear.items.single().expectedDate)
    }

    @Test
    fun regularTwentyEighth_isNotPromotedToMonthEnd() {
        val result = calculate(
            listOf(expense(1, "2026-01-28"), expense(2, "2026-02-28")),
            today = "2026-03-01"
        )

        assertEquals(LocalDate.of(2026, 3, 28), result.items.single().expectedDate)
    }

    @Test
    fun differentCardsStaySeparate_andTotalDoesNotOverflowInt() {
        val result = calculate(listOf(
            expense(1, "2026-07-20").copy(cardName = "카드 A", amount = Int.MAX_VALUE),
            expense(2, "2026-08-20").copy(cardName = "카드 A", amount = Int.MAX_VALUE),
            expense(3, "2026-07-15").copy(cardName = "카드 B", amount = Int.MAX_VALUE),
            expense(4, "2026-08-15").copy(cardName = "카드 B", amount = Int.MAX_VALUE)
        ))

        assertEquals(listOf("카드 B", "카드 A"), result.items.map { it.cardName })
        assertEquals(4_294_967_294L, result.totalExpectedAmount)
    }

    @Test
    fun futureRowsAndUnsavedRows_areNotEvidence() {
        val previous = expense(1, "2026-07-15")
        val latest = expense(2, "2026-08-15")
        val result = calculate(listOf(previous, latest, expense(3, "2026-09-15")))

        assertEquals(2L, result.items.single().sourceExpenseId)
        assertTrue(calculate(listOf(previous, latest.copy(id = 0))).items.isEmpty())
    }

    @Test
    fun missingStoreCardOrCategory_doesNotProduceAnUnidentifiableForecast() {
        val previous = expense(1, "2026-07-15")
        val latest = expense(2, "2026-08-15")
        listOf(
            latest.copy(storeName = " "),
            latest.copy(cardName = ""),
            latest.copy(category = " ")
        ).forEach { item ->
            assertTrue(calculate(listOf(previous, item)).items.isEmpty())
        }
    }

    @Test
    fun timeZoneDeterminesCalendarMonthAndExpectedDay() {
        val records = listOf(
            expense(1, "2026-07-01").copy(dateTime = Instant.parse("2026-06-30T15:15:00Z").toEpochMilli()),
            expense(2, "2026-08-01").copy(dateTime = Instant.parse("2026-07-31T15:15:00Z").toEpochMilli())
        )
        val now = Instant.parse("2026-08-31T15:30:00Z")
        val korea = RecurringExpenseForecastCalculator.calculate(records, now, seoul)
        val utc = RecurringExpenseForecastCalculator.calculate(records, now, ZoneId.of("UTC"))

        assertEquals(LocalDate.of(2026, 9, 1), korea.asOfDate)
        assertEquals(LocalDate.of(2026, 9, 1), korea.items.single().expectedDate)
        assertEquals(LocalDate.of(2026, 8, 31), utc.items.single().expectedDate)
    }

    @Test
    fun onlyWhitespaceAndCaseAreNormalized_withoutMutatingSourceTransactions() {
        val records = listOf(
            expense(1, "2026-07-15").copy(storeName = "  Stream   Plus ", cardName = "CARD"),
            expense(2, "2026-08-15").copy(storeName = "stream plus", cardName = "card")
        )
        val before = records.toList()

        assertEquals(1, calculate(records).items.size)
        assertEquals(before, records)
        assertTrue(calculate(listOf(records[0], records[1].copy(storeName = "streamplus"))).items.isEmpty())
    }

    @Test
    fun remainingStartsTodayAndKeepsStableOrderThroughTheLastDayOfTheBillingPeriod() {
        val visits = listOf(
            "기간 말" to 24, "다음 주기" to 25, "지난 기일" to 15,
            "오늘 나" to 16, "중간" to 20, "오늘 가" to 16
        ).flatMapIndexed { index, (name, day) ->
            listOf(10, 11).map { month ->
                expense(index * 100L + month, "2026-$month-$day").copy(storeName = name)
            }
        }
        val forecast = billingPeriod(visits)
        val period = forecast.period
        assertEquals(listOf("오늘 가", "오늘 나", "중간", "기간 말"), period.remaining.map { it.storeName })
        assertEquals(period.remaining, billingPeriod(visits.reversed()).period.remaining)
        assertEquals(forecast.asOfDate, period.remaining.first().date)
        assertEquals(period.endInclusive, period.remaining.last().date)
        assertEquals("지난 기일", period.unconfirmed.single().storeName)
        assertEquals(period.endInclusive.plusDays(1), forecast.items.last().expectedDate)
        assertEquals(58_000L, period.remainingAmount)
        assertEquals(14_500L, period.paidAmount)
        assertEquals(72_500L, period.totalAmount)
    }

    @Test
    fun customPeriodIncludesEarlierUnconfirmedPaymentsWithoutChangingThirtyDayPreview() {
        val rows = listOf(
            expense(1, "2026-09-27"), expense(2, "2026-10-27"),
            expense(3, "2026-10-24").copy(storeName = "전기"),
            expense(4, "2026-11-24").copy(storeName = "전기"),
            expense(5, "2026-11-25").copy(storeName = "통신", amount = 50_000),
            expense(6, "2026-12-02").copy(storeName = "보험", amount = 100_000),
            expense(7, "2026-12-17").copy(storeName = "미래 거래")
        )
        val result = billingPeriod(rows)
        val period = result.period
        assertEquals(listOf(4L), result.items.map { it.sourceExpenseId })
        assertEquals(14_500L, result.totalExpectedAmount)
        assertEquals(listOf(6L, 5L), period.paid.map { it.sourceExpenseId })
        assertEquals(listOf(4L), period.remaining.map { it.sourceExpenseId })
        assertEquals(listOf(2L), period.unconfirmed.map { it.sourceExpenseId })
        assertEquals(LocalDate.parse("2026-11-27"), period.unconfirmed.single().date)
        assertEquals(3, period.counted.size)
        assertEquals(LocalDate.parse("2026-12-24"), period.remaining.last().date)
        assertEquals(150_000L, period.paidAmount)
        assertEquals(14_500L, period.remainingAmount)
        assertEquals(164_500L, period.totalAmount)
    }

    @Test
    fun actualPaymentReplacesEstimateEvenWhenAmountChangesAndDoesNotHideNextCyclePreview() {
        val history = listOf(expense(1, "2026-10-16"), expense(2, "2026-11-16"))
        val dueToday = billingPeriod(history)
        assertEquals(PaymentStatus.EXPECTED, dueToday.period.remaining.single().status)
        val posted = billingPeriod(history + expense(3, "2026-12-16").copy(amount = 13_200))
        assertTrue(posted.period.remaining.isEmpty())
        assertEquals(13_200L, posted.period.totalAmount)
        assertEquals(3L, posted.period.paid.single().sourceExpenseId)
        val otherCycle = billingPeriod(listOf(expense(4, "2026-10-25"), expense(5, "2026-11-25")))
        assertEquals(LocalDate.parse("2026-12-25"), otherCycle.items.single().expectedDate)
        assertTrue(otherCycle.period.remaining.isEmpty())
        assertEquals(14_500L, otherCycle.period.totalAmount)
    }

    @Test
    fun paidRowsRespectDayBoundaryVisibilityFixedTransfersAndLargeAmounts() {
        val first = expense(1, "2026-11-25").copy(amount = Int.MAX_VALUE)
        val second = expense(2, "2026-12-16").copy(
            transactionType = "TRANSFER", transferDirection = "WITHDRAWAL", amount = Int.MAX_VALUE
        )
        val result = billingPeriod(listOf(
            first, second,
            expense(3, "2026-11-24"),
            expense(4, "2026-12-01").copy(isFixed = false),
            expense(5, "2026-12-02").copy(isExcludedFromStats = true),
            expense(6, "2026-12-03").copy(transferPeerSmsId = "self"),
            expense(7, "2026-12-04").copy(transactionType = "TRANSFER", transferDirection = "DEPOSIT"),
            expense(8, "2026-12-05").copy(amount = -400),
            expense(9, "2026-12-16").copy(dateTime = second.dateTime + 3L * 3_600_000),
            expense(0, "2026-12-01")
        ))
        assertTrue(result.items.isEmpty())
        assertEquals(2L * Int.MAX_VALUE, result.period.totalAmount)
        assertEquals(listOf(2L, 1L), result.period.payments.map { it.sourceExpenseId })
        assertTrue(result.period.remaining.isEmpty())
    }

    @Test
    fun customStartDayCanMoveAnEstimateOutsideThePeriodAndDoesNotChangePreview() {
        val history = listOf(expense(1, "2026-10-24"), expense(2, "2026-11-24"))
        val month = billingPeriod(history)
        val shifted = RecurringExpenseForecastCalculator.calculate(
            history, LocalDate.parse("2026-12-16").atStartOfDay(seoul).toInstant(), seoul,
            LocalDate.parse("2026-11-24")..LocalDate.parse("2026-12-23")
        )
        assertEquals(month.items, shifted.items)
        assertEquals(14_500L, month.period.remainingAmount)
        assertEquals(0L, shifted.period.remainingAmount)
        assertEquals(14_500L, shifted.period.paidAmount)
        assertTrue(billingPeriod(emptyList()).period.payments.isEmpty())
    }

    @Test
    fun differentMerchantDescriptors_countRealChargeOnceAndRetainOnlyNextCycle() {
        val rows = listOf(
            expense(1, "2026-10-15").copy(storeName = "NETFLIX_INICIS"),
            expense(2, "2026-11-15").copy(storeName = "NETFLIX_INICIS"),
            expense(3, "2026-12-15").copy(storeName = "Netflix.com")
        )
        val result = billingPeriod(rows + rows.last())
        assertEquals(3L, result.period.payments.single().sourceExpenseId)
        assertEquals(14_500L, result.period.totalAmount)
        assertEquals(0L, result.period.remainingAmount)
        assertEquals(LocalDate.parse("2027-01-15"), result.items.single().expectedDate)
    }

    @Test
    fun aUniqueRealPaymentCanExplainAnEstimateWithoutSavingAFixedFlag() {
        val prior = listOf(
            expense(1, "2026-10-06").copy(storeName = "영화멤버십_"),
            expense(2, "2026-11-06").copy(storeName = "영화멤버십_")
        )
        val actual = expense(3, "2026-12-06").copy(storeName = "영화멤버십", isFixed = false)
        val period = billingPeriod(prior + actual).period
        assertEquals(3L, period.paid.single().sourceExpenseId)
        assertEquals("영화멤버십_", period.paid.single().matchedFrom)
        assertEquals(LocalDate.parse("2026-12-06"), period.paid.single().date)
        assertEquals(14_500L, period.totalAmount)
        assertTrue(period.unconfirmed.isEmpty())
        assertTrue(period.remaining.isEmpty())
        assertTrue(!actual.isFixed)
        assertEquals("영화멤버십", actual.storeName)
        assertEquals(0L, requireNotNull(period.comparison).change)
    }

    @Test
    fun autoMatchDoesNotPropagateToAnotherNonFixedMonthOrCreateARecurringSchedule() {
        val rows = listOf(
            expense(1, "2026-09-06"), expense(2, "2026-10-06"),
            expense(3, "2026-11-06").copy(isFixed = false),
            expense(4, "2026-12-06").copy(isFixed = false)
        )
        val result = billingPeriod(rows)
        val comparison = requireNotNull(result.period.comparison)
        assertEquals(14_500L, comparison.previous.amount)
        assertEquals(0L, comparison.current.amount)
        assertTrue(result.period.payments.isEmpty())
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun separateFixedChargesArePreservedEvenWithTheSameDateAmountAndMerchantKey() {
        val first = expense(1, "2026-12-06").copy(storeName = "영상 구독_")
        val second = expense(2, "2026-12-06").copy(storeName = "영상 구독")
        val result = billingPeriod(listOf(first, second, first))
        assertEquals(setOf(1L, 2L), result.period.paid.map { it.sourceExpenseId }.toSet())
        assertEquals(29_000L, result.period.totalAmount)
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun unmatchedAmbiguousOrExcludedRowsDoNotBecomePayments() {
        val prior = listOf(expense(1, "2026-10-06"), expense(2, "2026-11-06"))
        val actual = expense(3, "2026-12-06").copy(isFixed = false)
        listOf(
            listOf(actual.copy(storeName = "스트리밍 플러스")),
            listOf(actual.copy(cardName = "카드2")),
            listOf(actual.copy(amount = 15_000)),
            listOf(actual.copy(category = "생활")),
            listOf(actual.copy(dateTime = actual.dateTime + 86_400_000)),
            listOf(actual.copy(isExcludedFromStats = true)),
            listOf(actual.copy(transferPeerSmsId = "self")),
            listOf(actual.copy(transactionType = "TRANSFER", transferDirection = "WITHDRAWAL")),
            listOf(actual, actual.copy(id = 4L, smsId = "test-4"))
        ).forEach { rows ->
            val result = billingPeriod(prior + rows).period
            assertTrue(result.paid.isEmpty())
            assertEquals(0L, result.totalAmount)
        }
        val other = actual.copy(storeName = "별개 구독", isFixed = true)
        val separate = billingPeriod(prior + other).period
        assertEquals(2L, separate.unconfirmed.single().sourceExpenseId)
        assertEquals(3L, separate.paid.single().sourceExpenseId)
        assertEquals(14_500L, separate.totalAmount)
    }

    @Test
    fun comparePaidOnlyOnEqualElapsedDaysAcrossCalendarMonths() {
        val result = billingPeriod(listOf(
            expense(1, "2026-10-25").copy(amount = 10_000),
            expense(2, "2026-11-15").copy(amount = 20_000),
            expense(3, "2026-11-16").copy(amount = 40_000),
            expense(4, "2026-11-25").copy(amount = 29_000),
            expense(5, "2026-12-16").copy(amount = 16_000),
            expense(6, "2026-12-17").copy(amount = 30_000),
            expense(7, "2026-11-11").copy(isExcludedFromStats = true),
            expense(8, "2026-12-11").copy(transferPeerSmsId = "self")
        ))
        val comparison = requireNotNull(result.period.comparison)
        assertEquals(LocalDate.parse("2026-11-15"), comparison.previous.endInclusive)
        assertEquals(LocalDate.parse("2026-12-16"), comparison.current.endInclusive)
        assertEquals(30_000L, comparison.previous.amount)
        assertEquals(45_000L, comparison.current.amount)
        assertEquals(15_000L, comparison.change)
    }

    @Test
    fun comparisonNeverCountsExtraDaysAfterShorterFebruaryOrChangesSummary() {
        val result = calculate(listOf(
            expense(1, "2026-02-28"), expense(2, "2026-03-28"), expense(3, "2026-03-30")
        ), today = "2026-03-31")
        val comparison = requireNotNull(result.period.comparison)
        assertEquals(LocalDate.parse("2026-03-28"), comparison.current.endInclusive)
        assertEquals(0L, comparison.change)
        assertEquals(29_000L, result.period.paidAmount)
    }

    private fun billingPeriod(rows: List<ExpenseEntity>) = RecurringExpenseForecastCalculator.calculate(
        rows,
        LocalDate.parse("2026-12-16").atTime(12, 0).atZone(seoul).toInstant(),
        seoul,
        LocalDate.parse("2026-11-25")..LocalDate.parse("2026-12-24")
    )

    private fun calculate(
        expenses: List<ExpenseEntity>,
        today: String = "2026-09-08"
    ): RecurringExpenseForecast = RecurringExpenseForecastCalculator.calculate(
        expenses = expenses,
        now = LocalDate.parse(today).atTime(12, 0).atZone(seoul).toInstant(),
        zoneId = seoul
    )

    private fun expense(id: Long, date: String): ExpenseEntity = ExpenseEntity(
        id = id,
        amount = 14_500,
        storeName = "스트리밍",
        category = "문화",
        cardName = "신한카드",
        dateTime = LocalDate.parse(date).atTime(10, 0).atZone(seoul).toInstant().toEpochMilli(),
        originalSms = "",
        smsId = "test-$id",
        isFixed = true,
        createdAt = 0L
    )
}

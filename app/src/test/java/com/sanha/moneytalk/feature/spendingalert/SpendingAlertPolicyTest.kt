package com.sanha.moneytalk.feature.spendingalert

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SpendingAlertPolicyTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private fun time(value: String) = LocalDateTime.parse(value).atZone(seoul).toInstant().toEpochMilli()
    private val now = time("2026-12-18T11:00:00")
    private val period = AlertPeriod.at(now, 19, seoul)
    private val enabled = SpendingAlertOptions(enabled = true)
    private val purchase = ExpenseEntity(10, 15_000, "배달의민족", "배달", "체크", now, "", "s10")

    private fun row(id: Long, merchant: String, category: String = "배달", at: Long = now - 600_000) =
        purchase.copy(id = id, storeName = merchant, category = category, dateTime = at, smsId = "s$id")

    @Test fun onlyMissedUnknownCategoryRequestsASecondCheck() {
        val pending = purchase.copy(category = "미분류")
        val onlyFood = enabled.copy(categories = setOf("식비"))
        var missed = 0
        assertNull(SpendingAlertPolicy.group(pending, onlyFood) { missed++ })
        assertEquals("식비", SpendingAlertPolicy.group(pending.copy(category = "식비"), onlyFood) { missed++ })
        assertEquals("미분류", SpendingAlertPolicy.group(pending, enabled) { missed++ })
        assertNull(SpendingAlertPolicy.group(pending, onlyFood.copy(minimumAmount = 99_000)) { missed++ })
        assertEquals(1, missed)
    }

    @Test fun startsDisabledAndCoversAllCategoriesAfterOptIn() {
        assertEquals(SpendingMetrics.BOTH, SpendingAlertOptions().metrics)
        assertNull(SpendingAlertPolicy.group(purchase, SpendingAlertOptions()))
        assertEquals("배달", SpendingAlertPolicy.group(purchase, enabled))
        assertEquals("보험", SpendingAlertPolicy.group(purchase.copy(category = "보험"), enabled))
        assertEquals("우리 모임", SpendingAlertPolicy.group(purchase.copy(category = "우리 모임"), enabled))
        assertEquals("배달", SpendingAlertPolicy.group(purchase.copy(category = "배달앱"), enabled))
    }

    @Test fun foodIncludesDeliveryButDeliveryOnlyUsesSavedCategory() {
        val food = enabled.copy(categories = setOf("식비"))
        val delivery = food.copy(categories = setOf("배달"))
        val list = listOf(purchase, row(2, "쿠팡이츠"), row(3, "배민", "식비"), row(4, "식당", "식비"), row(5, "카페", "카페/간식"))
        val family = requireNotNull(SpendingAlertPolicy.summarize(purchase, list, emptyMap(), food, period))
        val child = requireNotNull(SpendingAlertPolicy.summarize(purchase, list, emptyMap(), delivery, period))
        assertEquals("식비", family.group)
        assertEquals(SpendingTally(4, 60_000), family.current)
        assertEquals(listOf(10L, 2L, 3L, 4L), family.monthlyIds)
        assertEquals(SpendingTally(2, 30_000), child.current)
        assertEquals(listOf(10L, 2L), child.monthlyIds)
        assertNull(SpendingAlertPolicy.group(list[2], delivery))
        assertNull(SpendingAlertPolicy.group(list[4], food))
        assertNull(SpendingAlertPolicy.group(row(6, "관리비", "주거/통신"), food))
    }

    @Test fun merchantModeCountsSameMerchantAcrossStoredCategoriesAndKeepsCategorySelection() {
        val options = enabled.copy(basis = SpendingBasis.MERCHANT, merchants = setOf("배민"), categories = setOf("쇼핑"))
        val rows = listOf(purchase, row(2, "배민", "식비"), row(3, "(주)우아한형제들", "기타"),
            row(4, "배달의 민족", "미분류"), row(5, "쿠팡이츠"), row(6, "배민클럽", "구독"))
        val actual = requireNotNull(SpendingAlertPolicy.summarize(purchase, rows, emptyMap(), options, period))
        assertEquals("배달의민족", actual.group)
        assertEquals(SpendingTally(4, 60_000), actual.current)
        assertNull(SpendingAlertPolicy.group(rows[4], options))
        assertNull(SpendingAlertPolicy.group(rows[5], options))
        assertNull(SpendingAlertPolicy.group(purchase, options.copy(basis = SpendingBasis.CATEGORY)))
    }

    @Test fun coupangPaymentsDoNotAbsorbEatsMembershipOrPlay() {
        val options = enabled.copy(basis = SpendingBasis.MERCHANT, merchants = setOf("쿠팡"))
        val cart = purchase.copy(storeName = "(주)쿠팡", category = "온라인쇼핑")
        val rows = listOf(cart, row(2, "Coupang", "쇼핑"), row(3, "쿠팡 (쿠페이)", "기타"),
            row(4, "쿠팡 이츠"), row(5, "COUPANG EATS"), row(6, "쿠팡와우", "구독"), row(7, "쿠팡플레이", "구독"))
        val actual = requireNotNull(SpendingAlertPolicy.summarize(cart, rows, emptyMap(), options, period))
        assertEquals("쿠팡", actual.group)
        assertEquals(WalletScene.SHOPPING, actual.scene)
        assertEquals(3, actual.current.count)
        rows.drop(3).forEach { assertNull(SpendingAlertPolicy.group(it, options)) }
        assertEquals(WalletScene.DELIVERY, AlertMerchant.scene("쿠팡 이츠", "식비"))
        assertEquals(WalletScene.CAFE, AlertMerchant.scene("동네커피", "카페/간식"))
        assertEquals(WalletScene.WALLET, AlertMerchant.scene("쿠팡와우", "구독"))
    }

    @Test fun ordinaryStoresKeepBranchesAndUnknownNamesDoNotMatchEverything() {
        val options = enabled.copy(basis = SpendingBasis.MERCHANT)
        assertEquals(AlertMerchant.key("Green Café"), AlertMerchant.key("greenCAFÉ"))
        assertNotEquals(AlertMerchant.key("동네 커피 1호점"), AlertMerchant.key("동네 커피 2호점"))
        assertNotEquals(AlertMerchant.key("배민"), AlertMerchant.key("배민상회"))
        assertNull(SpendingAlertPolicy.group(purchase.copy(storeName = "   "), options))
    }

    @Test fun duplicatesReturnsAndTransfersAreNotNewPurchases() {
        val full = row(2, "배민")
        val partial = row(3, "요기요")
        val excluded = listOf(
            row(4, "이체").copy(transactionType = "TRANSFER"),
            row(5, "제외").copy(isExcludedFromStats = true),
            row(6, "이체쌍").copy(transferPeerSmsId = "peer"),
            row(7, "음수").copy(amount = -300),
            row(8, "영").copy(amount = 0)
        )
        excluded.forEach { assertNull(SpendingAlertPolicy.group(it, enabled)) }
        val rows = listOf(purchase, purchase, full, partial) + excluded
        val linked = mapOf(full.smsId to 15_000, partial.smsId to 6_000)
        val actual = requireNotNull(SpendingAlertPolicy.summarize(purchase, rows, linked, enabled, period))
        assertEquals(SpendingTally(2, 24_000), actual.current)
        assertEquals(listOf(purchase.id, partial.id), actual.monthlyIds)
        assertNull(SpendingAlertPolicy.summarize(full, rows, linked, enabled, period))
        assertNull(SpendingAlertPolicy.summarize(purchase, rows.drop(2), linked, enabled, period))
    }

    @Test fun minimumOnlyFiltersTriggerAndFixedOptionAlsoFiltersTotals() {
        val options = enabled.copy(minimumAmount = 15_000, excludeFixed = true)
        val fixed = row(2, "정기배달").copy(isFixed = true)
        val small = row(3, "배민").copy(amount = 3_000)
        assertNull(SpendingAlertPolicy.group(fixed, options))
        assertNull(SpendingAlertPolicy.group(small, options))
        val result = SpendingAlertPolicy.summarize(purchase, listOf(small, fixed, purchase), emptyMap(), options, period)
        assertEquals(SpendingTally(2, 18_000), result?.current)
        assertEquals(listOf(small.id, purchase.id), result?.monthlyIds)
    }

    @Test fun startDayAndPreviousCutoffUseSameElapsedTime() {
        assertEquals(time("2026-11-19T00:00:00"), period.start)
        assertEquals(time("2026-10-19T00:00:00"), period.previousStart)
        assertEquals(time("2026-11-17T11:00:00"), period.previousThrough)
        val rows = listOf(
            purchase,
            row(2, "배민", at = period.start),
            row(3, "배민", at = period.start - 1),
            row(4, "배민", at = period.previousStart),
            row(5, "배민", at = period.previousThrough),
            row(6, "배민", at = period.previousThrough + 1),
            row(7, "배민", at = period.through + 1)
        )
        val result = requireNotNull(SpendingAlertPolicy.summarize(purchase, rows, emptyMap(), enabled, period))
        assertEquals(2, result.current.count)
        assertEquals(listOf(purchase.id, 2L), result.monthlyIds)
        assertEquals(2, result.previous.count)
        val reset = time("2026-12-19T00:00:00")
        assertEquals(reset, AlertPeriod.at(reset, 19, seoul).start)
    }

    @Test fun shortPreviousMonthAndLeapYearHaveNoOverlap() {
        val march = AlertPeriod.at(time("2026-03-31T10:00:00"), 1, seoul)
        assertEquals(march.start - 1, march.previousThrough)
        assertEquals(time("2026-02-28T00:00:00"), AlertPeriod.at(time("2026-03-01T10:00:00"), 31, seoul).start)
        assertEquals(time("2024-02-29T00:00:00"), AlertPeriod.at(time("2024-02-29T12:00:00"), 31, seoul).start)
        assertEquals(time("2026-12-19T00:00:00"), AlertPeriod.at(time("2027-01-03T12:00:00"), 19, seoul).start)
    }

    @Test fun staleNotificationsAndBackfilledPaymentsStayQuiet() {
        assertTrue(SpendingAlertPolicy.fresh(now, now - 59_999, now))
        assertFalse(SpendingAlertPolicy.fresh(now - 120_001, now, now))
        assertFalse(SpendingAlertPolicy.fresh(now, now - 180_001, now))
        assertFalse(SpendingAlertPolicy.fresh(now, now + 60_001, now))
    }

    @Test fun displayModeDoesNotChangeMonthlyIdsOrTotals() {
        val options = enabled.copy(basis = SpendingBasis.MERCHANT, merchants = setOf("배민"))
        val rows = listOf(purchase, row(2, "우아한형제들", "기타"), row(3, "배민상회"))
        for (mode in SpendingMetrics.entries) {
            val actual = requireNotNull(SpendingAlertPolicy.summarize(
                purchase, rows, mapOf("s2" to 5_000), options.copy(metrics = mode), period
            ))
            assertEquals(listOf(purchase.id, 2L), actual.monthlyIds)
            assertEquals(SpendingTally(2, 25_000), actual.current)
        }
    }

    @Test fun groupedPurchasesInOneMinuteKeepTheirOwnOrdinalAndShowRemainingAmounts() {
        val first = purchase.copy(id = 1, smsId = "first")
        val second = purchase.copy(id = 2, smsId = "second")
        val rows = listOf(second, first)
        val returned = mapOf("first" to 3_000)
        val notices = rows.mapNotNull { SpendingAlertPolicy.summarize(it, rows, returned, enabled, period) }
        val grouped = SpendingNotice(notices, fromLock = true)
        assertEquals(27_000L, grouped.total)
        assertEquals(2, grouped.entries[0].current.count)
        assertEquals(listOf(2L, 1L), grouped.entries[0].monthlyIds)
        assertEquals(1, grouped.entries[1].current.count)
        assertEquals(listOf(1L), grouped.entries[1].monthlyIds)
        assertEquals(12_000, grouped.entries[1].amount)
        assertTrue(grouped.entries[1].refundApplied)
        assertEquals(WalletScene.DELIVERY, grouped.scene)
    }
}

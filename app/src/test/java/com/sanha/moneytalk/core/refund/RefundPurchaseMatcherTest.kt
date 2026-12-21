package com.sanha.moneytalk.core.refund

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RefundPurchaseMatcherTest {
    private val refund = IncomeEntity(
        type = "환불", amount = 4_000, dateTime = 1_000L, description = "", isRecurring = false, source = "쿠팡"
    )
    private val purchase = ExpenseEntity(
        storeName = "쿠팡", amount = 10_000, cardName = "", category = "쇼핑",
        dateTime = 500L, originalSms = "", smsId = "paid"
    )

    @Test
    fun comparesWholeNameWithoutLegalAffixesAndNeverGroupsRelatedServices() {
        val matcher = RefundPurchaseMatcher(refund.copy(source = " ㈜ 쿠 팡 "))
        for (same in listOf("쿠팡", "(주)쿠팡", "쿠팡 (주)", "쿠팡㈜", "주식회사 쿠팡", "CouPang", "쿠팡(쿠페이)")) {
            assertTrue(same, matcher.matchesStore(purchase.copy(storeName = same)))
        }
        for (different in listOf("쿠팡이츠", "쿠팡 이츠", "Coupang Eats", "쿠팡와우", "쿠팡 강남점", "쿠페이", "", "팡")) {
            assertFalse(different, matcher.matchesStore(purchase.copy(storeName = different)))
        }
        assertFalse(RefundPurchaseMatcher(refund.copy(source = "쿠팡이츠"), "쿠팡").matchesStore(purchase))
    }

    @Test
    fun onlyMerchantFieldCanMatchEvenIfMessageContainsUnrelatedName() {
        val row = refund.copy(source = "쿠팡이츠", originalSms = "쿠팡이츠 승인취소 4,000원\n쿠팡 고객센터")
        assertFalse(RefundPurchaseMatcher(row).matchesStore(purchase))
    }

    @Test
    fun oldKakaoAndKbRefundsCanUseAStructuredMerchantFromTheMessage() {
        for (message in listOf(
            "[카카오뱅크] 카드결제취소\n홍*동(1234)\n12/14 13:58\n4,000원\n쿠팡(주)\n잔액 18,000원",
            "[KB]12/15 10:28\n123456**789\n쿠팡\n체크카드출금\n출금취소\n4,000\n잔액2,092,000",
            "KB국민카드 12/14 16:32 쿠팡 원승인 10,000원 부분취소 4,000원",
            "[KB국민카드] 1234 이*현님 쿠팡(쿠페이)-쿠 11월28일 이용건 12월02일 취소완료(-4,000원)"
        )) {
            val matcher = RefundPurchaseMatcher(refund.copy(source = "", originalSms = message))
            assertFalse(matcher.requiresStore)
            assertTrue(matcher.matchesStore(purchase))
            assertFalse(matcher.matchesStore(purchase.copy(storeName = "쿠팡이츠")))
        }
    }

    @Test
    fun absentOrGenericNamesNeverListAllPayments() {
        for (source in listOf(
            "", "환불", "입금", "미분류", "국민은행", "알 수 없음", "123***456", "  ", "19,800원", "홍*동(1234)"
        )) {
            val row = refund.copy(source = source)
            assertFalse(RefundPurchaseMatcher(row).canSearch)
            assertFalse(RefundPurchaseMatcher(row, "다른 가게").matchesStore(purchase))
            assertTrue(RefundPurchaseMatcher(row, "쿠팡").matchesStore(purchase))
        }
    }

    @Test
    fun rejectsIssuerAndVisibleCardConflictsButDoesNotCompareAccountNumbersToCardDigits() {
        val matcher = RefundPurchaseMatcher(refund.copy(
            senderAddress = "+82-1588-1688", originalSms = "[KB국민카드] 1234 승인취소"
        ))
        assertNull(matcher.choice(purchase.copy(senderAddress = "15993333"), 10_000))
        assertNull(matcher.choice(purchase.copy(cardName = "신한카드"), 10_000))
        assertNull(matcher.choice(purchase.copy(originalSms = "KB국민체크4321 승인"), 10_000))
        assertNotNull(matcher.choice(purchase.copy(originalSms = "KB국민체크1234 승인"), 10_000))
        val account = purchase.copy(senderAddress = "16449999", originalSms = "[KB]12/14 12:10\n123456**789\n체크카드출금")
        assertTrue(matcher.choice(account, 10_000)?.matchesIssuer == true)
        assertTrue(matcher.choice(purchase, 10_000)?.matchesIssuer == false)
    }

    @Test
    fun shortMaskedAccountIsNotACardAndOtherStoresCannotBecomeChoices() {
        val matcher = RefundPurchaseMatcher(refund.copy(originalSms = "[KB국민카드] 1234 승인취소"))
        assertNotNull(matcher.choice(purchase.copy(originalSms = "[KB]\n1234**5678\n체크카드출금"), 10_000))
        assertNull(matcher.choice(purchase.copy(originalSms = "[KB] 1234-****-****-5678 승인"), 10_000))
        assertNull(matcher.choice(purchase.copy(storeName = "쿠팡(쿠페이)-쿠팡이츠"), 10_000))
    }

    @Test
    fun validatesKakaoSuffixWithoutTreatingAmountAsCardNumber() {
        val matcher = RefundPurchaseMatcher(refund.copy(originalSms = "[카카오뱅크] 카드결제취소\n홍*동(1234)\n4,000원"))
        assertNull(matcher.choice(purchase.copy(originalSms = "[카카오뱅크] 카드결제\n홍*동(5678)"), 10_000))
        assertNotNull(matcher.choice(purchase.copy(originalSms = "카드 5000원 승인"), 10_000))
        assertNull(matcher.choice(purchase.copy(cardName = "KB국민"), 10_000))
    }
}

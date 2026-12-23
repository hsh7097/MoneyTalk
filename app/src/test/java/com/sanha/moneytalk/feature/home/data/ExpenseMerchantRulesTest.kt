package com.sanha.moneytalk.feature.home.data

import com.sanha.moneytalk.core.sms.SmsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExpenseMerchantRulesTest {
    @Test
    fun receiptUsesTheSameAdditionalStoreRuleAsBatch() {
        val store = "가상 N e T f l i X"
        assertEquals("미분류", SmsParser.inferCategory(store, "가상 승인"))
        assertEquals("구독", ExpenseMerchantRules.merchantCategory(store))
        assertEquals("구독", ExpenseMerchantRules.completeReceiptCategory(store, "미분류"))
        assertEquals("구독", ExpenseMerchantRules.completeReceiptCategory(store, "기타"))
    }

    @Test
    fun noNewEvidenceKeepsEachParserFallback() {
        val store = "가상 별빛공방"
        assertNull(ExpenseMerchantRules.merchantCategory(store))
        assertEquals("미분류", ExpenseMerchantRules.completeReceiptCategory(store, "미분류"))
        assertEquals("기타", ExpenseMerchantRules.completeReceiptCategory(store, "기타"))
    }

    @Test
    fun concreteParserCategoryHasPriorityOverAdditionalStoreRules() {
        assertEquals("교육/학습", ExpenseMerchantRules.completeReceiptCategory("가상 NETFLIX", "교육/학습"))
        assertEquals("의료/건강", ExpenseMerchantRules.completeReceiptCategory("가상 소아청소", "미분류"))
    }

    @Test
    fun maskedNamesAndPaymentProcessorsDoNotChangeSingleCardPurchases() {
        assertEquals("미분류", ExpenseMerchantRules.completeReceiptCategory("가*나", "미분류"))
        assertEquals("기타", ExpenseMerchantRules.completeReceiptCategory("가상 송금", "기타"))
        assertEquals("기타", ExpenseMerchantRules.merchantCategory("가상 KCP"))
        assertEquals("미분류", ExpenseMerchantRules.completeReceiptCategory("가상 KCP", "미분류"))
        assertEquals("기타", ExpenseMerchantRules.completeReceiptCategory("가상 KCP", "기타"))
    }
}

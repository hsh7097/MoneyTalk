package com.sanha.moneytalk.core.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CancellationNoticeTest {
    private val classifier = SmsIncomeFilter()

    @Test fun amountAloneNeverLinksIndependentMessages() {
        val prefix = "[KB국민카드] 12/26 12:34 "
        val original = prefix + "승인 12,000원 가상상점"
        val deposit = "[우리은행] 12/26 12:34 입금 12,000원 가상상점"
        for (text in listOf("승인취소", "부분 취소", "환불 완료", "승인 취소", "결제 취소 입금", "환불금액", "취소완료", "승인취소 안내", "출금취소안내", "환불됐어요", "환불 요청", "전액취소", "환불 입금", "결제가 취소되었습니다")) {
            val reversal = prefix + text + " 12,000원 가상상점"
            assertTrue(reversal, CancellationNotice.matches(reversal))
            assertEquals(SmsType.SKIP, classifier.classify(reversal).first)
            assertEquals(SmsType.SKIP, AppNotificationTypeClassifier.classify(reversal))
            assertEquals(0, SmsIncomeParser.extractIncomeAmount(reversal))
        }
        assertEquals(SmsType.PAYMENT, classifier.classify(original).first)
        assertEquals(SmsType.INCOME, classifier.classify(deposit).first)
        assertEquals(12_000, SmsIncomeParser.extractIncomeAmount(deposit))
    }

    @Test fun cardUsageCancellationIsSkippedBeforeTheExpenseFallback() {
        val reversal = "체크카드사용취소 12,000원 가상카페"
        assertTrue(CancellationNotice.matches(reversal))
        assertEquals(SmsType.SKIP, AppNotificationTypeClassifier.classify(reversal))
        assertEquals(SmsType.SKIP, classifier.classify(reversal).first)

        val payment = "체크카드사용 12,000원 가상카페"
        assertEquals(SmsType.PAYMENT, AppNotificationTypeClassifier.classify(payment))
        assertEquals(12_000, AppNotificationTransactionParser.parseExpense(payment, "가상은행", "test.bank")?.amount)
        assertFalse(CancellationNotice.matches("$payment 사용취소 방법 안내"))
    }

    @Test fun merchantAndInstructionsAreNotReversals() {
        for (suffix in listOf("환불마트", "취소선공방", "취소 방법은 앱 참조", "결제 취소 문의", "환불 규정 안내")) {
            val text = "[KB국민카드] 12/26 12:34 승인 12,000원 " + suffix
            assertFalse(text, CancellationNotice.matches(text))
            assertFalse(suffix, CancellationNotice.matches("[KB국민카드] 승인 $suffix 12,000원"))
            assertEquals(text, SmsType.PAYMENT, classifier.classify(text).first)
        }
        assertFalse(CancellationNotice.matches("[은행] 국세 환급 입금 25,000원"))
    }
}

package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.util.StatsExclusionClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionMessagePolicyTest {
    private val preFilter = SmsPreFilter()
    private val filter = SmsIncomeFilter()

    @Test
    fun standaloneStatusLinesAndFailedSentencesOverrideAnyAmount() {
        val bodies = listOf(
            "[우리은행] 12/21 11:00\n거절\n체크카드출금\n30,000원",
            "[우리은행] 12/21 11:00\n[거절]\n체크카드출금\n30,000원",
            "[신한은행] 12/21 입금이 실패했습니다 500,000원",
            "[신한은행] 12/21 입금 500,000원이 처리되지 않았습니다",
            "[신한은행] 12/21 입금 500,000원 (실패)",
            "[신한은행] 12/21 입금 500,000원\n처리 상태: 대기",
            "[현대카드] 12/21 결제 30,000원은 승인되지 않았습니다",
            "[현대카드] 12/21 결제 30,000원 잔액부족으로 승인할 수 없습니다",
            "[우리은행] 12/21 입금 500,000원을 처리할 수 없습니다",
            "[토스뱅크] 12/21 500,000원 송금할 수 없습니다",
            "[토스뱅크] 12/21 500,000원 송금받기 요청"
        )
        val unexpectedlyAccepted = bodies.filter { body ->
            !preFilter.isObviouslyNonPayment(body) || filter.classify(body).first != SmsType.SKIP ||
                AppNotificationTypeClassifier.classify(body) != SmsType.SKIP ||
                SmsIncomeParser.extractIncomeAmount(body) != 0
        }
        assertEquals(emptyList<String>(), unexpectedlyAccepted)
    }

    @Test
    fun aHelpLineWithFailureInstructionsDoesNotCancelASuccessfulReceipt() {
        val receipt = "[신한카드] 12/12 승인 30,000원 테스트상점"
        assertTransaction("$receipt\n결제 실패 문의 고객센터", SmsType.PAYMENT)
        assertTransaction("$receipt\n승인거절 문의 고객센터", SmsType.PAYMENT)
        assertTransaction("[신한은행] 12/21 입금 500,000원 완료\n입금 실패 시 문의", SmsType.INCOME)
        assertTrue(preFilter.isObviouslyNonPayment("[신한카드] 12/12 승인거절 30,000원 고객센터 문의"))
    }

    @Test
    fun declinedApprovalsAndDelayedDepositsAreNeverPosted() {
        for (body in listOf(
            "스마일카드미승인 김*수 4,500원 일시불 04/24 09:21 새봄가게",
            "스마일카드불승인 김*수 4,500원 일시불 04/24 09:21 새봄가게",
            "스마일카드승인 불승인 김*수 4,500원 일시불 04/24 09:21 새봄가게",
            "[토스뱅크] 04/24 09:21 입금이 지연되고 있습니다 32,800원",
            "[토스뱅크] 04/24 09:21 입금 처리가 지연되었습니다 32,800원",
            "[토스뱅크] 04/24 09:21 입금 지연 후 재시도 32,800원",
            "[토스뱅크] 04/24 09:21 입금 지연 안내 32,800원"
        )) {
            assertTrue(body, preFilter.isObviouslyNonPayment(body))
            assertEquals(body, SmsType.SKIP, filter.classify(body).first)
            assertEquals(body, SmsType.SKIP, AppNotificationTypeClassifier.classify(body))
            assertNull(body, AppNotificationTransactionParser.parseExpense(body, "가상은행", "test.bank"))
            assertEquals(body, 0, SmsIncomeParser.extractIncomeAmount(body))
        }
        assertTransaction("[신한카드] 04/24 승인 4,500원 지연약국", SmsType.PAYMENT)
        assertTransaction("[우리은행] 04/24 입금 지연 후 입금 완료 32,800원", SmsType.INCOME)
    }

    @Test
    fun moneySentBySomeoneAndMoneySentToSomeoneHaveOppositeDirections() {
        val header = "[토스뱅크] 04/24 09:21 "
        for (sentence in listOf("윤*영님께서 32,800원을 보내셨어요", "윤*영님이 32,800원을 보내셨습니다.")) {
            val body = header + sentence
            assertTransaction(body, SmsType.INCOME)
            assertFalse(SmsFilter.shouldSkipBySender("+82-1661-7654", body))
            assertTrue(SmsFilter.shouldSkipBySender("15885000", body))
            assertTrue(SmsFilter.shouldSkipBySender("16617654", body, setOf("16617654")))
            assertEquals(32_800, SmsIncomeParser.extractIncomeAmount(body))
            assertEquals("송금", SmsIncomeParser.extractIncomeType(body))
            assertEquals("윤*영", SmsIncomeParser.extractIncomeSource(body))
        }
        assertTransaction(header + "32,800원을 윤*영님께 보냈습니다", SmsType.PAYMENT)
        for (suffix in listOf("보내셨습니다. 입금 대기", "보내실 예정입니다", "보내셨어요. 받기 요청")) {
            val body = header + "윤*영님께서 32,800원을 " + suffix
            assertFalse(body, filter.classify(body).first == SmsType.INCOME)
            assertEquals(body, SmsType.SKIP, AppNotificationTypeClassifier.classify(body))
        }
    }

    @Test
    fun transferRecipientsAndDestinationAccountLabelsDoNotFlipTheLedger() {
        assertTransaction("[토스뱅크] 12/21 김*수님한테서 500,000원 송금 완료", SmsType.INCOME)
        assertTransaction("[토스뱅크] 12/21 내가 김*수님에게 500,000원을 송금 완료", SmsType.PAYMENT)
        assertTransaction("[신한은행] 12/21 출금 500,000원\n입금계좌번호 1234", SmsType.PAYMENT)
        assertTransaction("[신한은행] 12/21 입금 500,000원\n출금계좌번호 1234", SmsType.INCOME)
    }

    @Test
    fun rejectedAndPendingTransactionsDoNotReachExpenseOrIncomeParsing() {
        val notices = listOf(
            "스마일카드승인 거절 30,000원 일시불 12/12 22:20 테스트가게",
            "스마일카드승인거절 30,000원 일시불 12/12 22:20 테스트가게",
            "[KB]12/12 22:20\n1234*567\n출금거절\n30,000\n잔액100",
            "[KB] 12/12 22:20 체크카드 출금\n보류 30,000원",
            "[신한은행] 12/21 입금 500,000원 처리 실패",
            "[신한은행] 12/21 입금 예정 500,000원",
            "[신한은행] 12/21 입금 500,000원 처리 대기",
            "[토스뱅크] 송금 500,000원 처리 중",
            "[우리은행] 12/21 12:34 이체가 거절되었습니다 50,000원",
            "[현대카드] 12/21 30,000원 승인요청",
            "[신한카드] 12/21 30,000원 승인 한도초과",
            "[신한카드] 12/21 30,000원 미승인",
            "[국민은행] 12/21 11:00 카드대금 500,000원 출금실패"
        )
        for (body in notices) {
            assertTrue(body, preFilter.isObviouslyNonPayment(body))
            assertEquals(body, SmsType.SKIP, filter.classify(body).first)
            assertEquals(body, SmsType.SKIP, AppNotificationTypeClassifier.classify(body))
            assertNull(body, AppNotificationTransactionParser.parseExpense(body, "가상은행", "test.bank"))
            assertEquals(body, 0, SmsIncomeParser.extractIncomeAmount(body))
        }
    }

    @Test
    fun transactionWordsInStoresOrHelpTextDoNotBlockSuccessfulDebits() {
        for (body in listOf(
            "스마일카드승인 김*수 30,000원 일시불 12/12 22:20 예정약국",
            "[신한카드] 승인 30,000원 오류동서점 12/12 22:20",
            "[신한카드] 12/12 승인 30,000원 대기식당",
            "[신한카드] 12/12 승인 30,000원 실패없는서점",
            "[신한카드] 12/12 승인 30,000원 테스트상점\n거절 문의는 고객센터",
            "[KB]12/12 22:20\n1234*567\n출금\n30,000\n잔액100"
        )) {
            assertTransaction(body, SmsType.PAYMENT)
        }
    }

    @Test
    fun cardBillShortcutCannotOverrideFailureCancellationOrUserExclusion() {
        val bill = "[국민은행] 12/21 11:00 카드대금 500,000원 출금"
        assertFalse(StatsExclusionClassifier.isCardBillDebitText(bill + "실패"))
        assertFalse(StatsExclusionClassifier.isCardBillDebitText(bill + "취소"))
        assertTransaction(bill + "취소", SmsType.INCOME)
        assertEquals("환불", SmsIncomeParser.extractIncomeType(bill + "취소"))
        assertEquals(500_000, SmsIncomeParser.extractIncomeAmount(bill + "취소"))
        assertTransaction(bill + " 완료", SmsType.PAYMENT)
        assertTrue(StatsExclusionClassifier.isCardBillDebitText(bill + " 완료"))
        filter.setUserExcludeKeywords(setOf("국민은행"))
        assertEquals(SmsType.SKIP, filter.classify(bill + " 완료").first)
    }

    @Test
    fun outgoingTransfersAndAccountLabelsAreNotDeposits() {
        for (body in listOf(
            "[토스뱅크] 테스트님에게 500,000원 송금 완료",
            "[우리은행] 12/21 11:00 출금 500,000원 입금계좌 테스트",
            "[우리은행] 12/21 11:00 입금 계좌 테스트 출금 500,000원",
            "[토스뱅크] 12/21 11:00 500,000원을 송금했습니다"
        )) {
            assertTransaction(body, SmsType.PAYMENT)
        }
        for (body in listOf(
            "[토스뱅크] 12/21 11:00 송금 500,000원",
            "[신한은행] 12/21 11:00 입금계좌 안내 500,000원"
        )) {
            assertEquals(body, SmsType.SKIP, filter.classify(body).first)
            assertEquals(body, SmsType.SKIP, AppNotificationTypeClassifier.classify(body))
        }
    }

    @Test
    fun incomingTransfersRefundsAndRealDepositsKeepTheirDirection() {
        for (body in listOf(
            "[토스뱅크] 테스트님에게서 500,000원 송금받음",
            "[토스뱅크] 테스트님으로부터 500,000원 송금 받았습니다",
            "[우리은행] 12/21 입금 500,000원 출금계좌 테스트",
            "[신한은행] 12/21 입금 500,000원 처리 완료",
            "[KB국민카드] 원승인 600,000원 부분취소 500,000원"
        )) {
            assertTransaction(body, SmsType.INCOME)
            assertEquals(body, 500_000, SmsIncomeParser.extractIncomeAmount(body))
        }
    }

    private fun assertTransaction(body: String, expected: SmsType) {
        assertFalse(body, preFilter.isObviouslyNonPayment(body))
        assertFalse(body, preFilter.lacksPaymentRequirements(body))
        assertEquals(body, expected, filter.classify(body).first)
        assertEquals(body, expected, AppNotificationTypeClassifier.classify(body))
    }
}

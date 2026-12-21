package com.sanha.moneytalk.core.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class BankMessagePolicyTest {
    private val preFilter = SmsPreFilter()
    private val filter = SmsIncomeFilter()

    @Test
    fun digits080InsideTransactionsAreNotOptOutNumbers() {
        listOf(
            "[카카오뱅크] 카드결제\n홍*동(0800)\n12/14 14:05\n10,080원\n상점\n잔액 -110,080원",
            "[KB]12/14 14:30\n123080**789\n서점\n체크카드출금\n8,900\n잔액1,080,454",
            "[KB국민카드] 1080 승인 12/14 14:35 10800원 예시가게",
            "[카카오뱅크] 12/14 14:35 승인 0801234567원 예시가게"
        ).forEach { body ->
            assertFalse(body, preFilter.isObviouslyNonPayment(body))
            assertFalse(body, preFilter.lacksPaymentRequirements(body))
            assertEquals(body, SmsType.PAYMENT, filter.classify(body).first)
        }
        listOf(
            "KB국민카드 승인 시 1,000원 환불 (광고)",
            "KB국민카드 5,000원 입금 무료 수신 거부 080-111-2222",
            "카카오뱅크 50,000원 입금 인증번호 123456",
            "KB국민카드 승인하면 5,000원 환불 080-123-4567"
        ).forEach { body -> assertTrue(body, preFilter.isObviouslyNonPayment(body)) }
    }

    @Test
    fun voucherUsageWithoutAChargeIsNotAPayment() {
        listOf("신용카드 대금 미청구", "체크카드 계좌 미출금").forEach { note ->
            val body = "[예시 지원]\n10,000원 사용\n12/14 14:01\n가상상점\n※$note"
            assertTrue(preFilter.isObviouslyNonPayment(body))
            assertEquals(SmsType.SKIP, filter.classify(body).first)
            assertEquals(SmsType.SKIP, AppNotificationTypeClassifier.classify(body))
        }
    }

    @Test
    fun schedulesAndRejectedRefundsNeverProduceMoney() {
        listOf(
            "환불 예정입니다", "승인취소 거절", "취소 실패", "결제 취소 요청 접수", "환불 처리 중",
            "환불이 취소되었습니다", "입금이 취소되었습니다", "환불 보류", "승인취소 미처리", "환불 무효",
            "환불 신청 완료", "승인 취소 불가", "결제취소 접수완료", "환불 접수", "취소 대기", "입금 취소", "환불이 예정되어 있습니다"
        ).forEach { status ->
            val body = "[KB국민카드] 12/14 17:32 예시상점 21,000원 $status"
            assertEquals(status, SmsType.SKIP, filter.classify(body).first)
            assertEquals(status, SmsType.SKIP, AppNotificationTypeClassifier.classify(body))
            assertEquals(status, 0, SmsIncomeParser.extractIncomeAmount(body))
        }
    }

    @Test
    fun kbBankBareAmountsAcceptOnlyExplicitTransactionLines() {
        val header = "[KB]12/14 14:15\n123456**789\n"
        for (line in listOf("출금취소 8,900", "출금 취소：8,900", "출금취소\n8,900", "출금취소\n+8900")) {
            val body = header + line + "\n잔액1,783,454"
            assertEquals(body, SmsType.INCOME, filter.classify(body).first)
            assertEquals(8_900, SmsIncomeParser.extractIncomeAmount(body))
        }
        assertEquals(0, SmsIncomeParser.extractIncomeAmount(header + "출금취소\n잔액 8,900"))
        assertEquals(0, SmsIncomeParser.extractIncomeAmount(header + "출금취소\n원승인 8,900"))
        assertEquals(0, SmsIncomeParser.extractIncomeAmount(header + "출금취소\n승인번호 123456"))
    }

    @Test
    fun preferTransactionAmountToOriginalOrBalance() {
        mapOf(
            "원승인 30,000원 부분취소 5,000원" to 5_000,
            "부분 취소 5,000 원 원승인 30,000원" to 5_000,
            "결제금액 30,000원 부분취소금액 5,000원" to 5_000,
            "기존 결제금액 30,000원 중 5,000원 부분취소" to 5_000,
            "승인취소 15,990 원 누적 88,000원" to 15_990,
            "카드결제취소\n홍*동(1234)\n12/14 13:58\n12,300원\n테스트상점\n잔액 -87,700원" to 12_300,
            "잔액 1,080,000원 출금취소 8,900원" to 8_900,
            "체크카드출금\n출금취소\n19,800\n잔액1,803,254" to 19_800,
            "출금취소\n50\n잔액 123,450원" to 50,
            "환불 완료 30 원 잔액 3,000원" to 30,
            "환불금액 12,000원이 입금되었습니다" to 12_000,
            "원승인 40,000원 부분취소 잔액 8,000원" to 0,
            "취소 완료 잔액 87,700원" to 0,
            "취소 완료\n잔액\n87,700" to 0,
            "취소 완료 누적 88,000원" to 0
        ).forEach { (detail, amount) ->
            val body = "[KB국민카드] 12/14 16:32 예시상점 $detail"
            assertEquals(detail, amount, SmsIncomeParser.extractIncomeAmount(body))
            if (amount > 0) {
                assertFalse(detail, preFilter.isObviouslyNonPayment(body))
                assertEquals(detail, SmsType.INCOME, filter.classify(body).first)
                assertEquals(detail, "환불", SmsIncomeParser.extractIncomeType(body))
            }
        }
        val deposit = "[카카오뱅크] 12/14 17:37 입금 32,000 원 달빛서점 잔액 243,000원"
        assertEquals(32_000, SmsIncomeParser.extractIncomeAmount(deposit))
        assertEquals("달빛서점", SmsIncomeParser.extractIncomeSource(deposit))
        assertEquals(0, SmsIncomeParser.extractIncomeAmount("카카오뱅크 입금 잔액 243,000원"))
    }

    @Test
    fun explicitMerchantCancellationDepositIsNotDiscarded() {
        val body = "[KB] 12/14 12:12 가맹점이용취소 입금 4,800원 잔액 15,000원"
        assertFalse(SmsPreFilter().isObviouslyNonPayment(body))
        assertEquals(SmsType.INCOME, SmsIncomeFilter().classify(body).first)
        assertEquals(4_800, SmsIncomeParser.extractIncomeAmount(body))
        assertEquals("환불", SmsIncomeParser.extractIncomeType(body))
        assertEquals(SmsType.SKIP, SmsIncomeFilter().classify("$body 입금 예정").first)
    }

    @Test
    fun kbCheckingRefundKeepsTheStoreBeforeTheWithdrawalLabel() {
        val body = "[Web발신]\n[KB]12/15 10:28\n123456**789\n동네문구점\n체크카드출금\n출금취소\n3,460\n잔액2,092,000"
        assertEquals("동네문구점", SmsIncomeParser.extractIncomeSource(body))
        assertEquals(3_460, SmsIncomeParser.extractIncomeAmount(body))
        val spaced = body.replace("동네문구점", "동네 문구점").replace("\n", "\r\n")
        assertEquals("동네 문구점", SmsIncomeParser.extractIncomeSource(spaced))
    }

    @Test
    fun kbCheckingRefundWithoutClearStoreLeavesSourceEmpty() {
        val header = "[KB]12/15 10:28\n123456**789\n"
        val tail = "체크카드출금\n출금취소\n3,460\n잔액2,092,000"
        for (line in listOf("", "홍*동님\n", "잔액 15,000원\n", "고객명\n", "999999**000\n", "12/15 10:28\n")) {
            assertEquals("", SmsIncomeParser.extractIncomeSource(header + line + tail))
        }
    }

    @Test
    fun refundMerchantDoesNotUsePersonalNamesOrBalances() {
        mapOf(
            "[카카오뱅크] 카드결제취소\n홍*동(1234)\n12/14 13:58\n12,300원\n달빛 상점\n잔액 18,000원" to "달빛 상점",
            "KB국민카드 12/14 16:32 푸른서점 원승인 30,000원 부분취소 5,000원" to "푸른서점",
            "[KB국민카드] 1234 홍*동님 예시상점 11월28일 이용건 12월02일 취소 완료(-15,990원)" to "예시상점",
            "KB국민카드 12/14 16:20 바다문구 9,900원 승인취소" to "바다문구",
            "[KB]12/14 15:13\n123456**789\n출금취소\n8,900\n잔액1,089,354" to "",
            "[카카오뱅크] 카드결제취소\n12,300원\n홍*동님\n잔액 87,700원" to "",
            "[카카오뱅크] 카드결제취소\n12,300원\n잔액 87,700원" to ""
        ).forEach { (body, source) -> assertEquals(source, SmsIncomeParser.extractIncomeSource(body)) }
    }

    @Test
    fun cancellationUsesCompletionDateInBothSpellingsAndAcrossYears() {
        val timestamp = Calendar.getInstance().apply {
            clear()
            set(2026, Calendar.JANUARY, 5, 19, 12)
        }.timeInMillis
        listOf(
            "12월28일 이용건 01월02일 취소완료" to "2026-01-02 19:12",
            "12월28일 이용건 01월02일 취소 완료" to "2026-01-02 19:12",
            "12/28 이용건 01/02 취소완료" to "2026-01-02 19:12",
            "12/28 03:01 이용건 01/02 16:20 취소 완료" to "2026-01-02 16:20",
            "12/28 이용건 12/31 취소완료" to "2025-12-31 19:12"
        ).forEach { (detail, date) ->
            val body = "[KB국민카드] 1234 홍*동님 예시상점 $detail(-15,990원)"
            assertEquals(detail, SmsType.INCOME, filter.classify(body).first)
            assertEquals(detail, 15_990, SmsIncomeParser.extractIncomeAmount(body))
            assertEquals(detail, date, SmsIncomeParser.extractDateTime(body, timestamp))
        }
    }

    @Test
    fun providerAndBroadcastUseTheSameSentTimeWithoutMergingRepeatPurchases() {
        val body = "KB국민체크1234\n승인\n7,200원\n테스트카페\n고객명\n홍*동님\n승인시각\n12/14 16:01"
        val first = SmsInput.fromInbox("1588-1688", body, 1_010_020, 1_000_000)
        assertEquals(SmsInput.key("15881688", body, 1_000_000), first.id)
        assertEquals(SmsInput.key("15881688", body, 1_010_020), first.previousId)
        val another = SmsInput.fromInbox("1588-1688", body, 1_015_020, 1_005_000)
        assertFalse(first.id == another.id)
        listOf(0L, -1L, 1_999_999L).forEach { invalid ->
            val row = SmsInput.fromInbox("15881688", body, 1_010_020, invalid)
            assertEquals(first.previousId, row.id)
            assertEquals(null, row.previousId)
        }
    }

    @Test
    fun inboxDelaysDoNotChangeIdentityOrExpandFuzzyDedupe() {
        val sent = 1_797_257_447_000L
        val body = "카카오뱅크 카드결제 12,300원"
        val expected = SmsInput.key("15993333", body, sent)
        for (delay in listOf(66_170L, 89_494L, 3_600_000L, 86_400_000L, 604_800_000L)) {
            val row = SmsInput.fromInbox("1599-3333", body, sent + delay, sent)
            assertEquals(expected, row.id)
            assertEquals(SmsInput.key("15993333", body, sent + delay), row.previousId)
            assertFalse(row.id == SmsInput.fromInbox("15993333", body, sent + delay, sent + 1_000).id)
        }
        for (invalid in listOf(0L, sent / 1000, sent + 60_001, sent - 604_800_001)) {
            val row = SmsInput.fromInbox("15993333", body, sent, invalid)
            assertEquals(expected, row.id)
            assertEquals(null, row.previousId)
        }
    }

    @Test
    fun userExclusionsApplyToRefundsToo() {
        filter.setUserExcludeKeywords(setOf("예시상점"))
        assertEquals(SmsType.SKIP, filter.classify("KB국민카드 예시상점 5,000원 취소완료").first)
    }
}

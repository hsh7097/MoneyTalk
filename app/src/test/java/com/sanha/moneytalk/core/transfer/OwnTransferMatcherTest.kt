package com.sanha.moneytalk.core.transfer

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.database.entity.isIncludedInExpenseStats
import com.sanha.moneytalk.core.refund.earnedIncome
import com.sanha.moneytalk.core.sms.SmsInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnTransferMatcherTest {
    private val at = 1_797_300_000_000L
    private val month = at - 60_000..at + 60_000
    private val outBody = "[카카오뱅크] 12/15 12:00 출금 50,000원\n가상계좌\n잔액 60,000원"
    private val inBody = "[KB]12/15 12:00\n123456**789\n예시\n입금\n50,000\n잔액 130,000"

    private fun withdrawal(time: Long = at, body: String = outBody, sender: String = "15993333") = ExpenseEntity(
        id = 1, amount = 50_000, storeName = "가상계좌", category = "미분류", cardName = "카카오뱅크",
        originalSms = body, senderAddress = sender, smsId = SmsInput.key(sender, body, time), dateTime = at
    )

    private fun deposit(gap: Long = 0, body: String = inBody, sender: String = "16449999") = IncomeEntity(
        id = 2, amount = 50_000, type = "입금", source = "예시", description = "예시 입금",
        originalSms = body, senderAddress = sender, smsId = SmsInput.key(sender, body, at + gap),
        dateTime = at, isRecurring = false
    )

    private fun suggestions(out: ExpenseEntity = withdrawal(), incoming: IncomeEntity = deposit()) =
        OwnTransferMatcher.review(listOf(out), listOf(incoming), month).candidates

    @Test
    fun twoSecondsInclusiveInEitherDeliveryOrder() {
        for (gap in listOf(-2_000L, -1_999L, 0L, 1L, 2_000L)) {
            assertEquals(kotlin.math.abs(gap), suggestions(incoming = deposit(gap)).single().gapMillis)
        }
        assertTrue(suggestions(incoming = deposit(-2_001L)).isEmpty())
        assertTrue(suggestions(incoming = deposit(2_001L)).isEmpty())
    }

    @Test
    fun longerDelayRequiresAdditionalEvidenceAndStopsAtThirtySeconds() {
        val own = withdrawal(body = "내 계좌 이체 50,000원")
        assertTrue(suggestions(own, deposit(30_000)).isNotEmpty())
        assertTrue(suggestions(own, deposit(-30_001)).isEmpty())
        assertTrue(suggestions(incoming = deposit(25_000)).isEmpty())
        val named = withdrawal(body = "홍*동 송금 50,000원")
        assertTrue(suggestions(named, deposit(12_500, "홍*동 입금 50,000원")).isNotEmpty())
        assertTrue(suggestions(named, deposit(12_500, "김*동 입금 50,000원")).isEmpty())
        assertTrue(suggestions(withdrawal(body = "출금 123456**789 50,000원"), deposit(25_000)).isNotEmpty())
    }

    @Test
    fun minuteOrDatabaseCreationTimeIsNeverUsedAsProof() {
        for (key in listOf("manual_$at", "app:sample_${at}_7", "15993333_123_0", "", "01012345678_${at}_1")) {
            assertTrue(suggestions(withdrawal().copy(smsId = key, createdAt = at), deposit().copy(createdAt = at)).isEmpty())
        }
        assertTrue(suggestions(incoming = deposit().copy(smsId = null)).isEmpty())
        assertTrue(suggestions(incoming = deposit().copy(originalSms = "")).isEmpty())
        assertTrue(suggestions(incoming = deposit(45_000)).isEmpty())
        assertTrue(suggestions(incoming = deposit().copy(dateTime = at - 86_400_000)).isEmpty())
    }

    @Test
    fun bankCheckCardRefundAndSalaryAreNotAccountTransfers() {
        for (word in listOf("체크카드출금", "카드 승인", "승인취소", "결제", "출금취소", "자동이체", "예약", "ATM")) {
            assertTrue(word, suggestions(withdrawal(body = "출금 $word 50,000원")).isEmpty())
        }
        for (word in listOf("환불", "승인 취소", "취소 거절", "환급", "예정", "급여", "캐시백")) {
            assertTrue(word, suggestions(incoming = deposit(body = "입금 $word 50,000원")).isEmpty())
        }
        assertTrue(suggestions(incoming = deposit().copy(type = "환불")).isEmpty())
        assertTrue(suggestions(incoming = deposit().copy(refundExpenseSmsId = "purchase")).isEmpty())
        assertTrue(suggestions(incoming = deposit(sender = "15881688")).isEmpty())
        assertTrue(suggestions(withdrawal().copy(transactionType = "TRANSFER", transferDirection = "DEPOSIT")).isEmpty())
        assertTrue(suggestions(withdrawal().copy(amount = 49_999)).isEmpty())
        assertTrue(suggestions(withdrawal().copy(amount = 0), deposit().copy(amount = 0)).isEmpty())
    }

    @Test
    fun sameBankRequiresDistinctAccountsEvenForKbSenderAliases() {
        val kb = withdrawal(body = "[KB]12/15 12:00\n123456**789\n출금 50,000원", sender = "15889999")
        assertTrue(suggestions(kb, deposit()).isEmpty())
        assertTrue(suggestions(kb, deposit(body = "123456xx789 입금 50,000원")).isEmpty())
        assertTrue(suggestions(kb, deposit(body = "[KB]12/15 12:00\n987654**300\n입금 50,000원")).isNotEmpty())
        assertTrue(suggestions(kb, deposit(body = "입금 50,000원")).isEmpty())
    }

    @Test
    fun kakaoTransfersBetweenAccountsNeedDistinctSuffixesAndABankSender() {
        val out = withdrawal(body = "[카카오뱅크] 홍*동(1234) 출금 50,000원")
        fun kakao(text: String) = deposit(body = "[카카오뱅크] $text 입금 50,000원", sender = "15993333")
        assertEquals(1, suggestions(out, kakao("홍*동(9876)")).size)
        assertTrue(suggestions(out, kakao("홍*동(1234)")).isEmpty())
        assertTrue(suggestions(out, kakao("홍*동(9876) 홍*동(1234)")).isEmpty())
        assertTrue(suggestions(out, kakao("보낸분 (9876)")).isEmpty())
        assertTrue(suggestions(out, deposit(sender = "07012345678")).isEmpty())
    }

    @Test
    fun repeatedAmountsRemainOptionsAndDismissalIsPerPair() {
        val a = withdrawal()
        val b = withdrawal(at + 1100).copy(id = 3)
        val d = deposit(900)
        val e = deposit(2300).copy(id = 4)
        val options = OwnTransferMatcher.review(listOf(a, b), listOf(d, e), month)
        assertEquals(3, options.candidates.size)
        assertEquals(at, options.candidates.single { it.withdrawal == a }.withdrawalSmsTime)
        assertEquals(at + 900, options.candidates.single { it.withdrawal == a }.depositSmsTime)
        assertEquals(2, options.pendingCount)
        assertTrue(options.candidates.all { it.ambiguous })
        val denied = suggestions(b, d).single().key
        val next = OwnTransferMatcher.review(listOf(a, b), listOf(d, e), month, setOf(denied))
        assertEquals(2, next.candidates.size)
        assertTrue(next.candidates.none { it.ambiguous })
        assertEquals(denied, next.dismissed.single().key)
        assertTrue(OwnTransferMatcher.review(listOf(a), listOf(d), month, refundedKeys = setOf(a.smsId)).isEmpty)
    }

    @Test
    fun onePairSpanningTwoPeriodsCanBeReviewedFromEitherMonth() {
        val out = withdrawal(at - 1_000).copy(dateTime = at - 60_000)
        val row = deposit()
        for (range in listOf(at - 60_000 until at, at..at + 1000)) {
            assertEquals(1, OwnTransferMatcher.review(listOf(out), listOf(row), range).candidates.size)
        }
        assertTrue(OwnTransferMatcher.review(listOf(out), listOf(row), at + 1..at + 61_000).isEmpty)
    }

    @Test
    fun noTotalsChangeUntilExplicitLinkAndLinkedRowsAreNotProposedAgain() {
        val out = withdrawal()
        val incoming = deposit()
        val candidate = suggestions(out, incoming).single()
        assertTrue(candidate.withdrawal.isIncludedInExpenseStats())
        assertEquals(50_000, listOf(candidate.deposit).earnedIncome())
        val linked = out.copy(transferPeerSmsId = incoming.smsId)
        val receipt = incoming.copy(transferPeerSmsId = out.smsId)
        val review = OwnTransferMatcher.review(listOf(linked), listOf(receipt, deposit(1_200)), month)
        assertEquals(candidate.key, review.linked.single().key)
        assertTrue(review.candidates.isEmpty())
        assertFalse(linked.isIncludedInExpenseStats())
        assertEquals(0, listOf(receipt).earnedIncome())
    }
}

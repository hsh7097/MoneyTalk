package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.entity.IncomeEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefundIncomeSemanticDedupeTest {

    private val baseTime = 1_764_000_000_000L

    @Test
    fun `google play cancel notice and bank deposit are duplicate refund incomes`() {
        val deposit = income(
            source = "구글플레이",
            description = "구글플레이에서 입금",
            originalSms = """
                [Web발신]
                [KB]05/21 14:49
                801302**775
                구글플레이
                입금
                14,500
                잔액4,410,118
            """.trimIndent()
        )
        val cancelNotice = income(
            id = 2L,
            smsId = "income2",
            type = "환불",
            description = "환불",
            originalSms = "14,500원 결제 취소 KB국민체크 | 구글페이먼트코리아(일시불)"
        )

        val result = RefundIncomeSemanticDedupe.isPotentialDuplicate(
            candidate = deposit,
            existing = cancelNotice
        )

        assertTrue(result)
        assertTrue(RefundIncomeSemanticDedupe.shouldPreferCandidate(deposit, cancelNotice))
    }

    @Test
    fun `cancel notice and unrelated deposit are not duplicate even with same amount`() {
        val deposit = income(
            source = "급여",
            description = "급여에서 입금",
            originalSms = "급여 입금 14,500원"
        )
        val cancelNotice = income(
            id = 2L,
            smsId = "income2",
            type = "환불",
            description = "환불",
            originalSms = "14,500원 결제 취소 KB국민체크 | 구글페이먼트코리아(일시불)"
        )

        val result = RefundIncomeSemanticDedupe.isPotentialDuplicate(
            candidate = deposit,
            existing = cancelNotice
        )

        assertFalse(result)
    }

    @Test
    fun `two normal deposits are not refund duplicates`() {
        val first = income(source = "구글플레이", originalSms = "구글플레이 입금 14,500원")
        val second = income(
            id = 2L,
            source = "구글플레이",
            originalSms = "구글플레이 입금 14,500원",
            smsId = "income2"
        )

        val result = RefundIncomeSemanticDedupe.isPotentialDuplicate(first, second)

        assertFalse(result)
    }

    @Test
    fun `bank refund sms replaces app cancel notification with same amount and time`() {
        val bankRefund = income(
            senderAddress = "16449999",
            type = "환불",
            description = "환불",
            originalSms = """
                [Web발신]
                [KB]05/27 21:59
                801302**775
                체크카드출금
                출금취소
                19,800
                잔액1,783,454
            """.trimIndent(),
            amount = 19_800
        )
        val appNotice = income(
            id = 2L,
            smsId = null,
            senderAddress = "app:viva.republica.toss",
            type = "환불",
            description = "환불",
            originalSms = "19,800원 결제 취소 / KB국민체크 | 쿠팡(쿠페이)(일시불)",
            amount = 19_800
        )

        val result = RefundIncomeSemanticDedupe.isPotentialDuplicate(bankRefund, appNotice)

        assertTrue(result)
        assertTrue(RefundIncomeSemanticDedupe.shouldPreferCandidate(bankRefund, appNotice))
        assertFalse(RefundIncomeSemanticDedupe.shouldPreferCandidate(appNotice, bankRefund))
    }

    @Test
    fun independentRefundsAreNotDroppedForSharedWordsAmountsOrTwoCharacterPrefixes() {
        val first = income(type = "환불", originalSms = "KB국민카드 12/12 14:30 달빛서점 14,500원 승인취소 완료")
        val other = first.copy(id = 2, smsId = "other", dateTime = baseTime + 2 * 86_400_000)
        listOf("바다문구", "달빛카페", "달빛서점").forEach { store ->
            val second = other.copy(originalSms = "KB국민카드 12/14 16:20 $store 14,500원 승인취소 완료")
            assertFalse(store, RefundIncomeSemanticDedupe.isPotentialDuplicate(second, first))
        }
        assertTrue(RefundIncomeSemanticDedupe.isPotentialDuplicate(first, other.copy(
            originalSms = "KB국민카드 12/12 14:30 달빛서점 14,500원 승인취소", dateTime = baseTime
        )))
        val app = other.copy(
            senderAddress = "app:test", dateTime = baseTime, smsId = null,
            originalSms = "KB국민카드 12/12 14:30 바다문구 14,500원 승인취소 완료"
        )
        assertFalse(RefundIncomeSemanticDedupe.isPotentialDuplicate(first, app))
        assertFalse(RefundIncomeSemanticDedupe.isPotentialDuplicate(first, app.copy(
            originalSms = "카카오뱅크 달빛서점 14,500원 결제취소 완료"
        )))
        assertTrue(RefundIncomeSemanticDedupe.isPotentialDuplicate(first, app.copy(
            originalSms = "KB국민카드 12/12 14:30 달빛서점 14,500원 승인취소"
        )))
        assertFalse(RefundIncomeSemanticDedupe.isPotentialDuplicate(first, other.copy(
            originalSms = "KB국민카드 12/12 14:30 달빛서점 14,500원 승인취소 완료", dateTime = baseTime + 60_000
        )))
    }

    @Test
    fun kbCheckAndBankReversalWithExplicitSameTimeKeepCardEvidenceInEitherOrder() {
        val bank = income(
            senderAddress = "16449999", type = "환불",
            originalSms = "[KB]12/14 15:13\n123456**789\n체크카드출금\n출금취소\n14,500\n잔액1,089,354"
        )
        val card = income(
            id = 2, smsId = "card", senderAddress = "15881688", type = "환불", source = "초록마켓",
            originalSms = "KB국민체크1234\n승인취소\n14,500원\n초록마켓\n고객명\n홍*동님\n승인시각\n12/14 15:13"
        )
        assertTrue(RefundIncomeSemanticDedupe.isPotentialDuplicate(bank, card))
        assertTrue(RefundIncomeSemanticDedupe.isPotentialDuplicate(card, bank))
        assertTrue(RefundIncomeSemanticDedupe.shouldPreferCandidate(card, bank))
        assertFalse(RefundIncomeSemanticDedupe.shouldPreferCandidate(bank, card))
        for (different in listOf(
            bank.copy(dateTime = baseTime + 60_000),
            bank.copy(source = "노을마켓"),
            bank.copy(senderAddress = "15993333"),
            bank.copy(originalSms = "[KB] 출금취소\n14,500\n잔액1,089,354")
        )) assertFalse(RefundIncomeSemanticDedupe.isPotentialDuplicate(different, card))
        assertFalse(RefundIncomeSemanticDedupe.isPotentialDuplicate(
            bank, card.copy(originalSms = "KB국민카드 12/14 15:13 초록마켓 14,500원 승인취소")
        ))
    }

    @Test
    fun repeatedKbRefundTextsWithNoBalanceAreNotProofOfRedelivery() {
        val body = "KB국민체크1234\n승인취소\n14,500원\n초록마켓\n고객명\n홍*동님\n승인시각\n12/14 15:13"
        val first = income(
            id = 1, smsId = SmsInput.key("15881688", body, baseTime), senderAddress = "15881688",
            type = "환불", source = "초록마켓", originalSms = body
        )
        val second = first.copy(id = 2, smsId = SmsInput.key(first.senderAddress, body, baseTime + 22_000))
        assertFalse(RefundIncomeSemanticDedupe.isPotentialDuplicate(first, second))
    }

    @Test
    fun kbAccountMatchingRequiresTheSamePrintedTimeAndHandlesInlineReversals() {
        val card = income(
            id = 2, smsId = "card", senderAddress = "15881688", type = "환불", source = "초록마켓",
            originalSms = "KB국민체크1234\n승인취소\n14,500원\n초록마켓\n고객명\n홍*동님\n승인시각\n12/14 15:13"
        )
        for (line in listOf("출금취소 14,500", "출금 취소：14,500원", "출금취소\n+14,500")) {
            val bank = income(
                senderAddress = "16449999", type = "환불",
                originalSms = "[KB]12/14 15:13\n123456**789\n$line\n잔액1,089,354"
            )
            assertTrue(line, RefundIncomeSemanticDedupe.isPotentialDuplicate(bank, card))
            assertTrue(line, RefundIncomeSemanticDedupe.shouldPreferCandidate(card, bank))
        }
        val different = income(
            senderAddress = "16449999", type = "환불",
            originalSms = "[KB]12/14 15:14\n123456**789\n출금취소\n14,500\n잔액1,089,354"
        )
        assertFalse(RefundIncomeSemanticDedupe.isPotentialDuplicate(different, card))
    }

    private fun income(
        id: Long = 1L,
        smsId: String? = "income1",
        amount: Int = 14_500,
        type: String = "입금",
        source: String = "",
        description: String = type,
        originalSms: String,
        dateTime: Long = baseTime,
        senderAddress: String = "15889955"
    ): IncomeEntity {
        return IncomeEntity(
            id = id,
            smsId = smsId,
            amount = amount,
            type = type,
            source = source,
            description = description,
            isRecurring = false,
            dateTime = dateTime,
            originalSms = originalSms,
            senderAddress = senderAddress,
            category = "미분류"
        )
    }
}

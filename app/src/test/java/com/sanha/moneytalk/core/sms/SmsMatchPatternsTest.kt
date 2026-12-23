package com.sanha.moneytalk.core.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsMatchPatternsTest {
    @Test
    fun firstRecognizedBankTagWins() {
        assertEquals("신한카드", SmsMatchPatterns.extractBankTag("[Web발신]\n[신한카드] [신한]"))
        assertEquals("KB", SmsMatchPatterns.extractBankTag("[국외발신] [KB]"))
        assertNull(SmsMatchPatterns.extractBankTag("[Web발신] KB 승인"))
    }

    @Test
    fun numbersAndDatesAreMatchedAsWholeFields() {
        assertTrue(SmsMatchPatterns.isNumberOnly("12,300"))
        assertTrue(SmsMatchPatterns.isNumberOnly("123-45 67"))
        assertFalse(SmsMatchPatterns.isNumberOnly("24시 서점"))
        for (field in listOf("1/2", "04.24 9:05", "11-30 23:59", "13:45")) {
            assertTrue(field, SmsMatchPatterns.isDateOrTime(field))
        }
        assertFalse(SmsMatchPatterns.isDateOrTime("04/24 서점"))
        assertFalse(SmsMatchPatterns.isDateOrTime("3,500"))
    }

    @Test
    fun onlyAnIsolatedWithdrawalLineAllowsDebitFallback() {
        for (body in listOf("출금", "출금\n3,500", "상호\n출금", "상호\n출금\n3,500")) {
            assertTrue(body, SmsMatchPatterns.hasDebitLine(body))
        }
        for (body in listOf("자동출금", "출금예정", "출금 3,500원", "상호\n 출금\n3,500")) {
            assertFalse(body, SmsMatchPatterns.hasDebitLine(body))
        }
    }

    @Test
    fun learnedRuleKeepsBankFallbackAndRejectsTimeAsMerchant() {
        val matcher = SmsPatternMatcher(InMemorySmsPatternDao(), RemoteSmsRuleRepository(null), SmsEmbeddingService())
        fun parse(store: String, action: String = "출금") = matcher.parseWithRegex(
            smsBody = "[Web발신]\r\n[우리]\r\n1234\r\n$store\r\n$action\r\n3,500원\r\n잔액9,000원",
            smsTimestamp = 0L,
            amountRegex = """(?:출금|승인)\s*([\d,]+)원""",
            storeRegex = """\n([^\n]+)\n(?:출금|승인)""",
            cardRegex = """\n(\d{4})\n"""
        )

        val debit = requireNotNull(parse("123456"))
        assertEquals("우리", debit.cardName)
        assertEquals("계좌출금", debit.storeName)
        assertEquals(3_500, debit.amount)
        assertEquals("서점 2호점", parse("서점 2호점")?.storeName)
        assertEquals("가", parse("가")?.storeName)
        assertNull(parse("123456", "승인"))
        assertNull(parse("13:45"))
    }
}

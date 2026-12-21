package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.entity.SmsPatternEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsNonPaymentPatternTest {
    private val embeddings = SmsEmbeddingService()
    private val engine = SmsTemplateEngine(embeddings)
    private val rejected = "[우리]12/12 22:20\n1234*567\n한도초과\n출금\n3,500원\n잔액87,000원"
    private val approved = "[우리]12/15 12:12\n1234*555\n테스트상점\n출금\n9,100원\n잔액19,000원"

    @Test
    fun rejectionIsNotAStoreAndIsBlockedBeforeMatching() {
        for (word in listOf("한도초과", "한도 초과", "잔액부족", "거절", "처리 중", "실패", "미승인")) {
            assertFalse(word, engine.isLikelyStoreName(word))
            assertTrue(engine.templateize(rejected.replace("한도초과", word)).contains(word))
        }
        assertTrue(engine.isLikelyStoreName("테스트상점"))
        assertTrue(SmsPreFilter().isObviouslyNonPayment(rejected))
        assertFalse(SmsPreFilter().isObviouslyNonPayment(approved))
    }

    @Test
    fun matchingTemplateFromAnotherSenderOrUnknownAddressCannotHideAPayment() = runBlocking {
        for (other in listOf("15885000", "+82-1588-5000", "")) {
            val result = match("15995000", other, approved, approved)
            assertEquals(listOf(approved), result.unmatched.map { it.input.body })
        }
        val oldTemplate = "[우리]{DATE} {TIME}\n{CARD_NUM}\n{STORE}\n출금\n{AMOUNT}원\n잔액{AMOUNT}원"
        assertEquals(1, match("15995000", "15885000", oldTemplate, approved).unmatched.size)
        assertEquals(1, match("15995000", "15995000", oldTemplate, approved).unmatched.size)
        assertEquals(1, match("15995000", "15885000", rejected, approved).unmatched.size)
        assertEquals(1, match("15995000", "15995000", rejected, approved).unmatched.size)
    }

    @Test
    fun confirmedNonPaymentStillMatchesTheSameNationalNumber() = runBlocking {
        val notice = "[우리] 교통카드 이용안내 3건 총 10,000원"
        for (same in listOf("15995000", "1599-5000", "+82-1599-5000", "82 1599 5000")) {
            assertTrue(same, match("15995000", same, notice, notice).unmatched.isEmpty())
            assertEquals(1, match(same, "15885000", notice, notice).unmatched.size)
        }
        assertEquals(1, match("", "", notice, notice).unmatched.size)
    }

    private suspend fun match(stored: String, address: String, sample: String, body: String): SmsPatternMatcher.MatchResult {
        val dao = InMemorySmsPatternDao()
        val template = engine.templateize(sample)
        dao.insert(SmsPatternEntity(
            smsTemplate = template, senderAddress = stored, isPayment = false,
            embedding = requireNotNull(embeddings.createEmbedding(template))
        ))
        val target = engine.templateize(body)
        val input = EmbeddedSms(
            SmsInput("test", body, address, 0), target, requireNotNull(embeddings.createEmbedding(target))
        )
        val result = SmsPatternMatcher(dao, RemoteSmsRuleRepository(null), embeddings).matchPatterns(listOf(input))
        assertTrue(result.matched.isEmpty())
        assertTrue(result.regexFailed.isEmpty())
        return result
    }
}

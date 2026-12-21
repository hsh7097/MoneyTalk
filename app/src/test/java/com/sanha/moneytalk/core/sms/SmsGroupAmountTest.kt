package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.entity.SmsPatternEntity
import com.sanha.moneytalk.core.sms.GeminiSmsExtractor.LlmRegexResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsGroupAmountTest {
    private val embeddings = SmsEmbeddingService()
    private val engine = SmsTemplateEngine(embeddings)
    private val debit = "[신한]12/12 22:20\n1234*567\n테스트상점\n출금\n3,500\n잔액87,000원"
    private val storePattern = """\n([^\n]+)\n출금"""

    private fun member(index: Int, body: String = debit): EmbeddedSms {
        val input = SmsInput("test-$index", body, "15998000", 1_798_000_000_000L + index)
        val template = engine.templateize(body)
        return EmbeddedSms(input, template, requireNotNull(embeddings.createEmbedding(template)))
    }

    private fun matcher(dao: InMemorySmsPatternDao) =
        SmsPatternMatcher(dao, RemoteSmsRuleRepository(null), embeddings)

    private fun classifier(dao: InMemorySmsPatternDao, extractor: StubExtractor) =
        SmsGroupClassifier(dao, extractor, matcher(dao), engine, SmsRuleCounters(null))

    @Test
    fun oneFourAndFiveMessagesLearnOnlyTheDebitAndReuseItWithoutExternalCalls() = runBlocking {
        for (size in listOf(1, 4, 5)) {
            val members = List(size) { index -> member(index, debit.replace("3,500", "3,50$index")) }
            val dao = InMemorySmsPatternDao()
            val extractor = StubExtractor()
            val result = classifier(dao, extractor).classifyUnmatched(members)
            assertEquals("members=$size", List(size) { 3_500 + it }, result.results.map { it.analysis.amount })
            assertEquals(1, result.learnedPatternCount)
            assertEquals(3_500, dao.getSingle().parsedAmount)
            assertEquals(1, extractor.representativeCalls)
            assertEquals(if (size >= 5) 1 else 0, extractor.regexCalls)
            assertEquals(0, extractor.batchCalls)
            val later = member(7, debit.replace("3,500", "9,100").replace("87,000", "19,000"))
            val reused = matcher(dao).matchPatterns(listOf(later))
            assertEquals(listOf(9_100), reused.matched.map { it.analysis.amount })
        }
    }

    @Test
    fun nonTransactionAmountsNeverPassThroughLearnedOrRemoteRules() = runBlocking {
        val dao = InMemorySmsPatternDao()
        val matcher = matcher(dao)
        val old = member(0)
        dao.insert(SmsPatternEntity(
            smsTemplate = old.template, senderAddress = old.input.address, embedding = old.embedding,
            parsedAmount = 87_000, amountRegex = """([\d,]+)원""", storeRegex = storePattern
        ))
        val match = matcher.matchPatterns(listOf(old))
        assertTrue(match.matched.isEmpty())
        assertEquals(listOf(old), match.regexFailed)
        for (label in listOf("잔액", "잔고", "잔액 -", "누적 ", "누계\n", "이용한도", "수수료 ", "원승인금액: ")) {
            val body = debit.replace("잔액", label)
            assertNull(label, matcher.parseWithRegex(body, 0L, """([\d,]+)원""", storePattern))
            assertEquals(3_500, matcher.parseWithRegex(body, 0L, """출금\s*([\d,]+)""", storePattern)?.amount)
            assertEquals(3_500, AppNotificationTransactionParser.parseExpense(body, "신한", "test.bank")?.amount)
        }
    }

    @Test
    fun decimalFragmentsAndBalanceOnlyAreNotTransactionAmounts() {
        val matcher = matcher(InMemorySmsPatternDao())
        val foreign = "KB국민체크1234 해외승인\n홍*동님\n19.95(USD) 12/20 12:34\nEXAMPLE SHOP\n누적 123,450원"
        for (regex in listOf("""(19)""", """(95)""", """(19.95)""", """([\d,]+)원""")) {
            assertNull(regex, matcher.parseWithRegex(foreign, 0L, regex, "(EXAMPLE SHOP)"))
        }
        assertNull(AppNotificationTransactionParser.parseExpense("출금 알림\n잔액 87,000원", "신한", "test.bank"))
        assertEquals(3_500, AppNotificationTransactionParser.parseExpense(
            "신한 잔액 87,000원 출금 3,500원 테스트상점", "신한", "test.bank"
        )?.amount)
    }

    @Test
    fun approximateAmountsAndCurrencyLabelsAreNotFinalSettlements() {
        val header = "KB국민체크1234 해외승인 19.95(USD) 12/20 12:34 EXAMPLE SHOP"
        val extra = listOf(
            "누적 KRW 123,450", "이용한도 ₩123,450", "약 KRW 28,500", "원화 환산액 28,500원",
            "예상 원화 결제금액 28,500원", "원화 결제금액 28,500원 (예상)", "참고용 KRW 28,500",
            "적용환율 KRW 1,430", "환율 1 USD = KRW 1,430", "원화 결제금액 약 28,500원",
            "원화 결제금액 28,500원\n원화 결제금액 29,500원"
        )
        assertEquals(emptyList<String>(), extra.filter { PaymentAmountPolicy.find("$header\n$it") != null })
        assertEquals(28_500, PaymentAmountPolicy.find("$header\n원화 결제금액 28,500원")?.value)
        assertEquals(28_500, PaymentAmountPolicy.find("$header\n적용환율 KRW 1,430\n원화 결제금액 28,500원")?.value)
        val settled = "$header\n원화 결제금액 KRW 28,500"
        assertEquals(28_500, PaymentAmountPolicy.confirmedWon(settled)?.value)
        assertEquals(SmsType.PAYMENT, AppNotificationTypeClassifier.classify(settled))
        assertEquals(28_500, AppNotificationTransactionParser.parseExpense(settled, "KB국민", "test.kb")?.amount)
    }

    @Test
    fun ambiguousAndRepeatedValuesRequireTheActualCaptureLocation() {
        assertNull(PaymentAmountPolicy.find("출금 3,500원 출금 3,600원 잔액 90,000원"))
        val body = debit.replace("87,000", "3,500")
        val balance = requireNotNull(Regex("""잔액([\d,]+)원""").find(body))
        val actual = requireNotNull(Regex("""출금\s*([\d,]+)""").find(body))
        assertNull(PaymentAmountPolicy.captured(body, balance.groups[1]))
        assertEquals(3_500, PaymentAmountPolicy.captured(body, actual.groups[1]))
    }

    @Test
    fun unavailableExtractorRetriesOnlyOnceWithoutLearningOrReturningAPayment() = runBlocking {
        val dao = InMemorySmsPatternDao()
        val extractor = StubExtractor(unavailable = true)
        val result = classifier(dao, extractor).classifyUnmatched(listOf(member(0)))
        assertEquals(2, extractor.representativeCalls)
        assertEquals(0, extractor.regexCalls)
        assertEquals(0, extractor.batchCalls)
        assertTrue(result.results.isEmpty())
        assertEquals(0, result.learnedPatternCount)
        assertEquals(0, dao.getPatternCount())
    }

    @Test
    fun wrongRepresentativeCannotBeLearnedOrRecoveredAsPayment() = runBlocking {
        for (amount in listOf(87_000, 999_999)) {
            val dao = InMemorySmsPatternDao()
            val extractor = StubExtractor(amount)
            val classifier = classifier(dao, extractor)
            val inputs = listOf(member(0))
            val result = classifier.classifyUnmatched(inputs)
            assertTrue(result.results.isEmpty())
            assertEquals(0, result.learnedPatternCount)
            assertEquals(0, dao.getPatternCount())
            val (recovered, pending) = classifier.batchExtractRegexFailed(inputs)
            assertTrue(recovered.isEmpty())
            assertEquals(inputs, pending)
        }
    }

    @Test
    fun generatedRegexDisagreeingWithRepresentativeDoesNotPropagate() = runBlocking {
        val dao = InMemorySmsPatternDao()
        val wrong = LlmRegexResult(true, """추가금액\s*([\d,]+)원""", storePattern)
        val extractor = StubExtractor(generated = wrong)
        val members = List(5) { member(it, "$debit\n추가금액 45,000원") }
        val result = classifier(dao, extractor).classifyUnmatched(members)
        assertEquals(List(5) { 3_500 }, result.results.map { it.analysis.amount })
        assertTrue(dao.getAllPatterns().none { it.amountRegex == wrong.amountRegex })
        assertEquals(0, result.learnedPatternCount)
        assertEquals(0, dao.getPatternCount())
        assertEquals(1, extractor.regexCalls)
    }

    @Test
    fun missingBatchResponsesStayPendingAfterOneRetryPerMissingMember() = runBlocking {
        val dao = InMemorySmsPatternDao()
        val extractor = StubExtractor(unavailable = true)
        val members = listOf(member(0), member(1, debit.replace("3,500", "9,100")))
        val (recovered, pending) = classifier(dao, extractor).batchExtractRegexFailed(members)
        assertTrue(recovered.isEmpty())
        assertEquals(members, pending)
        assertEquals(3, extractor.batchCalls)
        assertEquals(0, dao.getPatternCount())
    }

    @Test
    fun directBatchFallbackValidatesEveryMemberBeforeReturning() = runBlocking {
        val dao = InMemorySmsPatternDao()
        val extractor = StubExtractor(batchAmount = 87_000)
        val inputs = listOf(member(0), member(1))
        val result = classifier(dao, extractor).classifyUnmatched(inputs, forceSkipRegexAll = true)
        assertEquals(listOf(inputs.first().input), result.results.map { it.input })
        assertEquals(1, extractor.batchCalls)
    }
}

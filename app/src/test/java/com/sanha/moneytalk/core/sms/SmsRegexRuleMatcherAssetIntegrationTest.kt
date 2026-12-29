package com.sanha.moneytalk.core.sms

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Gson
import com.sanha.moneytalk.core.database.SmsBlockedSenderRepository
import com.sanha.moneytalk.core.database.SmsRegexRuleRepository
import com.sanha.moneytalk.core.database.dao.SmsBlockedSenderDao
import com.sanha.moneytalk.core.database.dao.SmsChannelProbeLogDao
import com.sanha.moneytalk.core.database.dao.SmsPatternDao
import com.sanha.moneytalk.core.database.dao.SmsRegexRuleDao
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.database.entity.SmsChannelProbeLogEntity
import com.sanha.moneytalk.core.database.entity.SmsBlockedSenderEntity
import com.sanha.moneytalk.core.database.entity.SmsPatternEntity
import com.sanha.moneytalk.core.database.entity.SmsRegexRuleEntity
import com.sanha.moneytalk.core.database.entity.earnedIncome
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

class SmsRegexRuleMatcherAssetIntegrationTest {

    @get:Rule val temporaryFolder = TemporaryFolder()

    private fun blockedSenders() =
        SmsBlockedSenderRepository(object : SmsBlockedSenderDao {
            private val rows = mutableMapOf<String, SmsBlockedSenderEntity>()
            override fun observeAll() = flowOf(rows.values.toList())
            override suspend fun getAllAddresses() = rows.keys.toList()
            override suspend fun insert(entity: SmsBlockedSenderEntity) { rows[entity.address] = entity }
            override suspend fun deleteByAddress(address: String) = if (rows.remove(address) != null) 1 else 0
        })

    private fun coordinator(repository: SmsBlockedSenderRepository, extractor: StubExtractor): SmsSyncCoordinator {
        val embeddings = SmsEmbeddingService()
        val templates = SmsTemplateEngine(embeddings)
        val dao = InMemorySmsPatternDao()
        val patterns = SmsPatternMatcher(dao, RemoteSmsRuleRepository(null), embeddings)
        val groups = SmsGroupClassifier(dao, extractor, patterns, templates, SmsRuleCounters(null))
        val pre = SmsPreFilter()
        return SmsSyncCoordinator(
            pre, SmsIncomeFilter(), SmsPipeline(pre, templates, patterns, groups),
            createMatcher(FakeSmsRegexRuleDao(loadAssetRules())), repository
        )
    }

    @Test
    fun blockedSendersCannotReachImmediateOrDeferredProcessingAndUnblockingLetsNewMessagesThrough() = runBlocking {
        val repository = blockedSenders()
        val extractor = StubExtractor()
        val coordinator = coordinator(repository, extractor)
        val approved = SmsInput("first", "스마일카드승인 김*수 30,000원 일시불 12/12 22:20 테스트가게", "15220080", sampleTimestamp())
        val queue = SmsFallbackQueue(File(temporaryFolder.root, "synthetic.json"), Gson())
        queue.enqueue(approved, queue.generation(), approved.date)
        val pending = queue.pending().single()
        assertTrue(repository.getBlockedAddressSet().isEmpty())
        repository.addBlockedSender("1522-0080")
        val blocked = coordinator.process(listOf(pending.toInput()))
        assertEquals(1, blocked.stats.skipped)
        assertTrue(blocked.expenses.isEmpty())
        assertTrue(blocked.incomes.isEmpty())
        val dao = RecordingExpenses()
        val expenses = ExpenseRepository(dao)
        expenses.insertAllIngested(blocked.expenses.map { it.toRow() })
        assertTrue(dao.rows.isEmpty())
        for (sender in listOf("15220080", "+82 1522 0080", "8215220080")) {
            assertTrue(sender, SmsFilter.shouldSkipBySender(sender, approved.body, repository.getBlockedAddressSet()))
            assertTrue(sender, repository.isBlocked(sender))
        }
        val other = approved.copy(id = "other", address = "15220081", body = "[우리은행] 12/21 입금 30,000원 처리 완료")
        val batch = coordinator.process(listOf(approved.copy(address = "+82 1522 0080"), other))
        assertTrue(batch.expenses.isEmpty())
        assertEquals(listOf(other), batch.incomes)
        assertEquals(0, extractor.representativeCalls)
        assertTrue(repository.removeBlockedSender("15220080"))
        val newInput = approved.copy(id = "new", date = approved.date + 120_000L)
        val unblocked = coordinator.process(listOf(newInput))
        assertEquals(listOf(newInput), unblocked.expenses.map { it.input })
        expenses.insertAllIngested(unblocked.expenses.map { it.toRow() })
        assertEquals(30_000, dao.rows.single().amount)
    }

    private fun SmsParseResult.toRow() = ExpenseEntity(
        amount = analysis.amount, storeName = analysis.storeName, smsId = input.id, dateTime = input.date,
        originalSms = input.body, cardName = analysis.cardName, senderAddress = SmsFilter.normalizeAddress(input.address),
        category = SmsParser.inferCategory(analysis.storeName, input.body)
    )

    @Test
    fun structuredBankWithdrawalsAreSavedLocallyWhenExternalExtractionIsUnavailable() = runBlocking {
        val extractor = StubExtractor(unavailable = true)
        val coordinator = coordinator(blockedSenders(), extractor)
        val first = "[신한]12/12 22:20\n1234*567\n테스트상점\n출금\n3,500\n잔액87,000원"
        val second = "[우리]12/15 12:12\n1234*555\n스마트약국\n출금\n9,100원\n잔액19,000원"
        val input = listOf(
            "15998000" to first,
            "+82 1588 5000" to "[Web발신]\r\n${second.replace("\n", "\r\n")}",
            "15998000" to first.replace("테스트상점", "한도초과"),
            "15885000" to second.replace("스마트약국", "거절"),
            "15885000" to second.replace("출금", "출금 예정")
        ).mapIndexed { index, (sender, body) -> SmsInput.fromInbox(sender, body, sampleTimestamp() + index * 60_000L, 0) }
        val result = coordinator.process(input)
        assertEquals(2, result.stats.fastPathMatchCount)
        assertEquals(3, result.stats.skipped)
        assertEquals(0, result.stats.fallbackToPipelineCount)
        assertEquals(0, extractor.representativeCalls + extractor.regexCalls + extractor.batchCalls)
        assertTrue(result.incomes.isEmpty())
        val dao = RecordingExpenses()
        ExpenseRepository(dao).insertAllIngested(result.expenses.map { it.toRow() })
        assertEquals(listOf(3_500, 9_100), dao.rows.map { it.amount })
        assertEquals(listOf("테스트상점", "스마트약국"), dao.rows.map { it.storeName })
        assertEquals("의료/건강", dao.rows.last().category)
        assertEquals(input.take(2).map { it.id }, dao.rows.map { it.smsId })
    }

    @Test
    fun mixedReceiptsSaveOnlyApprovedChargesAndConfirmedIncomeWithoutCountingRefundsAsEarnings() = runBlocking {
        val extractor = StubExtractor(unavailable = true)
        val receipt = "스마일카드승인 김*수 30,000원 일시불 12/12 22:20 네이버주문"
        val incoming = "[토스뱅크] 테스트님에게서 500,000원 송금 받았습니다"
        val deposit = "[우리은행] 12/21 입금 25,000원 출금계좌 테스트"
        val refund = "[KB국민카드] 원승인 600,000원 부분취소 50,000원"
        val input = listOf(
            "15220080" to receipt,
            "16617654" to incoming,
            "15885000" to deposit,
            "15881688" to refund,
            "15220080" to receipt.replace("승인", "승인\n거절"),
            "15220080" to receipt.replace("승인", "승인 보류"),
            "15220080" to "(광고) $receipt",
            "15220080" to "$receipt 배송 예정",
            "15220080" to "$receipt 인증번호 123123",
            "16617654" to "[토스뱅크] 12/21 송금 500,000원",
            "15885000" to deposit.replace("입금", "입금 실패"),
            "15881688" to "KB국민체크1234 해외승인\n홍*동님\n19.95(USD) 12/20 12:34\nEXAMPLE SHOP\n누적 123,450원"
        ).mapIndexed { index, (sender, body) -> SmsInput.fromInbox(sender, body, sampleTimestamp() + index * 60_000L, 0) }
        val result = coordinator(blockedSenders(), extractor).process(input)
        assertEquals(9, result.stats.skipped)
        assertEquals(0, result.stats.fallbackToPipelineCount)
        assertEquals(0, extractor.representativeCalls + extractor.regexCalls + extractor.batchCalls)
        val expenses = RecordingExpenses()
        ExpenseRepository(expenses).insertAllIngested(result.expenses.map { it.toRow() })
        assertEquals(input.first().id, expenses.rows.single().smsId)
        assertEquals(30_000, expenses.rows.single().amount)
        assertEquals("네이버주문", expenses.rows.single().storeName)
        val incomes = RecordingIncomeDao()
        for (sms in result.incomes) {
            incomes.insertIngested(
                IncomeEntity(
                    smsId = sms.id, senderAddress = sms.address, originalSms = sms.body, dateTime = sms.date,
                    amount = SmsIncomeParser.extractIncomeAmount(sms.body), type = SmsIncomeParser.extractIncomeType(sms.body),
                    source = SmsIncomeParser.extractIncomeSource(sms.body), description = "", isRecurring = false
                )
            )
        }
        assertEquals(input.slice(1..2).map { it.id }, incomes.rows.values.map { it.smsId })
        assertEquals(
            listOf("송금" to 500_000, "입금" to 25_000),
            incomes.rows.values.map { it.type to it.amount }
        )
        assertEquals(525_000, incomes.rows.values.earnedIncome())
    }

    @Test
    fun bankLayoutsKeepTheDebitThroughSpacingCountryPrefixAndBalanceVariations() = runBlocking {
        val extractor = StubExtractor(unavailable = true)
        val approved = mutableListOf<SmsInput>()
        val rejected = mutableListOf<SmsInput>()
        val expected = mutableMapOf<String, Int>()
        for ((bank, number) in listOf("신한" to "15998000", "우리" to "15885000")) {
            for (sender in listOf(number, "+82-$number", "82$number")) {
                for (separator in listOf("\n", "\r\n")) {
                    for (amount in listOf("3,500", "9100 원")) {
                        for (balance in listOf("잔액: -87,000원", "잔액19,000원")) {
                            val lines = listOf("[$bank]12/12 22:20", "1234**567", "스마트세탁소", "출금", amount, balance)
                            val body = lines.joinToString(separator)
                            val at = sampleTimestamp() + approved.size * 120_000L
                            val input = SmsInput.fromInbox(sender, body, at, 0)
                            approved += input
                            expected[input.id] = if (amount.startsWith("3")) 3_500 else 9_100
                            for (status in listOf("거절", "한도초과", "처리 중")) {
                                rejected += SmsInput.fromInbox(sender, body.replace("스마트세탁소", status), at, 0)
                            }
                        }
                    }
                }
            }
        }
        val result = coordinator(blockedSenders(), extractor).process(approved + rejected)
        assertEquals(48, result.stats.fastPathMatchCount)
        assertEquals(144, result.stats.skipped)
        assertEquals(0, result.stats.fallbackToPipelineCount)
        assertTrue(result.incomes.isEmpty())
        assertEquals(0, extractor.representativeCalls + extractor.regexCalls + extractor.batchCalls)
        val dao = RecordingExpenses()
        ExpenseRepository(dao).insertAllIngested(result.expenses.map { it.toRow() })
        assertEquals(48, dao.rows.size)
        assertEquals(expected, dao.rows.associate { it.smsId to it.amount })
        assertTrue(dao.rows.all { it.category == "생활" && it.storeName == "스마트세탁소" })
    }

    @Test
    fun compactAndSpacedWonReceiptsKeepTheirMerchantAndDate() = runBlocking {
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        val receipt = "스마일카드승인 이*준 21,300 원 일시불 04/24 11:20 "
        val cases = listOf(
            "네이버주문 서쪽2호점" to "네이버주문 서쪽2호점",
            "푸른문구\r\n승인거절 문의 고객센터" to "푸른문구",
            "지연약국" to "지연약국",
            "미승인쇄소" to "미승인쇄소",
            "별빛서점 1 원룸점" to "별빛서점 1 원룸점"
        )
        for ((tail, shop) in cases) {
            val input = SmsInput(shop, receipt + tail, "15220080", sampleTimestamp())
            val filtered = SmsPreFilter().filter(listOf(input))
            assertEquals(tail, listOf(input), filtered)
            val matched = matcher.matchPaymentCandidates(filtered)
            assertEquals("$tail ${matched.failureReasonCounts}", 1, matched.matched.size)
            val parsed = matched.matched.single()
            assertEquals(21_300, parsed.analysis.amount)
            assertEquals(shop, parsed.analysis.storeName)
            assertEquals("2026-04-24 11:20", parsed.analysis.dateTime)
            assertEquals(input, parsed.input)
        }
        for (tail in listOf("네이버주문 배송", "네이버주문 접수 완료", "네이버주문 안내", "네이버주문 확인 시점")) {
            assertTrue(tail, SmsPreFilter().isObviouslyNonPayment(receipt + tail))
        }
    }

    @Test
    fun inlineBankDebitsRequireMaskedAccountMerchantAndBalance() = runBlocking {
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        for ((name, sender) in listOf("우리" to "15885000", "신한" to "15998000")) {
            val body = "[${name}은행]04-24 11:20:39\r\n800**123\r\n서쪽제과\r\n출금 5,650 원\r\n잔고: 105,700원"
            val input = SmsInput("bank-$sender", body, "+82-$sender", sampleTimestamp())
            val item = matcher.matchPaymentCandidates(listOf(input)).matched.single()
            assertEquals(5_650, item.analysis.amount)
            assertEquals("서쪽제과", item.analysis.storeName)
            assertEquals(name, item.analysis.cardName)
            assertEquals("2026-04-24 11:20", item.analysis.dateTime)
            for (bad in listOf("800**123", "서쪽제과", "5,650 원", "잔고: 105,700원")) {
                val broken = input.copy(body = body.replace(bad, ""))
                assertTrue(bad, matcher.matchPaymentCandidates(listOf(broken)).matched.isEmpty())
            }
        }
    }

    @Test
    fun onlyConfirmedOutgoingTransfersWithConsistentSenderUseLocalDebitRules() = runBlocking {
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        val cases = listOf(
            Triple("16617654", "[토스뱅크] 04/24 11:20 양*정님에게 45,600원을 송금했어요", "양*정"),
            Triple("16617654", "[토스뱅크] 04/24 11:20 45,600원을 양*정님께 보냈습니다", "양*정"),
            Triple("15885000", "[우리은행] 04/24 11:20 출금 45,600원\n입금 계좌번호 98**4567", "계좌출금"),
            Triple("15998000", "[신한은행] 04/24 11:20 입금계좌 문*정\n출금 45,600원", "문*정")
        )
        for ((sender, body, store) in cases) {
            val input = SmsInput(body, body, sender, sampleTimestamp())
            assertEquals(SmsType.PAYMENT, SmsIncomeFilter().classify(body).first)
            val result = matcher.matchPaymentCandidates(listOf(input)).matched.single().analysis
            assertEquals(45_600, result.amount)
            assertEquals(store, result.storeName)
            assertEquals("이체", result.category)
            assertEquals("2026-04-24 11:20", result.dateTime)
            val invalid = listOf(
                input.copy(address = "15771111"),
                input.copy(body = "$body 예정"),
                input.copy(body = body.replace("45,600원", "45,60원"))
            )
            assertEquals(invalid, matcher.matchPaymentCandidates(invalid).unmatched)
        }
    }

    @Test
    fun syncRoutesBothDirectionsWithoutExternalExtractionOrTrustingAnUnrelatedSender() = runBlocking {
        val extractor = StubExtractor(unavailable = true)
        val incoming = "[토스뱅크] 04/24 11:20 김*영님께서 70,000원을 보내셨어요"
        val inputs = listOf(
            "+82-1661-7654" to incoming,
            "16617654" to "[토스뱅크] 04/24 11:22 25,000원을 홍*수님께 보냈습니다",
            "15885000" to "[우리은행] 04/24 11:23 출금 2,000원 입금계좌번호 12**3456",
            "15885000" to incoming,
            "16617654" to "[토스뱅크] 04/24 11:25 입금이 지연되고 있습니다 78,900원",
            "15998000" to "[신한은행] 04/24 11:25 입금계좌 안내 17,600원"
        ).mapIndexed { i, (sender, body) -> SmsInput("sync-$i", body, sender, sampleTimestamp()) }
        val result = coordinator(blockedSenders(), extractor).process(inputs)
        assertEquals(listOf(inputs.first()), result.incomes)
        assertEquals(listOf(25_000, 2_000), result.expenses.map { it.analysis.amount })
        assertTrue(result.expenses.all { it.analysis.category == "이체" })
        assertEquals(3, result.stats.skipped)
        assertEquals(0, result.stats.fallbackToPipelineCount)
        assertEquals(0, extractor.representativeCalls + extractor.regexCalls + extractor.batchCalls)
    }

    @Test
    fun foreignCheckoutRequiresConfirmedWonEvenWithMerchantAndTime() = runBlocking {
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        for (currency in listOf("2,300(JPY)", "20.22(EUR)")) {
            val head = "KB국민체크4080 해외승인\n이*준님\n$currency 04/24 11:20\nDEMO BOOKS\n"
            val input = SmsInput(currency, head + "원화 승인금액 32,700원\n누적 99,900원", "15881688", sampleTimestamp())
            val analysis = matcher.matchPaymentCandidates(listOf(input)).matched.single().analysis
            assertEquals(32_700, analysis.amount)
            assertEquals("DEMO BOOKS", analysis.storeName)
            for (tail in listOf("예상 원화 32,700원", "누적 99,900원", "원화 승인금액 32,700원 (예상)")) {
                assertTrue(matcher.matchPaymentCandidates(listOf(input.copy(body = head + tail))).matched.isEmpty())
            }
        }
    }

    @Test
    fun dedicatedBankRuleNeedsAConsistentSenderAndCompleteReceipt() {
        val receipt = "[신한]12/12 22:20\n1234*567\n테스트상점\n출금\n3,500\n잔액87,000원"
        val inputs = listOf(
            "15885000" to receipt,
            "15998000" to receipt.replace("신한", "우리"),
            "15998000" to receipt.replace("1234*567", "1234567"),
            "15998000" to receipt.replace("3,500", ""),
            "15998000" to receipt.replace("3,500", "19.95 USD"),
            "15998000" to receipt.replace("잔액", "누적"),
            "15998000" to "추가 안내\n$receipt",
            "15998000" to "$receipt\n다른 안내"
        ).mapIndexed { index, (sender, body) -> SmsInput("control-$index", body, sender, sampleTimestamp()) }
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        assertEquals(inputs, runSuspend { matcher.matchPaymentCandidates(inputs) }.unmatched)
    }

    @Test
    fun `asset rules parse covered issuer samples through SmsRegexRuleMatcher`() {
        val ruleDao = FakeSmsRegexRuleDao(loadAssetRules())
        val matcher = createMatcher(ruleDao)
        val samples = coveredIssuerSamples()

        val result = runSuspend {
            matcher.matchPaymentCandidates(
                samples.mapIndexed { index, sample ->
                    SmsInput(
                        id = "matcher-sample-$index",
                        body = sample.body,
                        address = sample.sender,
                        date = sampleTimestamp()
                    )
                }
            )
        }

        val missed = result.unmatched.map { samples[it.id.substringAfterLast('-').toInt()].issuer }
        assertEquals("unmatched samples $missed", samples.size, result.matched.size)
        assertTrue("no sample should fall back to pipeline", result.unmatched.isEmpty())
        assertEquals("matcher should update rule match counts", samples.size, ruleDao.matchCountUpdates)

        result.matched.zip(samples).forEach { (parsed, sample) ->
            assertEquals("${sample.issuer} amount", sample.amount, parsed.analysis.amount)
            assertEquals("${sample.issuer} store", sample.store, parsed.analysis.storeName)
            assertEquals("${sample.issuer} card", sample.card, parsed.analysis.cardName)
            assertEquals("${sample.issuer} date", sample.dateTime, parsed.analysis.dateTime)
        }
    }

    @Test
    fun `cancellation rules are excluded from runtime Fast Path`() {
        val cancelRule = SmsRegexRuleEntity(
            senderAddress = "15776000",
            type = "cancel",
            ruleKey = "synthetic-cancel-rule",
            bodyRegex = "(?<store>현대카드) (?<amount>취소) 알림",
            amountGroup = "amount",
            storeGroup = "store",
            priority = 900,
            status = "ACTIVE",
            source = "test",
            version = 1
        )
        val ruleDao = FakeSmsRegexRuleDao(listOf(cancelRule))
        val matcher = createMatcher(ruleDao)
        val input = SmsInput(
            id = "legacy-cancel-rule",
            body = "현대카드 취소 알림",
            address = "15776000",
            date = sampleTimestamp()
        )

        val result = runSuspend { matcher.matchPaymentCandidates(listOf(input)) }

        assertTrue("legacy cancellation rule must not produce an expense", result.matched.isEmpty())
        assertEquals(listOf(input), result.unmatched)
        assertEquals(1, result.failureReasonCounts["fast_path_rule_lookup:no_active_rule"])
        assertEquals("ignored cancellation rules must not update match counts", 0, ruleDao.matchCountUpdates)
    }

    @Test
    fun `repeated rule lookups do not reapply historical priority bonuses`() {
        val sender = "15881234"
        val observedRule = SmsRegexRuleEntity(
            senderAddress = sender,
            type = "expense",
            ruleKey = "previously-observed",
            bodyRegex = "테스트상점A (?<amount>[0-9,]+)원",
            amountGroup = "amount",
            priority = 850,
            matchCount = 3,
            lastMatchedAt = System.currentTimeMillis() - 15L * 24L * 60L * 60L * 1000L
        )
        val preferredRule = observedRule.copy(
            ruleKey = "preferred",
            bodyRegex = "테스트상점B (?<amount>[0-9,]+)원",
            priority = 900,
            matchCount = 0,
            lastMatchedAt = 0L
        )
        val ruleDao = FakeSmsRegexRuleDao(listOf(observedRule, preferredRule))
        val matcher = createMatcher(ruleDao)

        repeat(3) { index ->
            runSuspend {
                matcher.matchPaymentCandidates(listOf(SmsInput(
                    id = "unrelated-$index",
                    body = "다른형식 거래 12,300원",
                    address = sender,
                    date = sampleTimestamp()
                )))
            }
        }

        val rules = runSuspend { ruleDao.getActiveRulesBySender(sender) }
        assertEquals(listOf("preferred", "previously-observed"), rules.map { it.ruleKey })
        assertEquals(listOf(900, 850), rules.map { it.priority })
        assertEquals(0, ruleDao.matchCountUpdates)
    }

    @Test
    fun `different SMS formats do not count as failures or deactivate a valid rule`() {
        val rule = SmsRegexRuleEntity(
            senderAddress = "15881234",
            type = "expense",
            ruleKey = "valid-other-format",
            bodyRegex = "테스트상점 (?<amount>[0-9,]+)원",
            amountGroup = "amount",
            priority = 900
        )
        val ruleDao = FakeSmsRegexRuleDao(listOf(rule))
        val matcher = createMatcher(ruleDao)

        val result = runSuspend {
            matcher.matchPaymentCandidates((1..20).map { index ->
                SmsInput(
                    id = "unmatched-format-$index",
                    body = "다른형식 거래 12,300원",
                    address = rule.senderAddress,
                    date = sampleTimestamp()
                )
            })
        }

        val storedRule = runSuspend {
            ruleDao.getRule(rule.senderAddress, rule.type, rule.ruleKey)
        }
        assertEquals(20, result.unmatched.size)
        assertEquals("ACTIVE", storedRule?.status)
        assertEquals(0, storedRule?.failCount)
    }

    @Test
    fun `operational SMS formats pass input filters and preserve transaction fields`() {
        // Synthetic values preserve the observed layouts without copying customer transactions.
        val samples = listOf(
            Sample("KB 날짜만 있는 승인", "15881688", "KB국민카드1080 승인\n홍*동\n10,080원 04/24\n테스트-2호점-1관", 10_080, "테스트-2호점-1관", "KB국민카드", "2026-04-24 00:00"),
            Sample("국민체크 승인시각", "15881688", "KB국민체크1234\n승인\n7,200원\n테스트카페\n고객명\n홍*동님\n승인시각\n04/24 16:01", 7_200, "테스트카페", "KB국민체크", "2026-04-24 16:01"),
            Sample("국민체크 독립 상호", "15881688", "[Web발신]\r\nKB국민체크**80\r\n승인\r\n7,080 원\r\n승인테크상점\r\n고객명\r\n홍*동님\r\n승인시각\r\n04/24 16:13", 7_080, "승인테크상점", "KB국민체크", "2026-04-24 16:13"),
            Sample("KB 체크카드출금", "16449999", "[Web발신]\n[KB]04/24 14:30\n123456**789\n푸른서점\n체크카드출금\n19,800\n잔액1,080,454", 19_800, "푸른서점", "KB", "2026-04-24 14:30"),
            Sample("KB 음수 잔액", "16449999", "[KB]04/24 14:36\n123456**789\n테스트서점\n체크카드출금\n9,080 원\n잔액 -80,000원", 9_080, "테스트서점", "KB", "2026-04-24 14:36"),
            Sample("카카오 금액 공백", "15993333", "[카카오뱅크] 카드결제\n홍*동(1234)\n04/24 13:45\n12,080 원\n테스트상점\n잔액 -100,080 원", 12_080, "테스트상점", "카카오뱅크", "2026-04-24 13:45"),
            Sample("카카오 음수 잔액", "15993333", "[Web발신]\n[카카오뱅크] 카드결제\n홍*동(1234)\n04/24 13:45\n12,300원\n테스트상점\n잔액 -100,000원", 12_300, "테스트상점", "카카오뱅크", "2026-04-24 13:45"),
            Sample("카카오 출금", "15993333", "[Web발신]\n[카카오뱅크]\n홍*동(1234)\n04/24 13:45\n출금 12,300원\n테스트상점\n잔액 -100,000원", 12_300, "테스트상점", "카카오뱅크", "2026-04-24 13:45"),
            Sample("KB 줄바꿈 승인", "15881688", "[Web발신]\nKB국민카드1234승인\n홍*동님\n12,300원 일시불\n04/24 13:45\n테스트상점\n누적100,000원", 12_300, "테스트상점", "KB국민카드", "2026-04-24 13:45"),
            Sample("KB 체크 사용", "15881688", "[Web발신]\nKB국민체크(1234)\n홍*동\n04/24 13:45\n12,300원\n테스트주유소 사용", 12_300, "테스트주유소", "KB국민체크", "2026-04-24 13:45"),
            Sample("신한 체크", "15447200", "[신한체크승인] 홍*동(1234) 04/24 13:45 12,300원 테스트상점 잔액100,000원", 12_300, "테스트상점", "신한", "2026-04-24 13:45"),
            Sample("신한 지원금 포함 승인", "15447200", "신한(1234)승인 12,300원(고유가지원10,000원) 04/24 13:45 테스트상점 잔액 100,000원", 12_300, "테스트상점", "신한", "2026-04-24 13:45"),
            Sample("현대 제휴카드", "15776200", "[Web발신]\n현대 지마켓스마일승인 홍*동\n12,300원 일시불\n04/24 13:45 테스트상점\n누적100,000원", 12_300, "테스트상점", "현대", "2026-04-24 13:45"),
            Sample("신한은행 초 단위 시각", "15778000", "[Web발신]\n[신한은행]04/24\n13:45:36\n[123-***-123456]\n출금\n12,300원\n테스트상점", 12_300, "테스트상점", "신한은행", "2026-04-24 13:45"),
            Sample("삼성 가족카드", "15888900", "삼성가족1234승인 홍*동\n12,300원 일시불\n04/24 13:45 테스트상점\n누적100,000원", 12_300, "테스트상점", "삼성", "2026-04-24 13:45"),
            Sample("삼성 할부", "15888900", "삼성1234승인 홍*동\n12,300원 3개월\n04/24 13:45 테스트상점\n누적100,000원", 12_300, "테스트상점", "삼성", "2026-04-24 13:45"),
            Sample("우리 앱 형식", "15889955", "● 우리카드 이용안내\n우리카드(1234)승인\n홍*동\n12,300원 일시불\n04/24 13:45\n테스트상점", 12_300, "테스트상점", "우리카드", "2026-04-24 13:45")
        )
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        val incomeFilter = SmsIncomeFilter()
        samples.forEachIndexed { index, sample ->
            val input = SmsInput("operational-$index", sample.body, sample.sender, sampleTimestamp())
            assertEquals("${sample.issuer} must pass the input filter", listOf(input), SmsPreFilter().filter(listOf(input)))
            assertEquals("${sample.issuer} must reach payment parsing", SmsType.PAYMENT, incomeFilter.classify(sample.body).first)
            val result = runSuspend { matcher.matchPaymentCandidates(listOf(input)) }
            assertEquals("${sample.issuer} must have exactly one result", 1, result.matched.size)
            val analysis = result.matched.single().analysis
            assertEquals("${sample.issuer} transaction amount, not balance/support amount", sample.amount, analysis.amount)
            assertEquals(sample.store, analysis.storeName)
            assertEquals(sample.card, analysis.cardName)
            assertEquals(sample.dateTime, analysis.dateTime)
        }
    }

    @Test
    fun issuerReceiptsKeepTheMerchantAndTransactionAmountOffline() = runBlocking {
        val receipts = listOf(
            "15776200" to "현대 X SAMPLE 승인\n김*수\n12,300원 3개월\n04/24 13:45\n가상상점\n누적123,000원",
            "15882100" to "농협 출금12,300원\n04/24 13:45 123-45-****67 가상상점 잔액98,700원",
            "15882100" to "농협04/24 13:45 123-45-****67 자동출금12,300원(가상상점) 잔액-98,700원",
            "18001111" to "금액\n12,300원\n카드\n하나1234\n회원명\n김*수\n거래구분\n일시불\n거래시간\n04/24 13:45\n사용처\n가상상점\n가능액\n860,000원",
            "15999000" to "<새마을금고>123456**7 가상상점　 출금12,300 잔액98,700원 04/24 13:45",
            "15447200" to "[신한체크승인] 김*수(1234) 04/24 13:45 (금액)12,300원 가상상점",
            "15778000" to "신한04월24일13시45분[123456789012]출금 12300원 잔액 98700원 가상상점",
            "15662566" to "2026/04/24 13:45\n출금 12,300원\n잔액 98,700원\n가상상점\n123***45678\n기업",
            "15889955" to "● 우리카드 이용안내\n우리카드(1234)체크승인\n김*수님\n12,300원\n04/24 13:45\nPOINT300점 사용\n가상상점",
            "15889955" to "우리(1234)체크승인\n김*수님\n12,300원\n04/24 13:45\n지급가능액 98,700원\n가상상점",
            "15884000" to "IBK기업BC(1234)\n12,300원 체크\n김*수님\n04/24 13:45\n가상상점",
            "15884000" to "BC바로(1234)\n12,300원 사용\n{{EXAMPLE}}\n김*수님\n일시불\n04/24 13:45\n총누적\n123,000원\n가상상점",
            "15881600" to "NH카드1*2*승인\n김*수 12,300원 체크\nNH포인트 330적립예정\n04/24 13:45\n가상상점",
            "15446200" to "출금\n04/24 13:45\n12,300\n계좌\n123456789***0\n내용\n가상상점\n메모\n잔액\n98,700",
            "15447200" to "신한카드(1234)승인 김*수님 가상상점 12,300원 정상승인 되었습니다."
        )
        val inputs = receipts.mapIndexed { index, (sender, body) ->
            SmsInput("issuer-$index", "[Web발신]\r\n" + body.replace("\n", "\r\n"), "+82 $sender", sampleTimestamp())
        }
        val extractor = StubExtractor(unavailable = true)
        val result = coordinator(blockedSenders(), extractor).process(inputs)
        assertEquals(inputs.map { it.id }, result.expenses.map { it.input.id })
        val memo = inputs.single { it.address.endsWith("15446200") }
        val filter = SmsIncomeFilter()
        assertEquals(SmsType.PAYMENT, filter.classify(memo.body, memo.address).first)
        assertEquals(SmsType.SKIP, filter.classify(memo.body, "15341234").first)
        filter.setUserExcludeKeywords(setOf("가상상점"))
        assertEquals(SmsType.SKIP, filter.classify(memo.body, memo.address).first)
        assertEquals(inputs.size, result.stats.fastPathMatchCount)
        assertEquals(0, extractor.representativeCalls + extractor.batchCalls + extractor.regexCalls)
        result.expenses.forEach { parsed ->
            val expectedTime = if (parsed.input == inputs.last()) "00:00" else "13:45"
            assertEquals(parsed.input.id, 12_300, parsed.analysis.amount)
            assertEquals(parsed.input.id, "가상상점", parsed.analysis.storeName)
            assertEquals(parsed.input.id, "2026-04-24 $expectedTime", parsed.analysis.dateTime)
        }
        val invalid = inputs.flatMap { input ->
            listOf(
                input.copy(address = "15341234"),
                input.copy(body = input.body.replace("가상상점", "")),
                input.copy(body = input.body.replace("가상상점", "1234567890")),
                input.copy(body = input.body.replace("가상상점", "승인거절")),
                input.copy(body = input.body.replace(Regex("12,?300(?!0)"), "0"))
            )
        }
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        val unexpected = matcher.matchPaymentCandidates(invalid).matched.map { it.input.id }
        assertTrue("unexpected receipt IDs $unexpected", unexpected.isEmpty())
    }

    @Test
    fun noticesPreserveFieldsWithoutCreatingChargesOrTriggeringExternalExtraction() = runBlocking {
        val voucher = SmsInput(
            "voucher", "[예시상품권 안내]\n12,300원 사용\n04/24 13:45\n가상상점\n※신용카드 대금 미청구",
            "15881688", sampleTimestamp()
        )
        val subsidy = SmsInput(
            "subsidy", "[Web발신]\r\n[NH농협카드] 예시 지원금 사용안내\r\n사용금액: 12,300원\r\n남은금액: 87,000원\r\n가상상점",
            "+82 1588-1600", sampleTimestamp()
        )
        val slip = SmsInput(
            "slip", "● 우리카드 이용안내\n우리카드(1234)매출접수\n김*수님\n12,300원\n(04월24일기준)\n가상상점",
            "15889955", sampleTimestamp()
        )
        val declined = SmsInput(
            "declined", "하나1234 김*수 12,300원 04/24 13:45 가상상점 승인오류:한도초과",
            "18001111", sampleTimestamp()
        )
        val request = SmsInput(
            "request", "[신한체크승인] 김*수(1234) 04/24 13:45 (금액)12,300원 Point사용요청건 가상상점",
            "15447200", sampleTimestamp()
        )
        val scheduled = SmsInput(
            "scheduled", "김*수님 렌트료 12,300원(3회차/총12회)이 04월25일 출금됩니다. 가상상점",
            "15448600", sampleTimestamp()
        )
        val receipts = listOf(voucher, subsidy, slip, declined, request, scheduled)
        val blocked = blockedSenders()
        val extractor = StubExtractor(unavailable = true)
        val coordinator = coordinator(blocked, extractor)
        val result = coordinator.process(receipts)
        assertEquals(
            mapOf(
                "voucher" to SmsTransactionNotice(SmsTransactionNotice.Kind.VOUCHER, "가상상점", 12_300),
                "subsidy" to SmsTransactionNotice(SmsTransactionNotice.Kind.SUBSIDY, "가상상점", 12_300),
                "slip" to SmsTransactionNotice(SmsTransactionNotice.Kind.CARD_PRESENTMENT, "가상상점", 12_300),
                "declined" to SmsTransactionNotice(SmsTransactionNotice.Kind.DECLINED, "가상상점", 12_300),
                "request" to SmsTransactionNotice(SmsTransactionNotice.Kind.POINT_REQUEST, "가상상점", 12_300),
                "scheduled" to SmsTransactionNotice(SmsTransactionNotice.Kind.SCHEDULED_DEBIT, "가상상점", 12_300)
            ), result.notices
        )
        assertEquals(receipts.size, result.stats.skipped)
        assertTrue(result.expenses.isEmpty() && result.incomes.isEmpty())
        val payment = SmsInput("paid", "현대 예시 승인\n김*수\n12,300원 일시불\n04/24 13:45\n가상상점\n누적50,000원", "15776200", sampleTimestamp())
        val mixed = coordinator.process(receipts + payment)
        assertEquals(listOf(payment), mixed.expenses.map { it.input })
        assertEquals(result.notices, mixed.notices)
        receipts.forEach { input ->
            assertEquals(SmsType.SKIP, AppNotificationTypeClassifier.classify(input.body))
            assertEquals(SmsType.SKIP, SmsIncomeFilter().classify(input.body).first)
            assertTrue(SmsPreFilter().isObviouslyNonPayment(input.body))
            val invalid = listOf(
                input.copy(address = "15341234"),
                input.copy(body = input.body.replace("12,300원", "0원")),
                input.copy(body = input.body.replace("가상상점", "1234567890")),
                input.copy(body = input.body.replace("가상상점", "승인취소")),
                input.copy(body = input.body.replace("가상상점", "잔액 9,000원"))
            )
            val rejected = coordinator.process(invalid)
            assertTrue(rejected.notices.isEmpty() && rejected.expenses.isEmpty() && rejected.incomes.isEmpty())
        }
        blocked.addBlockedSender("15881600")
        assertTrue(coordinator.process(listOf(subsidy)).notices.isEmpty())
        coordinator.setUserExcludeKeywords(setOf("가상상점"))
        assertTrue(coordinator.process(receipts).notices.isEmpty())
        assertEquals(0, extractor.representativeCalls + extractor.batchCalls + extractor.regexCalls)
    }

    @Test
    fun emptyOrNumericMerchantCannotTurnIntoAHeaderOrCustomerName() = runBlocking {
        val receipts = listOf(
            "15447200" to "[신한체크승인] 김*수(1234) 04/24 13:45 12,300원 가상상점  잔액98,700원",
            "15993333" to "[카카오뱅크]\n김*수(1234)\n04/24 13:45\n출금 12,300원\n가상상점    \n잔액 -98,700원",
            "15881688" to "KB국민카드1234승인\n김*수님\n12,300원 일시불\n04/24 13:45\n가상상점\n누적98,700원"
        )
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        val inputs = receipts.mapIndexed { i, (sender, body) ->
            SmsInput("merchant-$i", "[Web발신]\n$body", sender, sampleTimestamp())
        }
        assertEquals(inputs, matcher.matchPaymentCandidates(inputs).matched.map { it.input })
        val invalid = inputs.flatMap { input ->
            listOf("", "01012345678", "SMS123***4567", "상점010-1234-5678").map {
                input.copy(body = input.body.replace("가상상점", it))
            }
        }
        assertEquals(invalid, matcher.matchPaymentCandidates(invalid).unmatched)
    }

    @Test
    fun compactReceiptsRejectIdentifiersAsMerchantsAndRetainCardDebitDescriptions() = runBlocking {
        val bank = "2025/12/31 23:55\n출금 3,400원\n%s\n123***45678\n기업"
        val shinhan = "신한04월24일13시45분[123456789012]출금 3400원 잔액 98700원 "
        val inputs = listOf("01000000000SKT", "비씨카드출금", "123456789012").mapIndexed { i, label ->
            SmsInput("debit-$i", bank.format(label), "15662566", sampleTimestamp())
        } + listOf("SMS123***567", "123456789012", "잔액 1,000원").mapIndexed { i, label ->
            SmsInput("no-store-$i", shinhan + label, "15778000", sampleTimestamp())
        }
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        val result = matcher.matchPaymentCandidates(inputs)
        assertEquals(listOf("SKT", "비씨카드출금"), result.matched.map { it.analysis.storeName })
        assertTrue(result.matched.all { it.analysis.dateTime == "2025-12-31 23:55" && it.analysis.amount == 3400 })
        assertEquals(inputs.drop(2), result.unmatched)
    }

    @Test
    fun bankRulesHandleCountryPrefixesWithoutRewritingStoredIdsOrTreatingOtherSendersAsBanks() {
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        val bank = "[KB]04/24 14:30\n123456**789\n푸른서점\n체크카드출금\n19,800\n잔액1,080,454"
        val examples = mapOf(
            "16449999" to bank, "15889999" to bank, "15999999" to bank,
            "15881688" to "KB국민체크1234\n승인\n7,200원\n테스트카페\n고객명\n홍*동님\n승인시각\n04/24 16:01",
            "15993333" to "[카카오뱅크] 카드결제\n홍*동(1234)\n04/24 13:45\n12,080 원\n테스트상점\n잔액 -100,080 원"
        )
        examples.forEach { (number, body) ->
            val addresses = listOf(number, "+82-$number", "82$number")
            val inputs = addresses.map { SmsInput.fromInbox(it, body, sampleTimestamp(), 0L) }
            val matches = runSuspend { matcher.matchPaymentCandidates(inputs) }.matched
            assertEquals(inputs, matches.map { it.input })
            assertEquals(1, matches.map { it.analysis.amount to it.analysis.storeName }.distinct().size)
            assertEquals("0${number}_${sampleTimestamp()}_${body.hashCode()}", inputs[1].id)
        }
        for (address in listOf("010-1111-1111", "+82-70-1111-1111", "01016449999", "0016449999", "16000000")) {
            assertEquals(null, SmsFilter.bankSender(address))
            val input = SmsInput.fromInbox(address, bank, sampleTimestamp(), 0L)
            assertEquals(listOf(input), runSuspend { matcher.matchPaymentCandidates(listOf(input)) }.unmatched)
        }
    }

    @Test
    fun `operational rules cannot turn refund or scheduled notices into expenses`() {
        val incomeFilter = SmsIncomeFilter()
        val approved = "[Web발신]\nKB국민카드1234승인\n홍*동님\n12,300원 일시불\n04/24 13:45\n테스트상점\n누적100,000원"
        val cancelled = approved.replace("승인", "승인취소")
        assertEquals(SmsType.SKIP, incomeFilter.classify(cancelled).first)
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        val result = runSuspend {
            matcher.matchPaymentCandidates(listOf(SmsInput("cancelled-operation", cancelled, "15881688", sampleTimestamp())))
        }
        assertTrue("cancellation must not match the approval rule", result.matched.isEmpty())

        val scheduled = "[Web발신]\n[카카오뱅크]\n홍*동(1234)\n04/24 13:45\n출금예정 12,300원\n테스트상점\n잔액 -100,000원"
        assertEquals(SmsType.SKIP, incomeFilter.classify(scheduled).first)
    }

    @Test
    fun restartingOfflineKeepsLastRemotePolicyAndLocalStatistics() {
        val seed = loadAssetRules().first { it.senderAddress == "15881688" && it.type == "expense" }
        val dao = FakeSmsRegexRuleDao(emptyList())
        val repository = SmsRegexRuleRepository(dao)
        runSuspend {
            repository.seedAssetRules(listOf(seed))
            repository.incrementMatchCount(seed.senderAddress, seed.type, seed.ruleKey, timestamp = 991L)
            val newer = seed.copy(source = "rtdb", version = 2, status = "INACTIVE", priority = 42)
            repository.mergeRemoteRules(listOf(newer))
            repository.seedAssetRules(listOf(seed))
            repository.mergeRemoteRules(listOf(seed))
            val row = requireNotNull(repository.getRule(seed.senderAddress, seed.type, seed.ruleKey))
            assertEquals("INACTIVE", row.status)
            assertEquals(42, row.priority)
            assertEquals(1, row.matchCount)
            assertEquals(991L, row.lastMatchedAt)
        }
    }

    @Test
    fun orderInAMerchantNameIsDifferentFromOrderNotifications() {
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        val receipt = "스마일카드승인 김*수 30,000원 일시불 12/12 22:20 네이버주문"
        val inputs = listOf(
            receipt, "(광고) $receipt", "$receipt 배송 예정", "$receipt 인증번호 123123",
            "네이버주문 안내 카드 결제 30,000원 12/12 22:20",
            "$receipt 안내", "스마일카드 주문 완료 30,000원 12/12 22:20"
        ).mapIndexed { i, body -> SmsInput("order-$i", body, "15220080", sampleTimestamp()) }
        val filtered = SmsPreFilter().filter(inputs)
        assertEquals(listOf(inputs.first()), filtered)
        val (payments, incomes) = SmsIncomeFilter().classifyAll(filtered)
        assertTrue(incomes.isEmpty())
        val result = runSuspend { matcher.matchPaymentCandidates(payments) }
        assertEquals(30_000, result.matched.single().analysis.amount)
        assertEquals("네이버주문", result.matched.single().analysis.storeName)
    }

    @Test
    fun blockedAndApprovedTransactionsWithSameIssuerUseDifferentPaths() {
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        val inputs = listOf("승인 거절", "승인\n거절", "승인 보류", "승인", "승인 실패").mapIndexed { i, state ->
            SmsInput("status-$i", "스마일카드$state 김*수 30,000원 일시불 12/12 22:20 테스트가게", "15220080", sampleTimestamp())
        }
        val (payments, incomes) = SmsIncomeFilter().classifyAll(SmsPreFilter().filter(inputs))
        assertTrue(incomes.isEmpty())
        assertEquals(listOf(inputs[3]), payments)
        val results = runSuspend { matcher.matchPaymentCandidates(payments) }
        assertEquals(listOf(30_000), results.matched.map { it.analysis.amount })
    }

    @Test
    fun foreignApprovalIsNeverTruncatedOrConvertedUsingTheCumulativeAmount() {
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        val header = "KB국민체크1234 해외승인\n홍*동님\n"
        for (token in listOf("19.95(USD)", "19.95 USD", "1900(JPY)", "EUR 19.95", "USD 19")) {
            val body = "$header$token 12/20 12:34\nEXAMPLE SHOP"
            for (message in listOf(body, "$body\n누적 123,450원")) {
                val input = SmsInput("fx", message, "15881688", sampleTimestamp())
                val result = runSuspend { matcher.matchPaymentCandidates(listOf(input)) }
                assertEquals(message, emptyList<SmsParseResult>(), result.matched)
                assertEquals(message, SmsType.SKIP, SmsIncomeFilter().classify(message).first)
                assertEquals(message, null, AppNotificationTransactionParser.parseExpense(message, "KB국민", "test.kb"))
            }
        }
    }

    @Test
    fun explicitlySettledWonOnForeignApprovalIsUsedInsteadOfForeignAmount() {
        val matcher = createMatcher(FakeSmsRegexRuleDao(loadAssetRules()))
        val body = "KB국민체크1234 해외승인\n홍*동님\n19.95(USD) 12/20 12:34\nEXAMPLE SHOP\n원화 결제금액 28,500원\n누적 123,450원"
        val input = SmsInput("fx-won", body, "15881688", sampleTimestamp())
        assertEquals(listOf(input), SmsPreFilter().filter(listOf(input)))
        assertEquals(SmsType.PAYMENT, SmsIncomeFilter().classify(body).first)
        val result = runSuspend { matcher.matchPaymentCandidates(listOf(input)) }
        assertEquals(listOf(28_500), result.matched.map { it.analysis.amount })
        assertEquals(28_500, AppNotificationTransactionParser.parseExpense(body, "KB국민", "test.kb")?.amount)
    }

    @Test
    fun previouslyLearnedBalanceRegexCannotSupplyTheAmountForFastPath() {
        val dao = InMemorySmsPatternDao()
        // 발신자 규칙을 내려받지 못한 경우에도 기존 오학습 규칙이 잔액을 꺼낼 수 없다.
        val matcher = createMatcher(FakeSmsRegexRuleDao(emptyList()), dao)
        val body = "[신한]12/12 22:20\n1234*567\n테스트상점\n출금\n3,500\n잔액87,000원"
        val input = SmsInput("old", body, "15998000", sampleTimestamp())
        val template = SmsTemplateEngine(SmsEmbeddingService()).templateize(body)
        runSuspend {
            dao.insert(SmsPatternEntity(
                smsTemplate = template, senderAddress = input.address, embedding = emptyList(),
                amountRegex = """([\d,]+)원""", storeRegex = """\n([^\n]+)\n출금"""
            ))
        }
        val result = runSuspend { matcher.matchPaymentCandidates(listOf(input)) }
        assertTrue(result.matched.isEmpty())
        assertEquals(listOf(input), result.unmatched)
        assertEquals(1, dao.getSingle().matchCount)
    }

    @Test
    fun failuresCountFixedGroupsWithoutChangingTheLegacyCountsOrPreview() = runBlocking {
        val writes = mutableMapOf<String, Long>()
        val counters = SmsRuleCounters(disabled = false) { path, delta ->
            writes[path] = writes.getOrDefault(path, 0L) + delta
        }
        val rule = SmsRegexRuleEntity(
            senderAddress = "15447200", type = "expense", ruleKey = "not-a-diagnostic-key",
            bodyRegex = """승인\s+([\d,]+)원""", amountGroup = "1", storeGroup = "merchant"
        )
        val matcher = createMatcher(FakeSmsRegexRuleDao(listOf(rule)), counters = counters)
        val first = SmsInput("example-id", "KB국민카드 승인 10:01 12,300원 가상커피", "+82-1588-1688", sampleTimestamp())
        val inputs = listOf(
            first,
            first.copy(id = "another-id", body = "KB국민카드 승인 20:45 990원 가상상점명변경", date = 10L),
            first.copy(address = "15447200", body = "신한카드 승인 8,100원 12:24 가상마트"),
            first.copy(address = "app:example")
        )
        matcher.previewPaymentCandidates(inputs)
        assertTrue(writes.isEmpty())
        assertEquals(inputs, matcher.matchPaymentCandidates(inputs).unmatched)
        assertEquals(
            mapOf(
                "sms_origin/aggregate_v3/kb_card/no_rule" to 2L,
                "sms_origin/aggregate_v3/other/local_miss" to 1L,
                "sms_origin/aggregate_v3/other/no_rule" to 1L,
                "sms_origin/failure_v1/kb_card/no_rule/fast_path_rule_lookup/no_active_rule/a_t_w" to 2L,
                "sms_origin/failure_v1/other/local_miss/fast_path_regex/store_extract_failed/a_w_t" to 1L
            ),
            writes
        )
    }

    private fun createMatcher(
        ruleDao: SmsRegexRuleDao,
        patterns: SmsPatternDao = InMemorySmsPatternDao(),
        counters: SmsRuleCounters = SmsRuleCounters(null)
    ): SmsRegexRuleMatcher {
        return SmsRegexRuleMatcher(
            ruleRepository = SmsRegexRuleRepository(ruleDao),
            smsPatternDao = patterns,
            templateEngine = SmsTemplateEngine(SmsEmbeddingService()),
            ruleCounters = counters,
            channelProbeCollector = SmsChannelProbeCollector(EmptySmsChannelProbeLogDao())
        )
    }

    private fun coveredIssuerSamples(): List<Sample> {
        val dateTime = "2026-04-24 13:45"
        val dateOnly = "2026-04-24 00:00"
        return listOf(
            Sample(
                issuer = "KB국민",
                sender = "16449999",
                body = "[KB]04/24 13:45\n1234*5678\n스타벅스출금\n12,300\n잔액100,000",
                amount = 12_300,
                store = "스타벅스",
                card = "KB",
                dateTime = dateTime
            ),
            Sample(
                issuer = "신한",
                sender = "15447200",
                body = listOf(
                    "신한카드(1234)승인 홍길동",
                    "12,300원(일시불)04/24 13:45 스타벅스 누적100,000원"
                ).joinToString(" "),
                amount = 12_300,
                store = "스타벅스",
                card = "신한카드",
                dateTime = dateTime
            ),
            Sample(
                issuer = "신한 카드번호입력",
                sender = "15447200",
                body = listOf(
                    "[Web발신]",
                    "RE:신한 카드번호입력승인 홍길동님(1234) 04/24 13:45 18,700원 SK 세븐모바일"
                ).joinToString("\n"),
                amount = 18_700,
                store = "SK 세븐모바일",
                card = "신한",
                dateTime = dateTime
            ),
            Sample(
                issuer = "현대",
                sender = "15776200",
                body = listOf(
                    "현대카드 홍길동 승인",
                    "홍길동",
                    "12,300원 일시불",
                    "04/24 13:45",
                    "스타벅스",
                    "누적100,000원"
                ).joinToString("\n"),
                amount = 12_300,
                store = "스타벅스",
                card = "현대카드",
                dateTime = dateTime
            ),
            Sample(
                issuer = "삼성",
                sender = "15888900",
                body = "삼성1234승인 홍길동\n12,300원 3개월\n04/24 13:45 스타벅스\n누적100,000원",
                amount = 12_300,
                store = "스타벅스",
                card = "삼성",
                dateTime = dateTime
            ),
            Sample(
                issuer = "롯데",
                sender = "15888100",
                body = listOf(
                    "스타벅스",
                    "12,300원 승인",
                    "홍길동 롯데1234*5678*",
                    "일시불 04/24 13:45",
                    "누적100,000원"
                ).joinToString("\n"),
                amount = 12_300,
                store = "스타벅스",
                card = "롯데",
                dateTime = dateTime
            ),
            Sample(
                issuer = "우리",
                sender = "15889955",
                body = listOf(
                    "안내 ● 우리카드 이용안내",
                    "우리(1234)승인",
                    "홍길동님",
                    "12,300원 일시불",
                    "04/24 13:45",
                    "스타벅스",
                    "누적100,000원"
                ).joinToString("\n"),
                amount = 12_300,
                store = "스타벅스",
                card = "우리카드",
                dateTime = dateTime
            ),
            Sample(
                issuer = "NH농협",
                sender = "15881600",
                body = "NH카드1*2*승인\n홍길동\n12,300원 체크\n04/24 13:45\n스타벅스\n잔액100,000원",
                amount = 12_300,
                store = "스타벅스",
                card = "NH카드",
                dateTime = dateTime
            ),
            Sample(
                issuer = "NH농협 지역화폐",
                sender = "15881600",
                body = listOf(
                    "[Web발신]",
                    "NH카드5*6*승인",
                    "홍길동 8,000원 체크",
                    "(지역화폐 8,000원 사용)",
                    "04/24 13:45",
                    "더벤티 영천시"
                ).joinToString("\n"),
                amount = 8_000,
                store = "더벤티 영천시",
                card = "NH카드",
                dateTime = dateTime
            ),
            Sample(
                issuer = "NH농협 자동출금",
                sender = "15882100",
                body = listOf(
                    "[Web발신]",
                    "농협04/24 13:45 352-****-6488-03 자동출금33,980원(신한카드) 잔액-11,024,387원"
                ).joinToString("\n"),
                amount = 33_980,
                store = "신한카드",
                card = "농협",
                dateTime = dateTime
            ),
            Sample(
                issuer = "롯데 무누적 승인",
                sender = "15888100",
                body = listOf(
                    "[Web발신]",
                    "(주)마이리얼트립",
                    "250,158원 승인",
                    "홍길동 롯데8*2*",
                    "일시불 04/24 13:45"
                ).joinToString("\n"),
                amount = 250_158,
                store = "(주)마이리얼트립",
                card = "롯데",
                dateTime = dateTime
            ),
            Sample(
                issuer = "스마일카드",
                sender = "15220080",
                body = "스마일카드승인 홍길동 12,300원 일시불 04/24 13:45 스타벅스 누적100,000원",
                amount = 12_300,
                store = "스타벅스",
                card = "스마일카드",
                dateTime = dateTime
            ),
            Sample(
                issuer = "하나카드 멀티라인",
                sender = "18001111",
                body = listOf(
                    "[Web발신]",
                    "금액",
                    "12,300원",
                    "카드",
                    "하나카드*",
                    "손님명",
                    "홍길동",
                    "거래종류",
                    "승인",
                    "거래구분",
                    "일시불",
                    "사용처",
                    "스타벅스",
                    "거래시간",
                    "04/24 13:45"
                ).joinToString("\n"),
                amount = 12_300,
                store = "스타벅스",
                card = "하나카드*",
                dateTime = dateTime
            ),
            Sample(
                issuer = "롯데법인",
                sender = "15998800",
                body = listOf(
                    "[Web발신]",
                    "스타벅스",
                    "12,300원 승인",
                    "홍길동 롯데법인카드 1234",
                    "일시불 04/24 13:45",
                    "누적100,000원"
                ).joinToString("\n"),
                amount = 12_300,
                store = "스타벅스",
                card = "롯데법인카드",
                dateTime = dateTime
            ),
            Sample(
                issuer = "롯데법인 이용금액 출금",
                sender = "15998800",
                body = listOf(
                    "[Web발신]",
                    "이용금액이 기업은행에서 출금됐어요.",
                    "",
                    "- 출금액: 100,000원",
                    "- 출금일: 04/24",
                    "- 롯데법인(1234)"
                ).joinToString("\n"),
                amount = 100_000,
                store = "롯데법인",
                card = "롯데법인",
                dateTime = dateOnly
            ),
            Sample(
                issuer = "롯데법인 원화 해외승인",
                sender = "15998800",
                body = listOf(
                    "ADOBE",
                    "KRW 39,050 해외승인",
                    "홍길동 롯데법인1234",
                    "일시불 04/24 13:45",
                    "누적100,000원"
                ).joinToString("\n"),
                amount = 39_050,
                store = "ADOBE",
                card = "롯데법인",
                dateTime = dateTime
            ),
            Sample(
                issuer = "카카오뱅크 카드결제",
                sender = "15993333",
                body = listOf(
                    "[Web발신]",
                    "[카카오뱅크] 카드결제",
                    "홍길동(1234)",
                    "04/24 13:45",
                    "12,300원",
                    "스타벅스",
                    "잔액 100,000원"
                ).joinToString("\n"),
                amount = 12_300,
                store = "스타벅스",
                card = "카카오뱅크",
                dateTime = dateTime
            ),
            Sample(
                issuer = "부산BC",
                sender = "15884000",
                body = listOf(
                    "부산BC(1234)",
                    "12,300원 사용",
                    "개인",
                    "홍길동님",
                    "일시불 04/24 13:45",
                    "총누적",
                    "100,000원",
                    "스타벅스"
                ).joinToString("\n"),
                amount = 12_300,
                store = "스타벅스",
                card = "부산BC",
                dateTime = dateTime
            ),
            Sample(
                issuer = "계좌 메모 출금",
                sender = "15446200",
                body = listOf(
                    "출금",
                    "04/24 13:45",
                    "12,300",
                    "계좌",
                    "1234****5678",
                    "내용",
                    "메모",
                    "스타벅스",
                    "잔액",
                    "100,000"
                ).joinToString("\n"),
                amount = 12_300,
                store = "스타벅스",
                card = "1234****5678",
                dateTime = dateTime
            ),
            Sample(
                issuer = "농협 출금",
                sender = "15882100",
                body = listOf(
                    "[Web발신]",
                    "농협 출금12,300원",
                    "04/24 13:45 352-****-6488-03 스타벅스 잔액100,000원"
                ).joinToString("\n"),
                amount = 12_300,
                store = "스타벅스",
                card = "농협",
                dateTime = dateTime
            ),
            Sample(
                issuer = "KB국민카드 앱",
                sender = "15881688",
                body = listOf(
                    "[Web발신]",
                    "KB국민카드1234",
                    "승인",
                    "12,300원 (일시불)",
                    "스타벅스",
                    "고객명",
                    "홍길동님",
                    "승인시각",
                    "04/24 13:45",
                    "누적",
                    "100,000원"
                ).joinToString("\n"),
                amount = 12_300,
                store = "스타벅스",
                card = "KB국민카드",
                dateTime = dateTime
            ),
            Sample(
                issuer = "롯데카드 결제대금 출금",
                sender = "15888100",
                body = "[Web발신]\n[롯데카드] 홍길동님, 4월 결제대금 120,000원 중 100,000원 04/24 출금되었습니다.",
                amount = 100_000,
                store = "롯데",
                card = "롯데",
                dateTime = dateOnly
            ),
            Sample(
                issuer = "신한카드 결제대금 인출",
                sender = "15447000",
                body = listOf(
                    "[Web발신]",
                    "[신한카드] 결제대금 인출 안내",
                    "- 홍길동님 결제대금(1234)",
                    "- 120,000원 중 100,000원",
                    "  04/24일 인출 되었습니다."
                ).joinToString("\n"),
                amount = 100_000,
                store = "신한",
                card = "신한",
                dateTime = dateOnly
            ),
            Sample(
                issuer = "씨티카드",
                sender = "15661000",
                body = listOf(
                    "[Web발신]",
                    "씨티카드(1234*56*)",
                    "홍길동님",
                    "04/24 13:45",
                    "일시불 12,300원",
                    "스타벅스"
                ).joinToString("\n"),
                amount = 12_300,
                store = "스타벅스",
                card = "씨티카드",
                dateTime = dateTime
            ),
            Sample(
                issuer = "NH농협 신용승인",
                sender = "15881600",
                body = listOf(
                    "[Web발신]",
                    "NH카드1*2*신용승인",
                    "홍길동",
                    "12,300원",
                    "04/24 13:45",
                    "스타벅스",
                    "총누적100,000원"
                ).joinToString("\n"),
                amount = 12_300,
                store = "스타벅스",
                card = "NH카드",
                dateTime = dateTime
            ),
            Sample(
                issuer = "새마을금고 수수료",
                sender = "15999000",
                body = "[Web발신]\n[새마을금고] 1234*5678 입출금알림수수료 500원 출금 1234*5678 04/24 13:45 잔액100,000원",
                amount = 500,
                store = "입출금알림수수료",
                card = "1234*5678",
                dateTime = dateTime
            )
        )
    }

    private fun loadAssetRules(): List<SmsRegexRuleEntity> {
        val root = JsonParser.parseString(assetFile().readText()).asJsonObject
        val smsRules = root.getAsJsonObject("sms_rules")
        return smsRules.entrySet().flatMap { (sender, senderNode) ->
            senderNode.asJsonObject.entrySet().flatMap { (type, typeNode) ->
                typeNode.asJsonObject.entrySet().map { (ruleKey, ruleNode) ->
                    val ruleObject = ruleNode.asJsonObject
                    SmsRegexRuleEntity(
                        senderAddress = sender,
                        type = type,
                        ruleKey = ruleKey,
                        bodyRegex = ruleObject.string("bodyRegex"),
                        amountGroup = ruleObject.string("amountGroup"),
                        storeGroup = ruleObject.string("storeGroup"),
                        cardGroup = ruleObject.string("cardGroup"),
                        dateGroup = ruleObject.string("dateGroup"),
                        priority = ruleObject.int("priority"),
                        status = ruleObject.string("status"),
                        source = ruleObject.string("source").ifBlank { "asset" },
                        version = ruleObject.int("version").takeIf { it > 0 } ?: 1
                    )
                }
            }
        }
    }

    private fun assetFile(): File {
        return listOf(
            File("src/main/assets/sms_rules_v1.json"),
            File("app/src/main/assets/sms_rules_v1.json")
        ).first { it.isFile }
    }

    private fun sampleTimestamp(): Long {
        return Calendar.getInstance(Locale.KOREA).apply {
            set(Calendar.YEAR, 2026)
            set(Calendar.MONTH, Calendar.APRIL)
            set(Calendar.DAY_OF_MONTH, 24)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun JsonObject.string(key: String): String {
        return get(key)?.asString.orEmpty()
    }

    private fun JsonObject.int(key: String): Int {
        return get(key)?.asInt ?: 0
    }

    private fun <T> runSuspend(block: suspend () -> T): T {
        val latch = CountDownLatch(1)
        var outcome: Result<T>? = null
        block.startCoroutine(
            object : Continuation<T> {
                override val context = EmptyCoroutineContext

                override fun resumeWith(result: Result<T>) {
                    outcome = result
                    latch.countDown()
                }
            }
        )

        assertTrue("suspend block timed out", latch.await(5, TimeUnit.SECONDS))
        return outcome?.getOrThrow() ?: error("suspend block did not produce a result")
    }

    private data class Sample(
        val issuer: String,
        val sender: String,
        val body: String,
        val amount: Int,
        val store: String,
        val card: String,
        val dateTime: String
    )

    private class FakeSmsRegexRuleDao(initialRules: List<SmsRegexRuleEntity>) : SmsRegexRuleDao {
        private val rules = initialRules.associateBy { it.key() }.toMutableMap()
        var matchCountUpdates: Int = 0
            private set

        override suspend fun insert(rule: SmsRegexRuleEntity) {
            rules[rule.key()] = rule
        }

        override suspend fun insertAll(rules: List<SmsRegexRuleEntity>) {
            rules.forEach { insert(it) }
        }

        override suspend fun insertMissing(rules: List<SmsRegexRuleEntity>) {
            rules.forEach { rule -> this.rules.putIfAbsent(rule.key(), rule) }
        }

        override suspend fun getActiveRulesBySender(senderAddress: String): List<SmsRegexRuleEntity> {
            return rules.values
                .filter { it.senderAddress == senderAddress && it.status == "ACTIVE" }
                .sortedWith(ruleSort())
        }

        override suspend fun getActiveRulesBySenderAndType(
            senderAddress: String,
            type: String
        ): List<SmsRegexRuleEntity> {
            return rules.values
                .filter {
                    it.senderAddress == senderAddress &&
                        it.type == type &&
                        it.status == "ACTIVE"
                }
                .sortedWith(ruleSort())
        }

        override suspend fun getRule(
            senderAddress: String,
            type: String,
            ruleKey: String
        ): SmsRegexRuleEntity? {
            return rules[RuleKey(senderAddress, type, ruleKey)]
        }

        override suspend fun incrementMatchCount(
            senderAddress: String,
            type: String,
            ruleKey: String,
            timestamp: Long
        ): Int {
            val key = RuleKey(senderAddress, type, ruleKey)
            val rule = rules[key] ?: return 0
            rules[key] = rule.copy(
                matchCount = rule.matchCount + 1,
                lastMatchedAt = timestamp,
                updatedAt = timestamp,
                priority = (rule.priority + 10).coerceAtMost(1000),
                status = "ACTIVE"
            )
            matchCountUpdates += 1
            return 1
        }

        override suspend fun incrementFailCount(
            senderAddress: String,
            type: String,
            ruleKey: String,
            inactiveThreshold: Int,
            timestamp: Long
        ): Int {
            val key = RuleKey(senderAddress, type, ruleKey)
            val rule = rules[key] ?: return 0
            val failCount = rule.failCount + 1
            rules[key] = rule.copy(
                failCount = failCount,
                updatedAt = timestamp,
                priority = (rule.priority - 15).coerceAtLeast(0),
                status = if (rule.matchCount == 0 && failCount >= inactiveThreshold) {
                    "INACTIVE"
                } else {
                    rule.status
                }
            )
            return 1
        }

        override suspend fun updatePriority(
            senderAddress: String,
            type: String,
            ruleKey: String,
            priority: Int,
            timestamp: Long
        ): Int {
            val key = RuleKey(senderAddress, type, ruleKey)
            val rule = rules[key] ?: return 0
            rules[key] = rule.copy(priority = priority, updatedAt = timestamp)
            return 1
        }

        override suspend fun updateStatus(
            senderAddress: String,
            type: String,
            ruleKey: String,
            status: String,
            timestamp: Long
        ): Int {
            val key = RuleKey(senderAddress, type, ruleKey)
            val rule = rules[key] ?: return 0
            rules[key] = rule.copy(status = status, updatedAt = timestamp)
            return 1
        }

        override suspend fun deleteBySender(senderAddress: String): Int {
            val keys = rules.keys.filter { it.senderAddress == senderAddress }
            keys.forEach { rules.remove(it) }
            return keys.size
        }

        override suspend fun deleteAll() {
            rules.clear()
        }

        private fun SmsRegexRuleEntity.key(): RuleKey {
            return RuleKey(senderAddress, type, ruleKey)
        }

        private fun ruleSort(): Comparator<SmsRegexRuleEntity> {
            return compareByDescending<SmsRegexRuleEntity> { it.priority }
                .thenByDescending { it.lastMatchedAt }
                .thenByDescending { it.updatedAt }
        }

        private data class RuleKey(
            val senderAddress: String,
            val type: String,
            val ruleKey: String
        )
    }

    private class EmptySmsChannelProbeLogDao : SmsChannelProbeLogDao {
        override suspend fun insert(log: SmsChannelProbeLogEntity) = Unit
        override suspend fun deleteOlderThan(minCreatedAt: Long): Int = 0
    }
}

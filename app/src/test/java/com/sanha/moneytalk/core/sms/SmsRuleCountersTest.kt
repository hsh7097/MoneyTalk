package com.sanha.moneytalk.core.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsRuleCountersTest {
    @Test
    fun pathsOnlyContainTheFixedBankAndOutcome() {
        val counters = SmsRuleCounters(null)
        val paths = SmsRuleCounters.Bank.entries.flatMap { bank ->
            SmsRuleCounters.Event.entries.map { event -> counters.path(bank, event) }
        }
        assertEquals(16, paths.distinct().size)
        val allowed = Regex("sms_origin/aggregate_v3/(kakao|kb_bank|kb_card|other)/(no_rule|local_miss|learned_single|learned_group)")
        assertTrue(paths.all(allowed::matches))
    }

    @Test
    fun unknownInputNeverBecomesPartOfThePath() {
        assertEquals(SmsRuleCounters.Bank.KAKAO, SmsRuleCounters.Bank.fromSender("1599-3333"))
        assertEquals(SmsRuleCounters.Bank.KB_BANK, SmsRuleCounters.Bank.fromSender("16449999"))
        assertEquals(SmsRuleCounters.Bank.KB_CARD, SmsRuleCounters.Bank.fromSender("15881688"))
        listOf("01012345678", "unknown/name", "가상가게 13,000원", "app:sample", "").forEach {
            assertEquals(SmsRuleCounters.Bank.OTHER, SmsRuleCounters.Bank.fromSender(it))
        }
    }
}

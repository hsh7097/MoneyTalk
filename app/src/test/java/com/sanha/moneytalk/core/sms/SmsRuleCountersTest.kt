package com.sanha.moneytalk.core.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test
    fun everyKnownShapeHasOneSyntheticExampleAndAmbiguousAmountsStayUnknown() {
        val examples = mapOf(
            "a_t_w" to "가상카드 승인 09:30 1,200원 가상가게",
            "a_w_t" to "가상카드 승인 1,200원 09:30 가상가게",
            "a_w" to "가상카드 승인 1,200원 가상가게 일시불",
            "w_a" to "가상카드 1,200원 승인 가상가게 일시불",
            "d_w_b" to "가상은행 출금 1,200원 가상가게 잔액 8,800원",
            "d_n_b" to "가상은행 가상가게\n출금\n1,200\n잔액 8,800원",
            "d_w" to "가상은행 09:30 출금 1,200원 가상가게",
            "w_d" to "가상은행 09:30 1,200원 출금 가상가게"
        )
        assertEquals(SmsRuleShape.entries.size - 1, examples.size)
        for ((code, synthetic) in examples) {
            assertEquals(code, SmsRuleShape.classify("16449999", synthetic)?.name?.lowercase())
        }
        assertEquals(
            SmsRuleShape.UNKNOWN,
            SmsRuleShape.classify("16449999", "가상카드 승인 가상가게 1,200원 2,400원")
        )
    }

    @Test
    fun accountLabelDoesNotOverrideTheActualTransaction() {
        val sender = "16449999"
        assertEquals(SmsRuleShape.A_T_W, SmsRuleShape.classify(sender, "입출금통장 가상카드 승인 09:30 1,200원 가상가게"))
        assertEquals(SmsRuleShape.A_W_T, SmsRuleShape.classify(sender, "입출금통장 가상카드 승인 1,200원 09:30 가상가게"))
        assertEquals(SmsRuleShape.D_W_B, SmsRuleShape.classify(sender, "입출금통장 출금 1,200원 가상가게 잔액 8,800원"))
        assertNull(SmsRuleShape.classify(sender, "입출금통장 1,200원 가상가게 잔액 8,800원"))
    }

    @Test
    fun personalUnknownAndAppSendersAndNonReceiptsHaveNoShape() {
        val receipt = "가상카드 승인 12,300원 09:30 가상가게"
        for (sender in listOf("01000000000", "07000000000", "12345678", "app:example", "", "15881688/id")) {
            assertNull(SmsRuleShape.classify(sender, receipt))
        }
        for (body in listOf(
            "오늘 오전 09:30에 모여서 각자 12,300원 준비", "(광고) $receipt", "인증번호 123456 $receipt",
            "가상카드 승인거절 12,300원 09:30 가상가게", "가상카드 승인취소 12,300원 09:30 가상가게"
        )) {
            assertNull(SmsRuleShape.classify("15881688", body))
        }
    }

    @Test
    fun onlyExactStageReasonPairsAndConstantIncrementsCanReachTheWriter() {
        val writes = mutableListOf<Pair<String, Long>>()
        val counters = SmsRuleCounters(disabled = false) { path, delta -> writes += path to delta }
        for (failure in SmsRuleFailure.entries) {
            assertEquals(failure, SmsRuleFailure.from(failure.stage, failure.reason))
            for (bank in SmsRuleCounters.Bank.entries) {
                for (shape in SmsRuleShape.entries) counters.incrementFailure(bank, failure, shape)
            }
        }
        val detail = Regex(
            "sms_origin/failure_v1/(kakao|kb_bank|kb_card|other)/" +
                "(no_rule/fast_path_rule_lookup/no_active_rule|" +
                "local_miss/(fast_path_regex_compile/invalid_regex|fast_path_regex/(no_regex_match|amount_extract_failed|amount_not_confirmed|store_extract_failed)|" +
                "fast_path_local_template/local_template_mismatch|fast_path_local_regex_compile/local_regex_compile_failed|" +
                "fast_path_local_regex/local_(no_regex_match|amount_extract_failed|amount_not_confirmed|store_extract_failed)|unknown/unknown))/" +
                "(a_t_w|a_w_t|a_w|w_a|d_w_b|d_n_b|d_w|w_d|unknown)"
        )
        val paths = writes.map { it.first }.filter { "failure_v1" in it }
        assertEquals(4 * 13 * 9, paths.distinct().size)
        assertTrue(paths.all(detail::matches))
        assertTrue(writes.all { it.second == 1L })
        assertEquals(SmsRuleFailure.UNKNOWN, SmsRuleFailure.from("fast_path_regex", "이름/1234"))
        assertEquals(SmsRuleFailure.UNKNOWN, SmsRuleFailure.from("fast_path_regex", "local_template_mismatch"))
        assertEquals(SmsRuleFailure.UNKNOWN, SmsRuleFailure.from("임의/값", "no_active_rule"))
    }

    @Test
    fun disabledWriterSendsNothingAndRejectedDetailDoesNotChangeExistingEvents() {
        val writes = mutableListOf<String>()
        val bank = SmsRuleCounters.Bank.KAKAO
        for (disabled in listOf(true, false)) {
            val counters = SmsRuleCounters(disabled) { path, _ ->
                if ("failure_v1" in path) error("synthetic rejection")
                writes += path
            }
            counters.incrementFailure(bank, SmsRuleFailure.NO_RULE, SmsRuleShape.D_W)
            counters.incrementFailure(bank, SmsRuleFailure.MISS, null)
            counters.increment(bank, SmsRuleCounters.Event.LEARNED_SINGLE)
            counters.increment(bank, SmsRuleCounters.Event.LEARNED_GROUP)
            if (disabled) assertTrue(writes.isEmpty())
        }
        assertEquals(
            listOf("no_rule", "local_miss", "learned_single", "learned_group")
                .map { "sms_origin/aggregate_v3/kakao/$it" },
            writes
        )
    }
}

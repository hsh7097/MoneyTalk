package com.sanha.moneytalk.core.sms

/** 매처의 마지막 실패만 고정된 단계·사유 쌍으로 변환한다. 원래 문자열은 경로에 넣지 않는다. */
internal enum class SmsRuleFailure(val stage: String, val reason: String) {
    NO_RULE("fast_path_rule_lookup", "no_active_rule"),
    COMPILE("fast_path_regex_compile", "invalid_regex"),
    MISS("fast_path_regex", "no_regex_match"),
    AMOUNT("fast_path_regex", "amount_extract_failed"),
    UNCONFIRMED("fast_path_regex", "amount_not_confirmed"),
    STORE("fast_path_regex", "store_extract_failed"),
    TEMPLATE("fast_path_local_template", "local_template_mismatch"),
    LOCAL_COMPILE("fast_path_local_regex_compile", "local_regex_compile_failed"),
    LOCAL_MISS("fast_path_local_regex", "local_no_regex_match"),
    LOCAL_AMOUNT("fast_path_local_regex", "local_amount_extract_failed"),
    LOCAL_UNCONFIRMED("fast_path_local_regex", "local_amount_not_confirmed"),
    LOCAL_STORE("fast_path_local_regex", "local_store_extract_failed"),
    UNKNOWN("unknown", "unknown");

    companion object {
        fun from(stage: String, reason: String): SmsRuleFailure =
            entries.firstOrNull { it.stage == stage && it.reason == reason } ?: UNKNOWN
    }
}

/** 거래 표지의 상대 순서만 구분한다. 문자마다 토큰을 만들거나 본문을 치환하지 않는다. */
internal enum class SmsRuleShape {
    A_T_W, A_W_T, A_W, W_A, D_W_B, D_N_B, D_W, W_D, UNKNOWN;

    companion object {
        // 내장 규칙의 금융사 대표번호만 허용한다. 원격 규칙 추가로 진단 범위가 넓어지지 않는다.
        private val senders = SmsFilter.kbBankSenders + setOf(
            "15662566", "15885000", "15998000", "16617654", "15220080", "15776000",
            "15776200", "15447200", "15881688", "15888100", "15889955", "15888900",
            "15447000", "15881600", "15882100", "18001111", "15998800", "15993333",
            "15884000", "15446200", "15661000", "15999000", "15778000"
        )
        private val preFilter = SmsPreFilter()
        private val action = Regex("""승인|결제|(?<!입)출금|인출""")
        private val time = Regex("""\d{1,2}:\d{2}""")
        private val won = Regex("""\d\h*원""")
        private val balance = Regex("""잔액|잔고""")

        /** null은 세부 집계 대상 밖이다. 결제 후보 중 순서를 확정할 수 없는 경우만 UNKNOWN이다. */
        fun classify(senderKey: String, body: String): SmsRuleShape? {
            if (senderKey !in senders || preFilter.lacksPaymentRequirements(body) ||
                preFilter.isObviouslyNonPayment(body)
            ) return null
            val marker = action.find(body) ?: return null
            val amount = PaymentAmountPolicy.find(body)
                ?: return if (won.containsMatchIn(body)) UNKNOWN else null
            val start = marker.range.first
            val position = amount.range.first
            val debit = marker.value == "출금" || marker.value == "인출"
            val hasBalance = balance.find(body, position) != null
            if (body[amount.range.last] != '원') {
                return if (debit && start < position && hasBalance) D_N_B else UNKNOWN
            }
            if (position < start) return if (debit) W_D else W_A
            if (debit) return if (hasBalance) D_W_B else D_W
            val clock = time.find(body, start)?.range?.first ?: return A_W
            return if (clock < position) A_T_W else A_W_T
        }
    }
}

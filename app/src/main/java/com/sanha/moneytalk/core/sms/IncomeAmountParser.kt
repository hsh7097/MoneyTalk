package com.sanha.moneytalk.core.sms

/** 원화 금액 중 거래에 해당하는 값만 선택한다. 계좌번호나 잔액만 남으면 저장하지 않는다. */
internal object IncomeAmountParser {
    private val amount = Regex(
        """(?<![\d,.])(\d{1,3}(?:,\d{3})+|\d+)\h*원(?=[^가-힣]|$|이|을|입금|정)"""
    )
    private val numberLine = Regex(
        """(?m)^\h*(?:입금(?:\h*[:：]\h*|\h+))?[+-]?(\d{1,3}(?:,\d{3})+|\d+)\h*$"""
    )

    fun hasAmountLine(message: String): Boolean = numberLine.containsMatchIn(message)
    private val otherLabel = Regex(
        """(?:잔액|잔고|누적|누계|한도|가능금액|취소후|취소잔액|원승인|원결제|원거래|기존결제|최초승인|기존승인|승인잔액|수수료)(?:금액|액)?[:：(\[+-]*$"""
    )
    private val depositLabel = Regex("""입금(?:완료|금액|액)?[:：(\[+-]*$""")
    private val suffix = Regex("""^입금""")
    private val whitespace = Regex("""\s+""")

    fun extract(message: String): Int {
        if (TransactionMessagePolicy.isIncomplete(message)) return 0
        if (CancellationNotice.matches(message)) return 0
        val amounts = mutableListOf<Pair<Int, Int>>()
        fun consider(match: MatchResult, bare: Boolean) {
            val token = match.groups[1] ?: return
            val value = token.value.replace(",", "").toIntOrNull() ?: return
            if (value <= 0) return
            val before = message.substring(0, token.range.first).replace(whitespace, "")
            if (otherLabel.containsMatchIn(before)) return
            val explicit = depositLabel.containsMatchIn(before)
            if (bare && !explicit) return
            val after = message.substring(match.range.last + 1).trimStart()
            val score = when {
                explicit -> 3
                suffix.containsMatchIn(after) -> 2
                else -> 1
            }
            amounts += value to score
        }
        amount.findAll(message).forEach { consider(it, bare = false) }
        numberLine.findAll(message).forEach { consider(it, bare = true) }
        val best = amounts.maxOfOrNull { it.second } ?: return 0
        return amounts.first { it.second == best }.first
    }
}

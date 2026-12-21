package com.sanha.moneytalk.core.sms

/** 원화 금액 중 거래에 해당하는 값만 선택한다. 계좌번호나 잔액만 남으면 저장하지 않는다. */
internal object IncomeAmountParser {
    private val amount = Regex(
        """(?<![\d,.])(\d{1,3}(?:,\d{3})+|\d+)\h*원(?=[^가-힣]|$|이|을|입금|취소|환불|정)"""
    )
    private val numberLine = Regex(
        """(?m)^\h*(?:(?:출금\h*취소|입금|환불|취소\h*금액)(?:\h*[:：]\h*|\h+))?[+-]?(\d{1,3}(?:,\d{3})+|\d+)\h*$"""
    )

    fun hasAmountLine(message: String): Boolean = numberLine.containsMatchIn(message)
    private val otherLabel = Regex(
        """(?:잔액|잔고|누적|누계|한도|가능금액|취소후|취소잔액|원승인|원결제|원거래|기존결제|최초승인|기존승인|승인잔액|수수료)(?:금액|액)?[:：(\[+-]*$"""
    )
    private val originalLabel = Regex("""(?:결제|승인|이용)(?:금액|액)?[:：(\[+-]*$""")
    private val refundLabel = Regex("""(?:취소|환불)(?:승인|완료|처리|입금)?(?:금액|액|금)?[:：(\[+-]*$""")
    private val depositLabel = Regex("""입금(?:완료|금액|액)?[:：(\[+-]*$""")
    private val suffix = Regex("""^(?:부분)?(?:취소|환불|입금)""")
    private val whitespace = Regex("""\s+""")

    fun extract(message: String): Int {
        if (TransactionMessagePolicy.isIncomplete(message)) return 0
        val status = RefundSmsPolicy.status(message)
        if (status == RefundSmsPolicy.Status.PENDING || status == RefundSmsPolicy.Status.REJECTED) return 0
        val refund = status == RefundSmsPolicy.Status.CONFIRMED
        // RCS의 독립된 전액 취소 제목 아래에 카드사가 '승인'으로 표기한 영수증이 올 수 있다.
        val fullCancellation = refund && message.substringBefore('\n').trim() == "승인취소" &&
            !message.contains("부분") && !message.contains("일부")
        val amounts = mutableListOf<Pair<Int, Int>>()
        fun consider(match: MatchResult, bare: Boolean) {
            val token = match.groups[1] ?: return
            val value = token.value.replace(",", "").toIntOrNull() ?: return
            if (value <= 0) return
            val before = message.substring(0, token.range.first).replace(whitespace, "")
            if (otherLabel.containsMatchIn(before)) return
            val explicit = refundLabel.containsMatchIn(before) || depositLabel.containsMatchIn(before)
            if (bare && !explicit) return
            val after = message.substring(match.range.last + 1).trimStart()
            val score = when {
                explicit -> 3
                refund && !fullCancellation && originalLabel.containsMatchIn(before) &&
                    !suffix.containsMatchIn(after) -> return
                suffix.containsMatchIn(after) -> 2
                else -> 1
            }
            amounts += value to score
        }
        amount.findAll(message).forEach { consider(it, bare = false) }
        numberLine.findAll(message).forEach { consider(it, bare = true) }
        val best = amounts.maxOfOrNull { it.second } ?: return 0
        // 취소 금액이 모호하면 원거래까지 환불한 것으로 간주하지 않는다.
        val candidates = amounts.filter { it.second == best }.map { it.first }.distinct()
        return if (refund) candidates.singleOrNull() ?: 0 else candidates.first()
    }
}

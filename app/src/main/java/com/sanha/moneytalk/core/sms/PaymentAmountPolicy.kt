package com.sanha.moneytalk.core.sms

/** 정규식 캡처, 앱 알림, AI 응답이 동일한 원문 거래 금액을 가리키는지 확인한다. */
internal object PaymentAmountPolicy {
    data class Amount(val value: Int, val range: IntRange)

    private val number = Regex("""(?<![\d,.])(\d{1,3}(?:,\d{3})+|\d+)(?!\d|[,.]\d)(\h*원(?!룸))?""")
    private val whitespace = Regex("""\s+""")
    private val otherAmount = Regex(
        """(?:잔액|잔고|보유|누적|누계|한도|가능금액|가능액|남은금액|원승인|원결제|원거래|기존결제|최초승인|기존승인|수수료|""" +
            """지원금?|할인|캐시백|캐쉬백|환산|예상|예정)(?:이용|승인|결제|사용)?(?:금액|액)?[:：(\[+-]*$"""
    )
    private val debit = Regex("""(?:출금|인출|현금IC|결제|승인|송금|이체|이용|사용)(?:완료|금액|액)?[:：(\[+-]*$""")
    private val bareDebit = Regex("""(?:출금|인출|현금IC)(?:금액|액)?[:：+-]*$""")
    private val wonPrefix = Regex("""(?:KRW|₩|원화(?:결제|승인|출금|청구)?(?:금액|액)?)[:：(\[+-]*$""", RegexOption.IGNORE_CASE)
    private val estimatePrefix = Regex("""(?:약|참고용?|예상|환산)(?:금액|액)?[:：(\[]*$""")
    private val estimateSuffix = Regex("""^\h*[(\[]?\h*(?:예상|예정|참고|환산|환율)""")
    private const val FOREIGN = """(?:USD|JPY|EUR|GBP|CNY|HKD|TWD|AUD|CAD|SGD|THB|VND|CHF|NZD|달러|엔화?|유로|위안|[$€£¥])"""
    private val exchangeRate = Regex("""(?:환율[:：=]?|(?<![\d,.])1$FOREIGN[)\]]?[:：=])$""", RegexOption.IGNORE_CASE)
    private val foreignAmount = Regex(
        """(?:\d[\d,.]*\h*\(?\h*$FOREIGN(?![A-Za-z가-힣])|(?<![A-Za-z])$FOREIGN\h*[\d,.]+)""",
        RegexOption.IGNORE_CASE
    )

    fun hasForeignAmount(body: String): Boolean = foreignAmount.containsMatchIn(body)

    fun confirmedWon(body: String): Amount? = candidates(body, explicitOnly = true)

    fun isWonPaymentLabel(body: String): Boolean =
        body.contains("원화") && body.contains("승인") && confirmedWon(body) != null

    fun find(body: String): Amount? = candidates(body, explicitOnly = hasForeignAmount(body))

    fun supports(body: String, amount: Int): Boolean =
        amount > 0 && find(body)?.value == amount

    /** 같은 숫자가 잔액에도 있을 수 있으므로 값만 비교하지 않고 캡처 위치도 확인한다. */
    fun captured(body: String, group: MatchGroup?, issuerRule: Boolean = false): Int? {
        if (group == null) return null
        val amount = find(body) ?: return null
        val first = group.value.indexOfFirst(Char::isDigit)
        val last = group.value.indexOfLast(Char::isDigit)
        if (first < 0) return null
        val start = group.range.first + first
        if (start == amount.range.first &&
            group.value.substring(first, last + 1).replace(",", "").toIntOrNull() == amount.value
        ) return amount.value

        // 외화만 캡처하는 기존 발신자 규칙은 상호·시각만 사용한다. 별도 확정된 원화가 필수다.
        if (issuerRule && foreignAmount.findAll(body).any { start in it.range }) return amount.value
        return null
    }

    /** 잔액 등의 숫자를 일반 금액보다 먼저 치환해 대체 정규식이 해당 위치를 학습하지 않게 한다. */
    fun maskOtherAmounts(text: String): String = number.replace(text) { match ->
        if (otherAmount.containsMatchIn(prefix(text, match.range.first))) {
            "{BALANCE}" + match.groupValues[2]
        } else {
            match.value
        }
    }

    private fun candidates(body: String, explicitOnly: Boolean): Amount? {
        var best: Amount? = null
        var rank = 0
        var ambiguous = false
        for (match in number.findAll(body)) {
            val before = prefix(body, match.range.first)
            val won = wonPrefix.find(before)
            val label = if (won != null) before.take(won.range.first) else before
            val after = body.substring(match.range.last + 1, (match.range.last + 49).coerceAtMost(body.length))
            val withUnit = match.groups[2] != null
            if (exchangeRate.containsMatchIn(label)) continue
            if (won != null && (estimatePrefix.containsMatchIn(label) || estimateSuffix.containsMatchIn(after))) continue
            // 수수료 자체가 출금된 알림과 다른 거래에 부기된 수수료를 구분한다.
            val feeDebit = withUnit && label.endsWith("수수료") && after.trimStart().startsWith("출금")
            if (!feeDebit && otherAmount.containsMatchIn(label)) continue
            if (!withUnit && after.firstOrNull()?.isWhitespace() == false) continue
            val priority = when {
                won != null -> 3
                explicitOnly -> continue
                withUnit && before.endsWith("원중") && (after.contains("출금") || after.contains("인출")) -> 2
                withUnit && debit.containsMatchIn(before) -> 2
                bareDebit.containsMatchIn(before) -> 2
                withUnit -> 1
                // 일부 은행은 금액을 시각과 계좌 라벨 사이의 독립된 줄로 보낸다.
                after.trimStart().startsWith("계좌") &&
                    body.substring(0, match.range.first).substringAfterLast('\n').isBlank() -> 1
                else -> continue
            }
            if (priority < rank) continue
            val value = match.groupValues[1].replace(",", "").toIntOrNull() ?: continue
            if (value <= 0) continue
            if (priority > rank) {
                rank = priority
                best = Amount(value, match.range)
                ambiguous = false
            } else if (value != best?.value) {
                ambiguous = true
            }
        }
        return best.takeUnless { ambiguous }
    }

    private fun prefix(text: String, offset: Int): String =
        text.substring((offset - 48).coerceAtLeast(0), offset).replace(whitespace, "")
}

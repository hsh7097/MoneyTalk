package com.sanha.moneytalk.core.sms

/** 문자·금융 앱 알림에 공통으로 적용하는 거래 상태와 이체 방향의 명시적 근거. */
internal object TransactionMessagePolicy {
    private const val STATUS =
        """거절|거부|실패|불가|반려|무효|예정|대기|보류|요청|미처리|미완료|미승인|불승인|지연(?!\h*후\h*(?:입금\h*)?완료)|처리\s*중|진행\s*중|한도\s*초과|잔액\s*부족|차단|제한|오류|되지\s*않|할\s*수\s*없(?:습니다|어요|음)?"""
    private const val STATUS_END = """(?=$|[^가-힣]|입니다|되|됐|됨|했|하|한|함|았|은|중|안내|사유|통지|으로|로)"""
    private val failure = Regex("""(?:승인거절|실패)$STATUS_END""")
    private val incomplete = Regex(
        """(?:승인|결제|출금|인출|입금|송금(?:\h*받기)?|이체|납부|거래)(?:이|가|은|는)?[\s:：(\[]*""" +
            """(?:[+-]?\d[\d,]*\h*원(?:이|을)?[\s(\[]*)?(?:처리(?:가|는)?\s*)?(?:$STATUS)$STATUS_END"""
    )
    private val standaloneFailure = Regex("""(?:^|[\s\[(]|카드)(?:미승인|불승인|한도\s*초과|잔액\s*부족)$STATUS_END""")
    private val statusLine = Regex(
        """(?m)^\h*[\[(]?\h*(?:처리\h*)?(?:상태\h*[:：]\h*)?(?:$STATUS)\h*[\])]?\h*$"""
    )
    private val helpLine = Regex(
        """(?m)(?<=\n)\h*(?:결제|승인|입금|출금|송금|이체)?\h*(?:거절|실패)\h*(?:시\h*)?문의[^\r\n]*$"""
    )

    // 정상 영수증 아래의 별도 문의 안내만 제외한다. 거래 자체의 거절·실패는 남긴다.
    fun withoutHelpLine(body: String): String = if (body.contains("문의")) helpLine.replace(body, "") else body

    fun isIncomplete(body: String): Boolean {
        val text = withoutHelpLine(body)
        return failure.containsMatchIn(text) || incomplete.containsMatchIn(text) ||
            standaloneFailure.containsMatchIn(text) || statusLine.containsMatchIn(text)
    }

    fun isStatusLine(line: String): Boolean = statusLine.matches(line)

    private val accountLabel = Regex("""(?:입금|출금)\h*계좌""")
    private val received = Regex("""송금\s*받|받았|받으셨|에게서|한테서|(?:으)?로부터""")
    private val sent = Regex("""(?:에게(?!서)|한테(?!서))\s*(?:[\d,]+\h*원(?:을)?\s*)?송금|송금(?:했|하였|해\s*드)|보냈""")
    private val withdrawal = Regex("""(?<!입)출금""")
    private const val TOSS_HEADER =
        """^\s*(?:\[Web발신]\s*)?\[토스뱅크]\s*(?:\d{2}[/-]\d{2}\h+\d{2}:\d{2}(?::[0-5]\d)?\s+)?"""
    private const val TRANSFER_AMOUNT = """(?:\d{1,3}(?:,\d{3})+|\d+)\h*원(?:을)?"""
    private val incomingRemittance = Regex(
        TOSS_HEADER + """([가-힣][가-힣*]{1,11})님(?:께서|이)\s+$TRANSFER_AMOUNT\s+보내(?:셨어요|셨습니다)\.?\s*$"""
    )
    private val outgoingRemittance = Regex(
        TOSS_HEADER + """$TRANSFER_AMOUNT\s+[가-힣][가-힣*]{1,11}님(?:께|에게|한테)\s+보냈(?:습니다|어요)\.?\s*$"""
    )

    fun remittanceSender(body: String): String? = incomingRemittance.matchEntire(body)?.groupValues?.get(1)

    /** '입금계좌'는 도착지 라벨이다. '송금'만으로는 수입인지 알 수 없다. */
    fun transferType(body: String): SmsType? {
        if (body.contains("보내") && remittanceSender(body) != null) return SmsType.INCOME
        if (body.contains("보냈") && outgoingRemittance.matches(body)) return SmsType.PAYMENT
        if (!body.contains("송금") && !accountLabel.containsMatchIn(body)) return null
        val text = accountLabel.replace(body, "")
        return when {
            text.contains("입금") -> null // 기존 입금 판정과 사유를 유지한다.
            withdrawal.containsMatchIn(text) -> SmsType.PAYMENT
            received.containsMatchIn(text) -> SmsType.INCOME
            sent.containsMatchIn(text) -> SmsType.PAYMENT
            text.contains("승인") || text.contains("결제") -> SmsType.PAYMENT
            text.contains("급여") || text.contains("월급") || text.contains("상여") -> null
            else -> SmsType.SKIP
        }
    }
}

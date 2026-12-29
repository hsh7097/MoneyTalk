package com.sanha.moneytalk.core.sms

/** 거래 취소 통지는 원장에 쓰지 않는다. 상호나 이용 안내에 들어간 단어만으로는 제외하지 않는다. */
internal object CancellationNotice {
    private val transaction = Regex(
        """(?:승인|결제|매출|출금|입금|이용|사용|송금|이체|거래|주문|구매|부분|일부|전액)(?:이|가|을|를)?\s*(?:취소|환불)(?=$|[^가-힣]|됨|되|됐|된|가\s|를\s|안내(?!사항))(?!(?:\s*안내사항))(?!\s*(?:방법|문의|규정|수수료|기한|가능|정책|약관))""" +
            """|(?:취소|환불)(?:금액|금|액|대금|완료|처리|확정|신청|접수|예정|요청|되었습니다|됐습니다|됐어요|되었어요|입금|승인)""" +
            """|(?:취소|환불)(?:이|가|을|를)?\s+(?:완료|처리|확정|입금|신청|접수|예정|거절|실패|보류|무효|대기|취소|요청|되었습니다|됐습니다|됐어요|되었어요)"""
    )
    private val label = Regex(
        """(?:^|[\s\[\]()【】:/|])(?:취소|환불)(?:\s*[:：(\[+-]?\s*\d[\d,]*\s*원|(?=\s*$|[\])】])|(?=\s*[\r\n]))""" +
            """|\d[\d,]*\s*원\s*(?:취소|환불)(?!\s*(?:방법|안내|정책|문의|기한|규정|가능|약관))(?:$|[\s.,!)])""", RegexOption.MULTILINE
    )
    private val cardTitle = Regex("""(?m)^[^\n]{0,48}카드[^\n]{0,24}?(?:\s|])취소(?!\s*(?:방법|안내|문의|가능|규정|수수료|기한|정책|약관))(?=\s|$)""")

    fun matches(body: String): Boolean {
        if ("취소" !in body && "환불" !in body) return false
        return transaction.containsMatchIn(body) || label.containsMatchIn(body) || cardTitle.containsMatchIn(body)
    }
}

package com.sanha.moneytalk.core.sms

/** 발신자 규칙과 학습 패턴에서 같은 의미로 쓰는 정규식. 거래처 보정은 각 매처가 담당한다. */
internal object SmsMatchPatterns {
    private val bankTag = Regex(
        """\[(KB|신한카드|신한|우리|하나|삼성카드|삼성|현대카드|현대|스마일카드|스마일|롯데카드|롯데|IBK|NH|농협|BC|카카오뱅크|토스뱅크|토스|SC|씨티|수협|대구|부산|광주|전북|경남|제주)\]"""
    )
    private val numberOnly = Regex("""^[\d,.:/\-\s]+$""")
    private val dateOrTime = Regex("""^(?:\d{1,2}[/.-]\d{1,2}(?:\s+\d{1,2}:\d{2})?|\d{1,2}:\d{2})$""")
    private val debitLine = Regex("""(?:^|\n)출금(?:\n|$)""")

    /** `[Web발신]` 등은 건너뛰고 처음 나타나는 금융사 태그만 반환한다. */
    fun extractBankTag(body: String): String? =
        bankTag.find(body)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

    /** 숫자와 구분 기호, 공백만 있는 거래처·카드명 후보를 판별한다. */
    fun isNumberOnly(value: String): Boolean = numberOnly.matches(value)

    fun isDateOrTime(value: String): Boolean = dateOrTime.matches(value)

    fun hasDebitLine(body: String): Boolean = debitLine.containsMatchIn(body)
}

package com.sanha.moneytalk.core.sms

/** 발신자별 양식에서 거래처로 지정된 한 칸만 검증한다. 다른 줄을 상호로 추측하지 않는다. */
internal object ReceiptMerchant {
    private val nonMerchant = Regex(
        """(?:거래시간|고객명|회원명|사용처|가맹점|메모|내용|계좌|승인|결제|사용|출금|입금|일시불|할부|매출접수)""" +
            """|(?:(?:결제|승인|출금|사용)\h*)?(?:취소|환불|거절|예정|요청|오류)(?:\h*완료)?""" +
            """|(?:잔액|잔고|가능액|지급가능액|남은금액|총?누적|한도|POINT)[\h:：+\-\d,]*(?:원|점\h*사용)?""",
        RegexOption.IGNORE_CASE
    )
    private val identifier = Regex("""\d{10,}|\d\*{2,}\d|01[016789][- ]\d{3,4}[- ]\d{4}|[{}]|https?://""", RegexOption.IGNORE_CASE)

    fun lacksName(value: String): Boolean =
        value.none(Char::isLetter) || identifier.containsMatchIn(value)

    fun isValid(value: String): Boolean =
        value.length in 1..30 && !lacksName(value) && !nonMerchant.matches(value) &&
            !value.contains("사용요청건") && !TransactionMessagePolicy.isIncomplete(value)
}

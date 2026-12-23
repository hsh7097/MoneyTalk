package com.sanha.moneytalk.core.sms

/** 지출에 합산하지 않는 개별 안내. amount는 종류에 따라 사용액, 시도액, 요청액 또는 예정액이다. */
data class SmsTransactionNotice(val kind: Kind, val storeName: String, val amount: Int) {
    enum class Kind { VOUCHER, SUBSIDY, CARD_PRESENTMENT, DECLINED, POINT_REQUEST, SCHEDULED_DEBIT }

    companion object {
        private const val WON = """(\d{1,3}(?:,\d{3})+|\d+)\h*원"""
        private const val MERCHANT = """([^\r\n]{1,30})"""
        private const val DATE_TIME = """\d{2}/\d{2}\h+\d{2}:\d{2}"""
        private const val NAME = """[가-힣A-Za-z*]{2,16}"""
        private val voucher = Regex(
            """\[[^\]\n]+상품권\h*안내]\n$WON\h*사용\n$DATE_TIME\n$MERCHANT\n""" +
                """※?\h*(?:신용카드\h*대금\h*미청구|체크카드\h*계좌\h*미출금)"""
        )
        private val subsidy = Regex(
            """\[NH농협카드]\h+[^\n]+지원금\h*사용안내\n사용금액\h*[:：]\h*$WON\n""" +
                """남은금액\h*[:：]\h*[\d,]+\h*원\n$MERCHANT"""
        )
        private val presentment = Regex(
            """●\h*우리카드\h*이용안내\n우리카드\([\d*]{4}\)매출접수\n\S+님\n$WON\n""" +
                """\(\d{1,2}월\d{1,2}일\h*기준\)\n$MERCHANT"""
        )

        private val declined = Regex(
            """하나[\d*]{4}\h+$NAME\h+$WON\h+$DATE_TIME\h+$MERCHANT\h+승인오류\h*[:：]\h*한도초과"""
        )
        private val pointRequest = Regex(
            """\[신한체크승인]\h+$NAME\([\d*]{4}\)\h+$DATE_TIME\h+\(금액\)\h*$WON\h+Point사용요청건\h+$MERCHANT"""
        )
        private val scheduledDebit = Regex(
            """${NAME}님\h+렌트료\h+$WON\(\d+회차/총\d+회\)[이가]\h+\d{1,2}월\d{1,2}일\h+출금됩니다\.\h+$MERCHANT"""
        )

        internal fun parse(input: SmsInput): SmsTransactionNotice? {
            val (kind, pattern) = when (SmsFilter.senderKey(input.address)) {
                "15881688" -> Kind.VOUCHER to voucher
                "15881600" -> Kind.SUBSIDY to subsidy
                "15889955" -> Kind.CARD_PRESENTMENT to presentment
                "18001111" -> Kind.DECLINED to declined
                "15447200" -> Kind.POINT_REQUEST to pointRequest
                "15448600" -> Kind.SCHEDULED_DEBIT to scheduledDebit
                else -> return null
            }
            val body = input.body.trim().removePrefix("[Web발신]").trimStart().replace("\r\n", "\n")
            val match = pattern.matchEntire(body) ?: return null
            val amount = match.groupValues[1].replace(",", "").toIntOrNull() ?: return null
            val store = match.groupValues[2].trim()
            if (amount <= 0 || !ReceiptMerchant.isValid(store)) return null
            return SmsTransactionNotice(kind, store, amount)
        }
    }
}

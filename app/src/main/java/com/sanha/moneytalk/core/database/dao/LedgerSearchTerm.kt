package com.sanha.moneytalk.core.database.dao

import com.sanha.moneytalk.core.sms.SmsFilter

/** LIKE 와일드카드는 문자 그대로 검색하고 금액은 전체가 금액 형식일 때만 비교한다. */
internal data class LedgerSearchTerm(val text: String, val amount: Int?, val senders: List<String>) {
    fun matchesIssuer(cardName: String, sender: String): Boolean {
        val normalized = cardName.lowercase().replace(" ", "")
        if (sender in senders) return true
        if (text in normalized) return true
        return when (text) {
            "국민카드" -> "국민체크" in normalized || "kb카드" in normalized || "kb체크" in normalized
            "국민은행" -> "kb은행" in normalized
            "카카오뱅크" -> "카뱅" in normalized || "kakaobank" in normalized
            else -> false
        }
    }

    companion object {
        private val won = Regex("""₩?(\d{1,3}(?:,\d{3})+|\d+)원?""")
        private val kbBank = SmsFilter.kbBankSenders.toList()
        private val kbCard = listOf("15881688")

        fun parse(raw: String): LedgerSearchTerm {
            val text = when (val normalized = raw.trim().lowercase().replace(" ", "")) {
                "refund" -> "환불"
                "betweenmyaccounts", "selftransfer", "내계좌" -> "내계좌이체"
                else -> normalized
            }
            val amount = won.matchEntire(text)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
            val senders = when (text) {
                "카카오뱅크", "카뱅", "kakaobank" -> listOf("15993333")
                "kbbank", "국민은행", "kb국민은행", "kb은행" -> kbBank
                "kbcard", "국민카드", "kb국민카드", "kb카드", "국민체크" -> kbCard
                "국민", "kb", "kb국민" -> kbBank + kbCard
                else -> emptyList()
            }
            // 수신함에서 국가코드를 붙였던 과거 내역도 원래 senderAddress로 조회한다.
            return LedgerSearchTerm(text, amount, senders.flatMap { listOf(it, "0$it", "82$it") })
        }
    }
}

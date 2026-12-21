package com.sanha.moneytalk.core.sms

/** 문자, 앱 알림, 과거 내역 확인이 같은 기준으로 처리 상태를 판정한다. */
object RefundSmsPolicy {
    enum class Status { NONE, PENDING, REJECTED, CONFIRMED }

    private val refund = Regex("""취소|환불""")
    private val rejected = Regex(
        """거절|실패|불가|반려|미승인|오류|철회|무효|(?:입금|환불|취소)(?:이|가|을|를)?\s*취소|되지\s*않"""
    )
    private val pending = Regex(
        """예정|접수|요청|신청|대기|보류|진행\s*중|처리\s*중|심사|미처리|미완료|예상|(?:취소|환불)\s*가능|취소\s*(?:방법|안내사항)|영업일\s*(?:이내|소요)"""
    )

    fun status(body: String): Status = when {
        !refund.containsMatchIn(body) -> Status.NONE
        rejected.containsMatchIn(body) -> Status.REJECTED
        pending.containsMatchIn(body) -> Status.PENDING
        else -> Status.CONFIRMED
    }
}

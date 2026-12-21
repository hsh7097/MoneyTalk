package com.sanha.moneytalk.core.refund

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.sms.SmsFilter
import com.sanha.moneytalk.core.util.CardNameNormalizer
import com.sanha.moneytalk.core.util.StoreNameNormalizer
import java.text.Normalizer

/** 환불 연결 전용. 검색용 부분 일치나 브랜드 그룹은 서로 다른 사용처를 합칠 수 있다. */
internal class RefundPurchaseMatcher(refund: IncomeEntity, enteredStore: String? = null) {
    private val detected = merchantKey(refund.refundMerchant)
    val manualStore = enteredStore?.trim()?.takeIf { detected == null && it.isNotEmpty() }
    private val store = detected ?: manualStore?.let(::merchantKey)
    private val payment = payment(refund.senderAddress, refund.originalSms.orEmpty(), "")

    /** 사용처가 없으면 사용자가 이름을 입력할 때까지 후보를 조회하지 않는다. */
    val requiresStore get() = detected == null
    val canSearch get() = store != null

    fun matchesStore(purchase: ExpenseEntity): Boolean = store != null && store == merchantKey(purchase.storeName)

    fun choice(purchase: ExpenseEntity, remaining: Int): RefundChoice? {
        if (!matchesStore(purchase)) return null
        val original = payment(purchase.senderAddress, purchase.originalSms, purchase.cardName)
        val issuerKnown = payment.issuer != null && original.issuer != null
        if (issuerKnown && payment.issuer != original.issuer) return null
        val a = payment.suffix
        val b = original.suffix
        if (a != null && b != null && !a.endsWith(b) && !b.endsWith(a)) return null
        return RefundChoice(purchase, remaining, issuerKnown, manualStore)
    }

    private data class Payment(val issuer: String?, val suffix: String?)

    companion object {
        private val corporation = Regex("""^(?:\(주\)|주식회사)|(?:\(주\)|주식회사)$""")
        private val unknown = setOf(
            "환불", "입금", "출금취소", "승인취소", "결제취소", "카드취소", "미분류", "미확인", "미상",
            "가맹점명", "알수없음", "알수없는가맹점", "unknown", "카카오뱅크", "국민은행", "kb국민은행", "국민카드", "kb국민카드"
        )
        private val header = Regex(
            """^(?:\s*\[Web발신])?\s*\[?((?:KB)?국민(?:카드|은행|체크)?|KB|카카오뱅크|""" +
                """(?:신한|삼성|현대|롯데|우리|하나|NH농협|농협|비씨|BC|토스)(?:카드|체크|은행|뱅크))(?=[\s\]\d(:]|$)""",
            RegexOption.IGNORE_CASE
        )
        // KB 출금취소의 마스킹 계좌, 날짜, 금액은 카드 끝자리가 아니다.
        private val labeledSuffix = Regex(
            """(?:카드(?:번호)?|체크|신용|CARD)[\h\]\[():：-]{0,8}(\d{3,4})(?![\d,*/:-]|\h*원)""",
            RegexOption.IGNORE_CASE
        )
        private val maskedCard = Regex("""(?<!\d)\d{4}[- ]?[*xX]{4}[- ]?[*xX]{4}[- ]?(\d{4})(?!\d)""")
        private val amount = Regex("""[-+]?[\d,]+원""")
        private val holderSuffix = Regex("""[가-힣]+[*●•]+[가-힣]*(?:님)?\h*\((\d{4})\)""")

        private fun merchantKey(value: String): String? {
            val name = StoreNameNormalizer.normalizeForComparison(Normalizer.normalize(value, Normalizer.Form.NFKC))
                .replace(corporation, "")
            if (name in unknown || name.none(Char::isLetter) || amount.matches(name) ||
                name.any { it == '*' || it == '●' || it == '•' }
            ) return null
            // 표기가 확인된 결제명만 통합한다. 쿠팡이츠, 지점명, 상품명 등은 지우지 않는다.
            return when (name) {
                "coupang", "쿠팡(쿠페이)", "쿠팡(쿠페이)(일시불)", "쿠팡(쿠페이)-쿠" -> "쿠팡"
                else -> name
            }
        }

        private fun payment(sender: String, body: String, cardName: String): Payment {
            val number = SmsFilter.bankSender(sender)
            val issuer = when {
                number == "15993333" -> "카카오뱅크"
                number in SmsFilter.kbBankSenders || number == "15881688" -> "KB국민"
                else -> CardNameNormalizer.knownIssuer(
                    cardName.ifBlank { header.find(body)?.groupValues?.get(1).orEmpty() }, body
                )
            }
            val suffix = labeledSuffix.find(body) ?: maskedCard.find(body)
                ?: labeledSuffix.find(cardName)
                ?: if ("카드" in body || "체크" in body) holderSuffix.find(body) else null
            return Payment(issuer, suffix?.groupValues?.get(1))
        }
    }
}

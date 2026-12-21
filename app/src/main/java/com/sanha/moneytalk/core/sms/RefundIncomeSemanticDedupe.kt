package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.entity.IncomeEntity
import kotlin.math.abs

/**
 * 결제 취소 알림과 실제 입금 알림이 같은 환불을 각각 저장하는 것을 방지한다.
 */
object RefundIncomeSemanticDedupe {

    const val DEFAULT_WINDOW_MS: Long = 3L * 24 * 60 * 60 * 1000
    private const val CROSS_CHANNEL_WINDOW_MS: Long = 60L * 1000

    private val noticeFormatting = Regex("""(?<=취소)\s*완료|(?<=환불)\s*완료|\s+""")
    private val numericLabel = Regex("""\d+(?:원|월|일|개월|시|분)""")
    private val bankReference = Regex("""\[KB\]|KB국민|국민은행|국민카드|국민체크""", RegexOption.IGNORE_CASE)
    private val accountCancellation = Regex(
        """(?m)^\h*출금\h*취소(?:\h*[:：]\h*|\s+)\+?[\d,]+\h*원?\h*\r?\n\h*잔액"""
    )
    private val checkCardCancellation = Regex("""KB국민체크|국민체크카드""")
    private val explicitTime = Regex("""\d{1,2}/\d{1,2}\s+\d{1,2}:\d{2}""")
    private val tokenSplitPattern = Regex("""[^\p{L}\p{N}]+""")
    private val ignoredTokenParts = listOf(
        "web발신", "입금", "출금", "결제", "취소", "승인", "환불",
        "잔액", "일시불", "할부", "카드", "카카오뱅크", "완료", "부분", "이용건", "처리", "은행", "체크", "국민", "신한",
        "우리", "삼성", "현대", "롯데", "하나", "농협", "비씨", "bc", "kb"
    )

    fun isPotentialDuplicate(
        candidate: IncomeEntity,
        existing: IncomeEntity,
        windowMs: Long = DEFAULT_WINDOW_MS
    ): Boolean {
        if (candidate.smsId != null && candidate.smsId == existing.smsId) return false
        if (candidate.id != 0L && candidate.id == existing.id) return false
        if (candidate.amount != existing.amount) return false
        if (abs(candidate.dateTime - existing.dateTime) > windowMs) return false

        val firstNotice = isRefundNotice(candidate)
        val secondNotice = isRefundNotice(existing)
        if (!firstNotice && !secondNotice) return false
        if (candidate.originalSms.isNullOrBlank() || existing.originalSms.isNullOrBlank()) return false

        val firstIssuer = issuer(candidate)
        val secondIssuer = issuer(existing)
        if (firstIssuer != null && secondIssuer != null && firstIssuer != secondIssuer) return false

        if (firstNotice && secondNotice) {
            if (isCheckCardPair(candidate, existing) || isCheckCardPair(existing, candidate)) return true
            if (!isCrossChannelRefundNotice(candidate, existing)) {
                // 잔액이 없는 분 단위 국민체크 취소 문자는 다른 두 환불도 본문이 같을 수 있다.
                if (candidate.originalSms == existing.originalSms && candidate.smsId != null && existing.smsId != null &&
                    SmsFilter.bankSender(candidate.senderAddress) != null && candidate.senderAddress == existing.senderAddress
                ) {
                    return candidate.dateTime == existing.dateTime &&
                        TransactionSemanticDedupe.hasSameSmsRedeliveryEvidence(candidate.originalSms, existing.originalSms) &&
                        TransactionSemanticDedupe.withinRedeliveryWindow(
                            candidate.senderAddress, candidate.originalSms, candidate.smsId, existing.smsId
                        )
                }
                // 같은 가맹점에서도 동액 부분취소가 반복될 수 있다. 표기 차이만 있는 재전송만 합친다.
                val sameTime = candidate.dateTime == existing.dateTime ||
                    (candidate.originalSms.contains("이용건") &&
                        abs(candidate.dateTime - existing.dateTime) <= CROSS_CHANNEL_WINDOW_MS)
                return sameTime &&
                    candidate.senderAddress == existing.senderAddress &&
                    candidate.originalSms.replace(noticeFormatting, "") ==
                    existing.originalSms.replace(noticeFormatting, "")
            }
            // KB 계좌의 출금취소 문자는 상호가 없다. 은행과 시각이 모두 일치할 때만 예외로 인정한다.
            if (firstIssuer == "KB" && secondIssuer == "KB" && candidate.dateTime == existing.dateTime &&
                (accountCancellation.containsMatchIn(candidate.originalSms) ||
                    accountCancellation.containsMatchIn(existing.originalSms))
            ) return true
        } else {
            val deposit = if (firstNotice) existing else candidate
            if (!deposit.originalSms.orEmpty().contains("입금") || deposit.type !in setOf("입금", "환불")) return false
        }
        val left = merchantTokens(candidate)
        val right = merchantTokens(existing)
        return left.isNotEmpty() && left == right
    }

    /** 국민은행 출금취소와 국민체크 승인취소가 각각 SMS로 도착할 수 있다. */
    private fun isCheckCardPair(bank: IncomeEntity, card: IncomeEntity): Boolean {
        if (SmsFilter.bankSender(bank.senderAddress) !in SmsFilter.kbBankSenders ||
            SmsFilter.bankSender(card.senderAddress) != "15881688" ||
            bank.dateTime != card.dateTime
        ) return false
        val account = bank.originalSms.orEmpty()
        val notice = card.originalSms.orEmpty()
        if (!accountCancellation.containsMatchIn(account) || !checkCardCancellation.containsMatchIn(notice)) return false
        val stamp = explicitTime.find(account)?.value ?: return false
        if (stamp != explicitTime.find(notice)?.value) return false
        if (bank.smsId != null && card.smsId != null) {
            // 이미 짝지은 출처를 다른 동액 환불의 증거로 재사용하지 않는다.
            val bankLinks = KbCheckCardPayments.linkedIds(bank.smsId)
            val cardLinks = KbCheckCardPayments.linkedIds(card.smsId)
            if (bankLinks.isNotEmpty() || cardLinks.isNotEmpty()) return card.smsId in bankLinks
        }
        val bankStore = merchantTokens(bank)
        return bankStore.isEmpty() || bankStore == merchantTokens(card)
    }

    private fun issuer(entity: IncomeEntity): String? {
        val body = entity.originalSms.orEmpty()
        val sender = SmsFilter.bankSender(entity.senderAddress)
        return when {
            body.contains("카카오뱅크") || sender == "15993333" -> "KAKAO"
            bankReference.containsMatchIn(body) || sender == "15881688" || sender in SmsFilter.kbBankSenders -> "KB"
            else -> null
        }
    }

    fun shouldPreferCandidate(
        candidate: IncomeEntity,
        duplicate: IncomeEntity
    ): Boolean {
        if (!candidate.smsId.isNullOrBlank() && duplicate.smsId.isNullOrBlank()) return true
        if (candidate.smsId.isNullOrBlank() && !duplicate.smsId.isNullOrBlank()) return false
        if (isCheckCardPair(duplicate, candidate)) return true
        if (!isAppNotification(candidate) && isAppNotification(duplicate) &&
            isCrossChannelRefundNotice(candidate, duplicate)
        ) {
            return true
        }
        return !isRefundNotice(candidate) && isRefundNotice(duplicate)
    }

    fun isRefundLike(entity: IncomeEntity): Boolean {
        return entity.type == "환불" || isRefundNotice(entity)
    }

    fun isRefundNotice(entity: IncomeEntity): Boolean {
        return RefundSmsPolicy.status(entity.originalSms.orEmpty()) == RefundSmsPolicy.Status.CONFIRMED
    }

    private fun isCrossChannelRefundNotice(
        candidate: IncomeEntity,
        existing: IncomeEntity
    ): Boolean {
        if (!isRefundNotice(candidate) || !isRefundNotice(existing)) return false
        if (abs(candidate.dateTime - existing.dateTime) > CROSS_CHANNEL_WINDOW_MS) return false
        return isAppNotification(candidate) != isAppNotification(existing)
    }

    private fun isAppNotification(entity: IncomeEntity): Boolean {
        return entity.senderAddress.startsWith("app:", ignoreCase = true)
    }

    private fun merchantTokens(entity: IncomeEntity): Set<String> {
        val value = entity.source.takeIf { it.isNotBlank() && it !in setOf("입금", "환불") }
            ?: entity.originalSms.orEmpty()
        return value.lowercase()
            .split(tokenSplitPattern)
            .filter { token ->
                token.length >= 2 && token.any { it.isLetter() } && !numericLabel.matches(token) &&
                    !token.endsWith("님") && ignoredTokenParts.none { token.contains(it) }
            }
            .map { if (it == "구글페이먼트코리아") "구글플레이" else it }
            .toSet()
    }

    /** 정본이 입금 문자로 바뀌어도 환불이 급여 등 일반 수입에 재합산되지 않도록 한다. */
    fun retainRefundType(income: IncomeEntity, evidence: IncomeEntity?): IncomeEntity {
        if (evidence == null || !isRefundLike(evidence)) return income
        return income.copy(
            type = "환불",
            description = if (income.source.isBlank()) "환불" else "${income.source}에서 환불",
            refundExpenseSmsId = income.refundExpenseSmsId ?: evidence.refundExpenseSmsId
        )
    }
}

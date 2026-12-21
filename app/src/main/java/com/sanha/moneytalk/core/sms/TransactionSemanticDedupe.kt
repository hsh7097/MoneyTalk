package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import kotlin.math.abs

/**
 * 동일 SMS 재전달과 SMS/앱 알림처럼 smsId가 달라지는 동일 거래를 비교한다.
 *
 * 카드 suffix는 본문에 노출되는 카드번호 끝자리 또는 마스킹 번호 조각이다.
 * 양쪽 본문에서 모두 추출되면 반드시 같아야 중복으로 본다.
 */
object TransactionSemanticDedupe {

    const val CROSS_SOURCE_WINDOW_MS: Long = 60 * 1000L
    private const val APP_ADDRESS_PREFIX = "app:"
    private val smsRedeliveryBalancePattern = Regex("""(?:잔액|잔고|누적)\s*[:：]?\s*[-+]?\d[\d,]*""")
    private val cardSuffixPatterns = listOf(
        Regex("""(?<!\d)(\d{3,4})[-\s]?\*{2,}[-\s]?(\d{2,4})(?!\d)"""),
        Regex("""(?<!\d)(\d{3,4})[-\s]?[xX]{2,}[-\s]?(\d{2,4})(?!\d)"""),
        Regex("""(?:카드|CARD|체크|신용|우리카드|국민카드|신한카드|삼성카드|현대카드|롯데카드|하나카드|농협카드|NH카드|BC카드|비씨카드)[\s\])(:：\-]{0,8}(\d{3,4})(?![\d,])""", RegexOption.IGNORE_CASE)
    )

    fun isAppGenerated(entity: ExpenseEntity): Boolean {
        return entity.senderAddress.startsWith(APP_ADDRESS_PREFIX)
    }

    /** 동일 SMS 재전달은 거래시각이 아닌 smsId의 수신시각 차이로 비교한다. */
    fun isSameSmsRedelivery(candidate: ExpenseEntity, existing: ExpenseEntity): Boolean {
        if (isAppGenerated(candidate) || isAppGenerated(existing)) return false
        if (candidate.senderAddress.isBlank() || candidate.senderAddress != existing.senderAddress) return false
        if (!hasSameSmsRedeliveryEvidence(candidate.originalSms, existing.originalSms)) return false
        if (candidate.amount != existing.amount || candidate.dateTime != existing.dateTime ||
            candidate.cardName != existing.cardName || candidate.storeName != existing.storeName ||
            candidate.transactionType != existing.transactionType ||
            candidate.transferDirection != existing.transferDirection
        ) return false

        return withinRedeliveryWindow(candidate.senderAddress, candidate.originalSms, candidate.smsId, existing.smsId)
    }

    /** 분 단위 승인시각과 상호만 같은 정상 반복 결제를 합치지 않는다. */
    fun hasSameSmsRedeliveryEvidence(candidateBody: String, existingBody: String): Boolean {
        return candidateBody.isNotBlank() && candidateBody == existingBody &&
            smsRedeliveryBalancePattern.containsMatchIn(candidateBody)
    }

    internal fun withinRedeliveryWindow(sender: String, body: String, first: String, second: String): Boolean {
        val firstTime = receivedAt(sender, body, first) ?: return false
        val secondTime = receivedAt(sender, body, second) ?: return false
        return abs(firstTime - secondTime) <= CROSS_SOURCE_WINDOW_MS
    }

    internal fun receivedAt(sender: String, body: String, key: String): Long? {
        val prefix = "${sender}_"
        val suffix = "_${body.hashCode()}"
        if (!key.startsWith(prefix) || !key.endsWith(suffix)) return null
        return key.removePrefix(prefix).removeSuffix(suffix).toLongOrNull()
    }

    fun isPotentialCrossSourceDuplicate(
        candidate: ExpenseEntity,
        existing: ExpenseEntity
    ): Boolean {
        if (candidate.smsId == existing.smsId) return false
        if (candidate.id != 0L && candidate.id == existing.id) return false
        if (isAppGenerated(candidate) == isAppGenerated(existing)) return false
        if (candidate.amount != existing.amount) return false

        val timeDiff = abs(candidate.dateTime - existing.dateTime)
        if (timeDiff > CROSS_SOURCE_WINDOW_MS) return false

        if (!hasSameCardSuffixWhenPresent(candidate, existing)) return false

        // 앱이 카드사 문구를 그대로 전달하면 앱 라벨이나 첫 줄을 상호로 오인할 수 있다.
        // 원문, 승인시각, 카드 식별 숫자와 문자 쪽 상호까지 확인되는 경우에 한한다.
        val sms = if (isAppGenerated(candidate)) existing else candidate
        if (candidate.originalSms == existing.originalSms &&
            sms.storeName.isNotBlank() && sms.originalSms.contains(sms.storeName) &&
            extractCardSuffix(sms.originalSms) != null && approvalTime.containsMatchIn(sms.originalSms)
        ) return true

        return hasSameMeaningfulCardName(candidate, existing) &&
            hasSameMeaningfulStoreName(candidate, existing)
    }

    fun findPotentialCrossSourceDuplicate(
        candidate: ExpenseEntity,
        existingExpenses: List<ExpenseEntity>
    ): ExpenseEntity? {
        return existingExpenses.firstOrNull { existing ->
            isPotentialCrossSourceDuplicate(candidate, existing)
        }
    }

    fun extractCardSuffix(body: String): String? {
        for (pattern in cardSuffixPatterns) {
            val match = pattern.find(body) ?: continue
            val suffix = match.groupValues
                .drop(1)
                .map { it.filter(Char::isDigit) }
                .lastOrNull { it.length in 3..4 }
                ?: continue
            return suffix
        }
        return null
    }

    private fun hasSameCardSuffixWhenPresent(
        candidate: ExpenseEntity,
        existing: ExpenseEntity
    ): Boolean {
        val candidateSuffix = extractCardSuffix(candidate.originalSms)
        val existingSuffix = extractCardSuffix(existing.originalSms)
        if (candidateSuffix == null || existingSuffix == null) return true
        return candidateSuffix == existingSuffix
    }

    private fun hasSameMeaningfulCardName(
        candidate: ExpenseEntity,
        existing: ExpenseEntity
    ): Boolean {
        val candidateCard = normalizeToken(candidate.cardName)
        val existingCard = normalizeToken(existing.cardName)
        return candidateCard.length >= 2 && candidateCard == existingCard
    }

    private fun hasSameMeaningfulStoreName(
        candidate: ExpenseEntity,
        existing: ExpenseEntity
    ): Boolean {
        val candidateStore = normalizeStoreToken(candidate)
        val existingStore = normalizeStoreToken(existing)
        return candidateStore.isNotBlank() && candidateStore == existingStore
    }

    private fun normalizeStoreToken(entity: ExpenseEntity): String {
        val parsedStoreName = if (
            isAppGenerated(entity) &&
            isLikelyAppLabelStore(entity.storeName)
        ) {
            AppNotificationTransactionParser.parseExpense(
                body = entity.originalSms,
                appLabel = entity.storeName,
                packageName = entity.senderAddress.removePrefix(APP_ADDRESS_PREFIX)
            )?.storeName
        } else {
            null
        }
        return normalizeToken(parsedStoreName?.takeIf { it.isNotBlank() } ?: entity.storeName)
    }

    private fun isLikelyAppLabelStore(storeName: String): Boolean {
        val normalized = normalizeToken(storeName)
        return appLabelStoreKeywords.any { normalized.contains(it) }
    }

    private fun normalizeToken(value: String): String {
        return value.lowercase()
            .replace(Regex("""[\s\p{Punct}]"""), "")
    }

    private val approvalTime = Regex("""\b\d{1,2}:\d{2}\b""")
    private val appLabelStoreKeywords = listOf(
        "카드",
        "은행",
        "뱅크"
    )
}

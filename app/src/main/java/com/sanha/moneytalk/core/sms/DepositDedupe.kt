package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.entity.IncomeEntity
import kotlin.math.abs

/** 문자와 금융 앱이 각각 알린 일반 입금만 대조한다. 환불·수동 입력·동일 채널은 별도 처리한다. */
internal object DepositDedupe {
    private val balance = Regex("""(?:잔액|잔고)\s*[:：]?\s*([+-]?\d[\d,]*)(?![\d.])""")
    private val account = Regex("""(?:통장|계좌)\h*\((\d{3,6})\)|(?<!\d)(\d{2,6}\*+\d{2,6})(?!\d)""")
    private val formatting = Regex("""\[Web발신]|\s+|(?<=\d),(?=\d)""", RegexOption.IGNORE_CASE)

    fun isDeposit(row: IncomeEntity): Boolean =
        row.type == "입금" && !row.smsId.isNullOrBlank() && row.senderAddress.isNotBlank() &&
            row.originalSms?.contains("입금") == true && !RefundIncomeSemanticDedupe.isRefundNotice(row)

    fun find(row: IncomeEntity, candidates: List<IncomeEntity>): IncomeEntity? {
        val id = row.smsId ?: return null
        if (!isDeposit(row)) return null
        val app = row.senderAddress.startsWith("app:")
        val paired = linkedOppositeSources(id)
        if (paired.isNotEmpty()) return candidates.firstOrNull { it.smsId in paired }
        return candidates.singleOrNull { other ->
            val otherId = other.smsId ?: return@singleOrNull false
            row.amount == other.amount && id != otherId && isDeposit(other) &&
                other.senderAddress.startsWith("app:") != app &&
                abs(row.dateTime - other.dateTime) <= TransactionSemanticDedupe.CROSS_SOURCE_WINDOW_MS &&
                linkedOppositeSources(otherId).isEmpty() && sameReceipt(row, other)
        }
    }

    fun linkedOppositeSources(id: String): Set<String> = DeletedSmsTracker.linkedSources(id)
        .filterTo(mutableSetOf()) { it.startsWith("app:") != id.startsWith("app:") }

    private fun sameReceipt(left: IncomeEntity, right: IncomeEntity): Boolean {
        val sms = if (left.senderAddress.startsWith("app:")) right else left
        val app = if (sms === left) right else left
        val first = sms.originalSms ?: return false
        val second = app.originalSms ?: return false
        // 본문에 표시된 거래시각은 분까지만 같을 수 있어 실제 두 수신 키의 시각도 대조한다.
        val smsTime = TransactionSemanticDedupe.receivedAt(sms.senderAddress, first, sms.smsId.orEmpty()) ?: return false
        val appTime = TransactionSemanticDedupe.receivedAt(app.senderAddress, second, app.smsId.orEmpty()) ?: return false
        if (abs(smsTime - appTime) > TransactionSemanticDedupe.CROSS_SOURCE_WINDOW_MS) return false
        val fromSms = SmsFilter.bankSender(sms.senderAddress)
        val bankMatches = when (app.senderAddress) {
            "app:com.kakaobank.channel" -> fromSms == "15993333"
            "app:com.kbstar.liivbank", "app:com.kbstar.reboot", "app:com.kbstar.kbbank" ->
                fromSms in SmsFilter.kbBankSenders
            else -> null
        }
        if (bankMatches == false) return false
        val firstBalance = balanceValue(first) ?: return false
        if (firstBalance != balanceValue(second)) return false
        if (first.replace(formatting, "") == second.replace(formatting, "")) return true

        // 서로 다른 양식이면 같은 은행, 계좌 단서, 입금처, 입금 후 잔액이 모두 필요하다.
        val accountHint = accountValue(first) ?: return false
        return bankMatches == true && accountHint == accountValue(second) &&
            sms.source == app.source && !SmsIncomeParser.isInvalidIncomeSource(sms.source)
    }

    private fun balanceValue(body: String): Long? =
        balance.findAll(body).singleOrNull()?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull()

    private fun accountValue(body: String): String? =
        account.findAll(body).singleOrNull()?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
}

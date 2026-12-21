package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.util.DateUtils

/** 국민체크 승인과 국민은행 체크카드출금을 한 건씩만 대응시킨다. */
internal object KbCheckCardPayments {
    private val stamp = Regex("""\d{2}/\d{2}\h+\d{2}:\d{2}""")
    private val withdrawal = Regex("""(?m)^\h*체크카드\h*출금\h*$""")
    private val card = Regex("""KB국민체크|국민체크카드""")
    private val spaces = Regex("""\s+""")

    private data class Proof(
        val bank: Boolean,
        val amount: Int,
        val merchant: String,
        val dateTime: Long,
        val printedTime: String
    ) {
        fun counterpart() = copy(bank = !bank)
    }

    private fun bankSide(sender: String): Boolean? = when (SmsFilter.bankSender(sender)) {
        in SmsFilter.kbBankSenders -> true
        "15881688" -> false
        else -> null
    }

    private fun proof(sender: String, body: String, amount: Int, store: String, time: Long): Proof? {
        val bank = bankSide(sender) ?: return null
        if (amount <= 0 || store.isBlank() || RefundSmsPolicy.status(body) != RefundSmsPolicy.Status.NONE) return null
        if (bank) {
            if (!body.contains("[KB]") || !withdrawal.containsMatchIn(body)) return null
        } else if (!card.containsMatchIn(body) || !(body.contains("승인") || body.contains("사용"))) return null
        val printedTime = stamp.find(body)?.value?.replace(spaces, " ") ?: return null
        val merchant = store.lowercase().replace(spaces, "")
        if (merchant !in body.lowercase().replace(spaces, "")) return null
        return Proof(bank, amount, merchant, time, printedTime)
    }

    private fun proof(row: ExpenseEntity): Proof? {
        if (row.transactionType != "EXPENSE") return null
        return proof(row.senderAddress, row.originalSms, row.amount, row.storeName, row.dateTime)
    }

    /** 기존 ID 연결 중 실제 은행 ↔ 카드 관계만 선택한다. 앱 알림이나 같은 출처 재수신은 별도다. */
    fun linkedIds(smsId: String): List<String> {
        val linked = DeletedSmsTracker.linkedSources(smsId)
        if (linked.isEmpty()) return emptyList()
        val bank = bankSide(smsId.substringBefore('_')) ?: return emptyList()
        return linked.filter { bankSide(it.substringBefore('_')) == !bank }
    }

    fun counterpart(row: ExpenseEntity, candidates: List<ExpenseEntity>): ExpenseEntity? {
        val other = proof(row)?.counterpart() ?: return null
        return candidates.firstOrNull { proof(it) == other && linkedIds(it.smsId).isEmpty() }
    }

    /** 저장 전 미리보기에서도 두 출처를 하나로 보여 주되, 같은 출처에서 반복한 건수는 보존한다. */
    fun reviewCandidates(
        parsed: List<SmsParseResult>,
        existing: Collection<ExpenseEntity>
    ): List<SmsParseResult> {
        if (parsed.isEmpty()) return parsed
        val available = mutableMapOf<Proof, Int>()
        for (row in existing) {
            val key = proof(row) ?: continue
            if (linkedIds(row.smsId).isEmpty()) available[key] = available.getOrDefault(key, 0) + 1
        }
        return parsed.filter { row ->
            val data = row.analysis
            val key = proof(
                row.input.address, row.input.body, data.amount, data.storeName, DateUtils.parseDateTime(data.dateTime)
            ) ?: return@filter true
            val other = key.counterpart()
            val count = available.getOrDefault(other, 0)
            if (count == 0) available[key] = available.getOrDefault(key, 0) + 1
            else available[other] = count - 1
            count == 0
        }
    }
}

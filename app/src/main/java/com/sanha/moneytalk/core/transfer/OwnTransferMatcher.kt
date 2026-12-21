package com.sanha.moneytalk.core.transfer

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.database.entity.TransferPairKey
import com.sanha.moneytalk.core.database.entity.isTransferDeposit
import com.sanha.moneytalk.core.sms.SmsFilter
import kotlin.math.abs

data class OwnTransferPair(
    val withdrawal: ExpenseEntity,
    val deposit: IncomeEntity,
    val gapMillis: Long,
    val ambiguous: Boolean = false,
    val withdrawalSmsTime: Long? = null,
    val depositSmsTime: Long? = null
) {
    val linked: Boolean get() = withdrawal.transferPeerSmsId != null
    val key get() = TransferPairKey(withdrawal.smsId, deposit.smsId.orEmpty())
}

data class TransferReview(
    val candidates: List<OwnTransferPair> = emptyList(),
    val linked: List<OwnTransferPair> = emptyList(),
    val dismissed: List<OwnTransferPair> = emptyList()
) {
    val isEmpty get() = candidates.isEmpty() && linked.isEmpty() && dismissed.isEmpty()
    val pendingCount get() = candidates.distinctBy { it.withdrawal.smsId }.size
}

/** 출금과 입금은 중복 문자가 아니다. 여기서는 제안만 만들고 원본은 변경하지 않는다. */
object OwnTransferMatcher {
    const val PRIORITY_MS = 2_000L
    const val WITH_EVIDENCE_MS = 30_000L
    // 본문 시각은 분 단위로 내림될 수 있다. 월 경계에서 반대쪽 행도 함께 조회한다.
    const val DATE_MARGIN_MS = 2 * 60_000L

    private val smsKey = Regex("""^([0-9+() -]+)_(\d{13})_(-?\d+)$""")
    private val blocked = Regex(
        """취소|환불|환급|카드|승인|결제|거절|실패|예정|예약|거래불가|출금요청|출금동의|""" +
            """자동이체|자동납부|급여|월급|상여|대출|이자지급|인증번호|캐시백|포인트|ATM|CD기"""
    )
    private val debit = Regex("""출금|이체|송금|보냈""")
    private val credit = Regex("""입금|송금받|받았|받으셨""")
    private val self = Regex("""내계좌|본인계좌|자기계좌|자행본인|내통장""")
    private val account = Regex("""(?<![\d*])\d{2,8}[*xX●]{1,8}\d{2,6}(?![\d*])""")
    // 카카오뱅크 입출금 알림은 예금주 이름 바로 뒤에 계좌 끝 네 자리가 올 수 있다.
    private val kakaoSuffix = Regex("""[가-힣][*○●]{1,2}[가-힣]\s*\((\d{4})\)""")
    private val maskedName = Regex("""(?<![가-힣])[가-힣][*○●]{1,2}[가-힣]""")
    private val incomeTypes = setOf("입금", "이체", "송금")

    private data class Notice(
        val time: Long,
        val bank: String,
        val accounts: Set<String>,
        val name: String?,
        val own: Boolean,
        val text: String
    )

    private fun notice(id: String?, sender: String, body: String?, outgoing: Boolean): Notice? {
        if (body.isNullOrBlank()) return null
        val match = smsKey.matchEntire(id ?: return null) ?: return null
        val time = match.groupValues[2].toLongOrNull() ?: return null
        val number = SmsFilter.normalizeAddress(match.groupValues[1])
        if (number.length !in 7..11 || SmsFilter.shouldSkipBySender(number, body)) return null
        val bank = SmsFilter.bankSender(number) ?: number
        if (sender.isNotBlank() && bank != (SmsFilter.bankSender(sender) ?: SmsFilter.normalizeAddress(sender))) {
            return null
        }
        val text = body.filterNot(Char::isWhitespace)
        if (bank == "15881688" || blocked.containsMatchIn(text)) return null
        if (!(if (outgoing) debit else credit).containsMatchIn(text)) return null
        val accounts = account.findAll(body.replace("-", "")).map { it.value }.toSet().ifEmpty {
            if (bank == "15993333") kakaoSuffix.findAll(body).map { it.groupValues[1] }.toSet()
            else emptySet()
        }
        return Notice(
            time, if (bank in SmsFilter.kbBankSenders) "KB" else bank, accounts,
            maskedName.find(body)?.value, self.containsMatchIn(text), text
        )
    }

    private fun plausible(out: Notice, incoming: Notice, gap: Long): Boolean {
        if (gap > WITH_EVIDENCE_MS) return false
        if (out.bank == incoming.bank) {
            // 같은 은행의 두 메시지에서는 계좌가 각각 하나씩, 같은 형식으로 구분되어야 한다.
            val from = out.accounts.singleOrNull() ?: return false
            val to = incoming.accounts.singleOrNull() ?: return false
            if (from.map(Char::isDigit) != to.map(Char::isDigit) ||
                from.filter(Char::isDigit) == to.filter(Char::isDigit)
            ) return false
        }
        if (gap <= PRIORITY_MS) return true

        // 지연 도착은 금액과 은행이 다르다는 사실만으로는 부족하다.
        if (out.own || incoming.own) return true
        if (out.name != null && out.name == incoming.name) return true
        if (out.accounts.any { it.length > 4 && it in incoming.accounts }) return true
        val toBank = when (incoming.bank) {
            "15993333" -> "카카오뱅크"
            "KB" -> "국민은행"
            else -> null
        }
        return toBank != null && ("이체" in out.text || "송금" in out.text) &&
            ("받는은행" + toBank in out.text || "받는은행:" + toBank in out.text)
    }

    fun review(
        expenses: List<ExpenseEntity>,
        incomes: List<IncomeEntity>,
        period: LongRange,
        dismissed: Set<TransferPairKey> = emptySet(),
        refundedKeys: Set<String> = emptySet()
    ): TransferReview {
        fun inPeriod(expense: ExpenseEntity, income: IncomeEntity) =
            expense.dateTime in period || income.dateTime in period
        val byKey = incomes.filter { it.transferPeerSmsId != null }.associateBy { it.smsId }
        val linked = expenses.mapNotNull { expense ->
            val row = byKey[expense.transferPeerSmsId ?: return@mapNotNull null] ?: return@mapNotNull null
            if (row.transferPeerSmsId != expense.smsId || !inPeriod(expense, row)) return@mapNotNull null
            OwnTransferPair(expense, row, 0L)
        }
        val deposits = incomes.mapNotNull { row ->
            if (row.type !in incomeTypes || row.refundExpenseSmsId != null ||
                row.transferPeerSmsId != null || row.amount <= 0
            ) return@mapNotNull null
            val parsed = notice(row.smsId, row.senderAddress, row.originalSms, false) ?: return@mapNotNull null
            row to parsed
        }.groupBy { it.first.amount }
        val proposed = mutableListOf<OwnTransferPair>()
        val ignored = mutableListOf<OwnTransferPair>()
        for (expense in expenses) {
            val matching = deposits[expense.amount] ?: continue
            if (expense.transferPeerSmsId != null || expense.isTransferDeposit() || expense.smsId in refundedKeys ||
                (expense.transactionType != "EXPENSE" && expense.transactionType != "TRANSFER")
            ) continue
            val out = notice(expense.smsId, expense.senderAddress, expense.originalSms, true) ?: continue
            for ((row, incoming) in matching) {
                if (!inPeriod(expense, row) || abs(row.dateTime - expense.dateTime) > DATE_MARGIN_MS ||
                    row.smsId == expense.smsId
                ) continue
                val gap = abs(out.time - incoming.time)
                if (!plausible(out, incoming, gap)) continue
                val pair = OwnTransferPair(
                    expense, row, gap, withdrawalSmsTime = out.time, depositSmsTime = incoming.time
                )
                if (pair.key in dismissed) ignored += pair else proposed += pair
            }
        }
        val outs = proposed.groupingBy { it.withdrawal.smsId }.eachCount()
        val ins = proposed.groupingBy { it.deposit.smsId }.eachCount()
        val ordered = proposed.map {
            it.copy(ambiguous = outs.getValue(it.withdrawal.smsId) > 1 || ins.getValue(it.deposit.smsId) > 1)
        }.sortedWith(compareBy<OwnTransferPair> { it.gapMillis > PRIORITY_MS }
            .thenByDescending { it.withdrawal.dateTime }.thenBy { it.gapMillis })
        return TransferReview(ordered, linked, ignored)
    }
}

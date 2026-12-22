package com.sanha.moneytalk.feature.splitbill.model

import java.io.Serializable
import java.text.NumberFormat
import java.util.Locale

/** 정산 화면에는 원장 대신 공유 가능한 세 필드의 스냅샷만 전달한다. */
data class SplitBillExpense(val id: Long, val merchant: String, val amount: Long) : Serializable

data class SplitBillMember(val id: Int, val name: String = defaultSplitBillName(id)) : Serializable

/** null은 공통 멤버 전체이며, 별명을 바꿔도 거래별 참여자 ID는 유지된다. */
data class SplitBillLine(
    val expense: SplitBillExpense,
    val participantIds: Set<Int>? = null
) : Serializable

fun defaultSplitBillName(id: Int): String = if (id == 0) "나" else "친구 $id"

fun formatSplitWon(amount: Long): String = NumberFormat.getIntegerInstance(Locale.KOREA).format(amount) + "원"

internal data class SplitBillCharge(val expense: SplitBillExpense, val participantCount: Int)

class SplitBillResult internal constructor(
    val total: Long,
    val shares: Map<Int, Long>,
    private val members: List<SplitBillMember>,
    private val charges: List<SplitBillCharge>
) {
    val selfShare: Long get() = shares.getValue(0)
    val receivable: Long get() = total - selfShare

    fun shareText(): String = buildString {
        appendLine("💰 오늘 정산")
        charges.forEach { (expense, participantCount) ->
            appendLine("${expense.merchant} ${formatSplitWon(expense.amount)} (${participantCount}명)")
        }
        appendLine()
        appendLine("총 결제 ${formatSplitWon(total)} / 내 몫 ${formatSplitWon(selfShare)}")
        appendLine()
        appendLine("보내줄 금액")
        for (member in members) {
            val amount = shares.getValue(member.id)
            if (member.id != 0 && amount > 0) {
                val name = member.name.lineSequence().joinToString(" ").trim().ifBlank { defaultSplitBillName(member.id) }
                appendLine("$name ${formatSplitWon(amount)}")
            }
        }
        if (receivable == 0L) appendLine("없음")
        append("총 받을 금액 ${formatSplitWon(receivable)}")
    }
}

/** 중복 원거래는 첫 항목만 사용한다. 공유할 수 없는 선택/금액은 null. */
fun calculateSplitBill(members: List<SplitBillMember>, lines: List<SplitBillLine>): SplitBillResult? {
    val shares = members.associateTo(linkedMapOf()) { it.id to 0L }
    if (lines.isEmpty() || 0 !in shares || shares.size != members.size || members.any { it.id < 0 }) return null

    val charges = mutableListOf<SplitBillCharge>()
    var total = 0L
    for ((expense, selectedIds) in lines.distinctBy { it.expense.id }) {
        if (expense.id <= 0 || expense.amount <= 0 || expense.amount > Long.MAX_VALUE - total) return null
        val participants = if (selectedIds == null) members else members.filter { it.id in selectedIds }
        if (participants.isEmpty() || (selectedIds != null && participants.size != selectedIds.size)) return null

        val portion = expense.amount / participants.size
        val remainder = expense.amount % participants.size
        participants.forEachIndexed { index, member ->
            val share = portion + if (index < remainder) 1L else 0L
            shares[member.id] = shares.getValue(member.id) + share
        }
        charges.add(SplitBillCharge(expense, participants.size))
        total += expense.amount
    }
    return SplitBillResult(total, shares, members.toList(), charges)
}

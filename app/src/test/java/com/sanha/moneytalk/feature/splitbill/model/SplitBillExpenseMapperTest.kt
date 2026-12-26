package com.sanha.moneytalk.feature.splitbill.model

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitBillExpenseMapperTest {
    private val expense = ExpenseEntity(
        id = 7, amount = 4_000, storeName = "가상 카페 2호점", category = "카페", cardName = "합성 카드 4321",
        dateTime = 1, originalSms = "가상 문자 잔액 12,345원", smsId = "synthetic-private-id",
        senderAddress = "01000000000", memo = "계좌 000-1111-2222"
    )

    @Test fun partiallyRefundedPurchaseUsesItsRemainingValueAndOnlyTheMerchantInSharedText() {
        val snapshot = expense.toSplitBillExpense(returnedAmount = 500)!!
        assertEquals(SplitBillExpense(7, "가상 카페 2호점", 3_500, 4_000), snapshot)
        assertEquals(4_000, expense.amount)
        val result = calculateSplitBill(listOf(SplitBillMember(0), SplitBillMember(1)), listOf(SplitBillLine(snapshot)))!!
        for (privateField in listOf(expense.cardName, expense.originalSms, expense.memo!!, expense.smsId, expense.senderAddress)) {
            assertFalse(result.shareText().contains(privateField))
        }
    }

    @Test fun twoPurchasesAtOneMerchantKeepTheirOwnAttendeesWhenSortedAndRenamed() {
        val first = expense.copy(id = 21, amount = 80_000, storeName = "가상 식당", smsId = "synthetic-a")
        val second = first.copy(id = 22, amount = 20_000, dateTime = first.dateTime + 1,
            smsId = "synthetic-b", originalSms = "두 번째 합성 원문", memo = "두 번째 비공개 메모")
        val members = listOf(SplitBillMember(0), SplitBillMember(1, "A"), SplitBillMember(2, "B"), SplitBillMember(3, "C"))
        val renamed = members.map { if (it.id == 1) it.copy(name = "지우") else it }
        val expected = listOf(0 to 26_667L, 1 to 26_667L, 2 to 26_666L, 3 to 20_000L)
        val lines = listOf(
            SplitBillLine(first.toSplitBillExpense(0)!!),
            SplitBillLine(second.toSplitBillExpense(0)!!, linkedSetOf(2, 1, 0))
        )
        for (order in listOf(lines, lines.reversed())) {
            for (group in listOf(members, renamed)) {
                val result = calculateSplitBill(group, order)!!
                val message = result.shareText()
                assertTrue(message.contains("가상 식당 80,000원 (4명)"))
                assertTrue(message.contains("가상 식당 20,000원 (3명)"))
                assertTrue(message.contains("${group[1].name} 26,667원\nB 26,666원\nC 20,000원"))
                for (row in listOf(first, second)) {
                    assertFalse(message.contains(row.originalSms))
                    assertFalse(message.contains(row.memo!!))
                    assertFalse(message.contains(row.smsId))
                }
                assertEquals(expected, result.shares.toList())
                assertEquals(100_000L, result.total)
                assertEquals(result.total, result.shares.values.sum())
                assertEquals(26_667L, result.selfShare)
                assertEquals(73_333L, result.receivable)
                assertEquals(result.total - result.selfShare, result.receivable)
            }
        }
    }

    @Test fun zeroCancellationIncomeAndTransfersIncludingLegacyCategoriesAreIneligible() {
        for (ineligible in listOf(
            expense.copy(amount = 0), expense.copy(amount = -3), expense.copy(transactionType = "CANCEL"),
            expense.copy(transactionType = "INCOME"), expense.copy(transactionType = "TRANSFER"),
            expense.copy(category = "계좌이체"), expense.copy(category = "카드대금"), expense.copy(category = "환불"),
            expense.copy(transferDirection = "WITHDRAWAL"), expense.copy(transferPeerSmsId = "synthetic-pair")
        )) assertNull(ineligible.toSplitBillExpense(0))
        assertNull(expense.toSplitBillExpense(4_000))
        assertNull(expense.toSplitBillExpense(4_001))
    }

    @Test fun malformedMerchantWithFinancialInformationBecomesAGenericLabel() {
        for (raw in listOf(
            "카드 0000-1111-2222-3333", "000-111-222222", "잔액 10원", "결제\n가상 원문",
            "은행 12**", "계좌번호", "승인번호 12", "카드번호 000", " "
        )) assertEquals("결제 내역", expense.copy(storeName = raw).toSplitBillExpense(0)!!.merchant)
    }
}

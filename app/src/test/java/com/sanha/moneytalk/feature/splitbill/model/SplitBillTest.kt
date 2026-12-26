package com.sanha.moneytalk.feature.splitbill.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SplitBillTest {
    private val four = listOf(
        SplitBillMember(0), SplitBillMember(1, "A"), SplitBillMember(2, "B"), SplitBillMember(3, "C")
    )
    private val dinner = SplitBillLine(SplitBillExpense(1, "1차 식사", 80_000))
    private val cafe = SplitBillLine(SplitBillExpense(2, "2차 카페", 60_000), setOf(0, 1, 2))

    @Test fun spendingIncludesTheUnsplitPartAndUsesEachPaymentsOwnParticipants() {
        val members = four.take(3)
        val first = SplitBillLine(SplitBillExpense(1, "식사", 50_000), amountOverride = 30_000)
        val partial = requireNotNull(calculateSplitBill(members, listOf(first)))
        assertEquals(10_000L, partial.selfShare)
        assertEquals(30_000L, partial.spendingAfterSplit)
        assertEquals(20_000L, partial.receivable)

        val twoPayments = listOf(
            SplitBillLine(SplitBillExpense(2, "점심", 12_000)),
            SplitBillLine(SplitBillExpense(3, "저녁", 18_000), setOf(0, 2))
        )
        val multiple = requireNotNull(calculateSplitBill(members, twoPayments))
        assertEquals(13_000L, multiple.spendingAfterSplit)
        assertEquals(17_000L, multiple.receivable)
        assertTrue(multiple.canApply)
    }

    @Test fun dinnerAndCafeProduceTheChatPreviewAndOmitThePayerFromRequests() {
        val result = calculateSplitBill(four, listOf(dinner, cafe))!!
        assertEquals(mapOf(0 to 40_000L, 1 to 40_000L, 2 to 40_000L, 3 to 20_000L), result.shares)
        assertEquals(140_000L, result.total)
        assertEquals(40_000L, result.selfShare)
        assertEquals(100_000L, result.receivable)
        assertEquals(
            """
            💰 오늘 정산
            1차 식사 80,000원 (4명)
            2차 카페 60,000원 (3명)

            총 결제 140,000원
            A 40,000원
            B 40,000원
            C 20,000원
            """.trimIndent(), result.shareText()
        )
    }

    @Test fun equalAmountsAreSharedOnceAndPrivateTotalsStayInTheLedger() {
        val payment = SplitBillLine(SplitBillExpense(1, "예시 식당", 20_000))
        val split = calculateSplitBill(List(2) { SplitBillMember(it) }, listOf(payment))!!
        assertEquals("💰 오늘 정산\n예시 식당 20,000원 (2명)\n\n각 10,000원", split.shareText())
        assertEquals(10_000L, split.spendingAfterSplit)
        assertTrue(split.canApply)
        val partial = calculateSplitBill(four.take(2), listOf(payment.copy(amountOverride = 12_000)))!!
        assertEquals(14_000L, partial.spendingAfterSplit)
        val above = calculateSplitBill(four.take(2), listOf(payment.copy(amountOverride = 25_000)))!!
        assertFalse(above.canApply)
    }

    @Test fun partialAmountLabelsTheSplitAndKeepsTheOriginalPayment() {
        val partial = dinner.copy(amountOverride = 20_000)
        val split = calculateSplitBill(four.take(2), listOf(partial))!!
        assertTrue(split.hasAdjustedAmounts)
        assertTrue("1차 식사 20,000원 (2명)" in split.shareText())
        assertTrue("정산 대상 합계 20,000원 / 정산 내 몫 10,000원" in split.shareText())
        assertEquals(10_000L, split.receivable)
        assertEquals(80_000L, partial.expense.amount)

        val restored = partial.copy(amountOverride = dinner.expense.amount)
        val full = calculateSplitBill(four.take(2), listOf(restored))!!
        assertFalse(full.hasAdjustedAmounts)
        assertTrue(full.shareText().endsWith("각 40,000원"))
    }

    @Test fun amountEditsAreDetectedPerCountedPaymentEvenWhenTheTotalStaysTheSame() {
        val edited = listOf(dinner.copy(amountOverride = 70_000), cafe.copy(amountOverride = 70_000))
        val adjusted = calculateSplitBill(four, edited)!!
        assertEquals(140_000L, adjusted.total)
        assertTrue(adjusted.hasAdjustedAmounts)
        assertTrue("정산 대상 합계 140,000원 / 정산 내 몫 40,834원" in adjusted.shareText())

        // Changes to participants or to an ignored duplicate do not change the amount basis.
        val full = calculateSplitBill(four, listOf(dinner.copy(participantIds = setOf(0, 1)), cafe, edited[0]))!!
        assertFalse(full.hasAdjustedAmounts)
        assertTrue("총 결제 140,000원" in full.shareText())
        assertEquals(60_000L, full.spendingAfterSplit)
    }

    @Test fun remainderUsesMemberOrderEvenIfParticipantsWereCheckedInReverseOrder() {
        val three = four.take(3)
        val edit = dinner.copy(expense = dinner.expense.copy(amount = 10_000), participantIds = linkedSetOf(2, 1, 0))
        val result = calculateSplitBill(three, listOf(edit))!!
        assertEquals(mapOf(0 to 3334L, 1 to 3333L, 2 to 3333L), result.shares)
        val won = edit.copy(expense = edit.expense.copy(amount = 1), participantIds = setOf(2, 1))
        val pennyResult = calculateSplitBill(three, listOf(won))!!
        assertEquals(mapOf(0 to 0L, 1 to 1L, 2 to 0L), pennyResult.shares)
        assertFalse(pennyResult.shareText().contains("B 0원"))
    }

    @Test fun duplicateExpenseIdsCountOnceInBothSettlementAndMessage() {
        val result = calculateSplitBill(four, listOf(dinner, cafe, dinner.copy(participantIds = setOf(1))))!!
        assertEquals(140_000L, result.total)
        assertEquals(1, result.shareText().lines().count { it.startsWith("1차 식사") })
        assertEquals(40_000L, result.selfShare)
    }

    @Test fun onlyOneParticipantOrAnAbsentPayerUseTheSameArithmetic() {
        val selfOnly = calculateSplitBill(four, listOf(dinner.copy(participantIds = setOf(0))))!!
        assertEquals(80_000L, selfOnly.selfShare)
        assertEquals(0L, selfOnly.receivable)
        val guestOnly = calculateSplitBill(four, listOf(dinner.copy(participantIds = setOf(3))))!!
        assertEquals(0L, guestOnly.selfShare)
        assertEquals(80_000L, guestOnly.receivable)
        assertEquals(80_000L, guestOnly.shares[3])
    }

    @Test fun invalidSelectionMemberIdsOrNonpositiveAmountsCannotBeShared() {
        assertNull(calculateSplitBill(four, emptyList()))
        assertNull(calculateSplitBill(emptyList(), listOf(dinner)))
        assertNull(calculateSplitBill(four.drop(1), listOf(dinner)))
        assertNull(calculateSplitBill(four + four[0], listOf(dinner)))
        assertNull(calculateSplitBill(four, listOf(cafe.copy(participantIds = emptySet()))))
        assertNull(calculateSplitBill(four, listOf(cafe.copy(participantIds = setOf(1, 17)))))
        for (amount in listOf(0L, -1L)) {
            assertNull(calculateSplitBill(four, listOf(dinner.copy(expense = dinner.expense.copy(amount = amount)))))
        }
    }

    @Test fun editingAmountNameAndParticipantsRecalculatesWithoutMutatingThePurchase() {
        val names = four.map { if (it.id == 2) it.copy(name = "민지") else it }
        val edit = cafe.copy(amountOverride = 12_001, participantIds = setOf(2, 3))
        val newResult = calculateSplitBill(names, listOf(edit))!!
        assertEquals(6_001L, newResult.shares[2])
        assertTrue(newResult.shareText().contains("민지 6,001원"))
        assertEquals(60_000L, cafe.expense.amount)
        assertEquals(setOf(0, 1, 2), cafe.participantIds)
        assertEquals("친구 2", SplitBillMember(2).name)
    }

    @Test fun largeTotalsStayExactAndOverflowCannotProduceASharedAmount() {
        val largest = dinner.copy(expense = dinner.expense.copy(amount = Long.MAX_VALUE))
        val result = calculateSplitBill(four, listOf(largest))!!
        assertEquals(Long.MAX_VALUE, result.shares.values.sum())
        assertEquals(Long.MAX_VALUE - result.selfShare, result.receivable)
        assertNull(calculateSplitBill(four, listOf(largest, cafe)))
    }

    @Test fun generatedAmountsAndParticipantSubsetsConserveEveryWon() {
        val random = Random(142)
        repeat(300) {
            val members = List(random.nextInt(2, 15)) { SplitBillMember(it) }
            val lines = List(random.nextInt(1, 12)) { i ->
                val ids = members.shuffled(random).take(random.nextInt(1, members.size + 1)).map { it.id }.toSet()
                SplitBillLine(SplitBillExpense(i + 1L, "가상 결제", random.nextLong(1, 5_000_000_000)), ids)
            }
            val result = calculateSplitBill(members, lines)!!
            assertEquals(lines.sumOf { it.expense.amount }, result.shares.values.sum())
            assertEquals(result.total - result.selfShare, result.shares.filterKeys { it != 0 }.values.sum())
        }
    }
}

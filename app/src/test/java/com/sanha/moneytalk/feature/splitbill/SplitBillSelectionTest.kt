package com.sanha.moneytalk.feature.splitbill

import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.feature.splitbill.model.SplitBillExpense
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitBillSelectionTest {
    private val first = SplitBillExpense(1, "합성 식당", 80_000)
    private val second = SplitBillExpense(2, "합성 카페", 60_000)
    private val selection = SplitBillSelection().apply { toggle(first); toggle(second); edit() }

    @Test fun reorderingKeepsTheDraftButPartialRefundOrIneligibleRowRequiresReview() {
        val a = row(first)
        val b = row(second)
        selection.refresh(sequenceOf(b, a), emptyMap())
        assertTrue(selection.isEditing)
        assertEquals(listOf(1L, 2L), selection.expenses.keys.toList())
        selection.refresh(sequenceOf(b.copy(transactionType = "TRANSFER"), a), mapOf(a.smsId to 20_000))
        assertFalse(selection.isEditing)
        assertEquals(R.string.split_selection_changed, selection.reviewNotice)
        assertEquals(mapOf(1L to first.copy(amount = 60_000)), selection.expenses)
        assertFalse(selection.applyShareCheck(mapOf(1L to first)))
        selection.edit()
        assertNull(selection.reviewNotice)
        assertTrue(selection.applyShareCheck(mapOf(1L to first.copy(amount = 60_000))))
    }

    @Test fun loadingPreservesIdsAndAnAuthoritativeEmptyListRemovesThem() {
        selection.pageLoading()
        selection.edit()
        assertFalse(selection.isEditing)
        assertEquals(listOf(1L, 2L), selection.expenses.keys.toList())
        assertFalse(selection.applyShareCheck(selection.expenses))
        selection.refresh(emptySequence(), emptyMap())
        assertFalse(selection.isLoading)
        assertTrue(selection.expenses.isEmpty())
        selection.edit()
        assertFalse(selection.isEditing)
    }

    @Test fun failedOrChangedFinalReadClosesEditorButDoesNotChangeAnySourceRecord() {
        assertFalse(selection.applyShareCheck(null))
        assertEquals(R.string.split_selection_recheck, selection.reviewNotice)
        assertFalse(selection.isEditing)
        selection.edit()
        assertFalse(selection.applyShareCheck(mapOf(1L to first.copy(merchant = "다른 합성 식당"))))
        assertEquals(mapOf(1L to first.copy(merchant = "다른 합성 식당")), selection.expenses)
        assertFalse(selection.isEditing)
        assertEquals(80_000L, first.amount)
        assertEquals("합성 식당", first.merchant)
    }

    private fun row(expense: SplitBillExpense) = ExpenseEntity(
        id = expense.id, amount = expense.amount.toInt(), storeName = expense.merchant,
        category = "식비", cardName = "합성 카드", dateTime = expense.id,
        originalSms = "", smsId = "split-test-${expense.id}"
    )
}

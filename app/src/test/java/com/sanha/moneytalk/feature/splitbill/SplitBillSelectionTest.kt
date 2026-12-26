package com.sanha.moneytalk.feature.splitbill

import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.feature.splitbill.model.SplitBillExpense
import com.sanha.moneytalk.feature.splitbill.ui.SelectedListRow
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillSelection
import com.sanha.moneytalk.feature.splitbill.ui.selectionRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitBillSelectionTest {
    private val first = SplitBillExpense(1, "합성 식당", 80_000)
    private val second = SplitBillExpense(2, "합성 카페", 60_000)
    private val selection = SplitBillSelection().apply { toggle(row(first).selectionRow()); toggle(row(second).selectionRow()); edit() }

    @Test fun reorderingKeepsTheDraftButAmountChangeOrIneligibleRowRequiresReview() {
        val a = row(first)
        val b = row(second)
        refresh(b.selectionRow(), a.selectionRow())
        assertTrue(selection.isEditing)
        assertEquals(listOf(1L, 2L), selection.expenses.keys.toList())
        refresh(b.copy(transactionType = "TRANSFER").selectionRow(), a.copy(amount = 60_000).selectionRow())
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
        selection.refresh(emptyMap())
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
        assertTrue(selection.expenses.isEmpty())
        assertFalse(selection.isEditing)
        assertEquals(80_000L, first.amount)
        assertEquals("합성 식당", first.merchant)
    }

    @Test fun confirmationIsBoundToDisplayedRowsAndNotToTheirOrder() {
        selection.returnToList()
        val confirmed = selection.rows
        refresh(row(second).selectionRow(), row(first).selectionRow())
        assertTrue(selection.beginBulk(confirmed, selection.rows))
        selection.toggle(row(first).selectionRow())
        assertEquals(2, selection.rows.size)
        selection.finishBulk(R.string.quick_transaction_save_failed)
        val changed = row(first).copy(isFixed = true).selectionRow()
        assertFalse(selection.beginBulk(confirmed, mapOf(changed.source.target to changed)))
        assertEquals(1, selection.rows.size)
        assertFalse(selection.isSaving)
        assertFalse(selection.beginBulk(confirmed, selection.rows))
        assertFalse(selection.beginBulk(selection.rows, null))
        assertTrue(selection.isLoading)
    }

    @Test fun selectAllIsASnapshotOfThePageAndClearingKeepsSelectionModeOpen() {
        selection.returnToList()
        selection.clearChecked()
        assertTrue(selection.isActive)
        assertTrue(selection.rows.isEmpty())
        val payment = row(first).selectionRow()
        val income = IncomeEntity(
            id = first.id, amount = 100, type = "급여", description = "합성 수입",
            isRecurring = false, dateTime = 100
        ).selectionRow()
        val visible = listOf(payment, income).associateBy { it.source.target }
        selection.selectAllVisible(visible)
        assertEquals(2, selection.rows.size)
        assertFalse(selection.canSplit)
        refresh(income, payment, row(second).selectionRow())
        assertEquals(visible, selection.rows)
        selection.clearChecked()
        assertTrue(selection.isActive)
        assertFalse(selection.canSplit)
        selection.pageLoading()
        selection.selectAllVisible(visible)
        assertTrue(selection.rows.isEmpty())
    }

    private fun refresh(vararg rows: SelectedListRow) {
        selection.refresh(rows.associateBy { it.source.target })
    }

    private fun row(expense: SplitBillExpense) = ExpenseEntity(
        id = expense.id, amount = expense.amount.toInt(), storeName = expense.merchant,
        category = "식비", cardName = "합성 카드", dateTime = expense.id,
        originalSms = "", smsId = "split-test-${expense.id}", createdAt = expense.id
    )
}

package com.sanha.moneytalk.feature.splitbill.data

import androidx.room.withTransaction
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.ExpenseSplit
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.splitbill.model.SplitBillResult
import com.sanha.moneytalk.feature.splitbill.model.toSplitBillExpense
import com.sanha.moneytalk.feature.transactionactions.data.BulkSelection
import com.sanha.moneytalk.feature.transactionactions.model.SelectedTransaction

/** 확인한 원금·환불·기존 정산을 다시 대조한 뒤 한 번에 반영한다. 입금 행을 생성하지 않는다. */
internal class SplitBillLedger(
    private val database: AppDatabase,
    private val incomes: IncomeRepository,
    private val refresh: DataRefreshEvent
) {
    suspend fun apply(expected: List<ExpenseEntity>, result: SplitBillResult): Boolean {
        if (!result.canApply || expected.isEmpty()) return false
        val charges = result.charges.associateBy { it.line.expense.id }
        if (charges.size != expected.size || charges.keys != expected.map { it.id }.toSet()) return false
        val selected = expected.map { row ->
            val source = charges.getValue(row.id).line.expense
            if (source.amount !in 1L..row.amount.toLong()) return false
            val returned = row.amount - source.amount.toInt()
            if (row.toSplitBillExpense(returned) != source) return false
            SelectedTransaction.Expense(row, returned)
        }
        val saved = database.withTransaction {
            if (!BulkSelection(selected).matchesVisibleRows(database, incomes)) return@withTransaction false
            for (row in expected) {
                val charge = charges.getValue(row.id)
                val split = ExpenseSplit(
                    charge.line.amountToSplit.toInt(), charge.selfShare.toInt(), charge.participantCount
                ).takeIf { it.deduction > 0 }
                // Always replace the previous split on the full purchase. Replaying cannot divide it twice.
                if (row.split != split) database.expenseDao().updateRow(row.copy(split = split))
            }
            true
        }
        if (saved) refresh.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
        return saved
    }

    suspend fun undo(expected: ExpenseEntity): Boolean {
        val saved = database.withTransaction {
            val dao = database.expenseDao()
            if (expected.split == null || dao.getExpenseById(expected.id) != expected) return@withTransaction false
            dao.updateRow(expected.copy(split = null))
            true
        }
        if (saved) refresh.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
        return saved
    }
}

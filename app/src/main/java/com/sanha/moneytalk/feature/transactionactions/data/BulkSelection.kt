package com.sanha.moneytalk.feature.transactionactions.data

import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.transactionactions.model.SelectedTransaction

/** Called under the same Room writer transaction as the subsequent mutations. */
internal class BulkSelection(rows: Collection<SelectedTransaction>) {
    private val reviewedExpenses = rows.filterIsInstance<SelectedTransaction.Expense>()
    val expenses: List<ExpenseEntity> = reviewedExpenses.map { it.row }
    val incomes: List<IncomeEntity> = rows.filterIsInstance<SelectedTransaction.Income>().map { it.row }

    val smsIds get() = expenses.map { it.smsId } + incomes.mapNotNull { it.smsId }

    suspend fun matchesVisibleRows(database: AppDatabase, incomeRepository: IncomeRepository): Boolean {
        val visible = VisibleTransactions(
            database.smsExclusionKeywordDao().getAllKeywords().toSet(),
            database.ownedCardDao().getExcludedCardNames().toSet()
        )
        val currentExpenses = expenses.map { it.id }.chunked(500).flatMap { database.expenseDao().getExpensesByIds(it) }
        if (visible.expenses(currentExpenses).toSet() != expenses.toSet()) return false
        val currentIncomes = incomes.map { it.id }.chunked(500).flatMap { database.incomeDao().getIncomesByIds(it) }
        if (visible.incomes(currentIncomes).toSet() != incomes.toSet()) return false
        val returned = incomeRepository.returnedByPurchase(expenses, visible::incomes)
        return reviewedExpenses.all { it.returnedAmount == (returned[it.row.smsId] ?: 0) }
    }

    suspend fun canDeleteTogether(database: AppDatabase): Boolean {
        val selectedIncomeIds = incomes.mapTo(mutableSetOf()) { it.id }
        // Each expense key is bound twice (refund and own-account transfer).
        if (expenses.map { it.smsId }.chunked(400).any { keys ->
                database.incomeDao().dependentsOfExpenses(keys).any { it !in selectedIncomeIds }
            }) return false
        val selectedExpenseIds = expenses.mapTo(mutableSetOf()) { it.id }
        return incomes.mapNotNull { it.smsId }.chunked(500).none { keys ->
            database.expenseDao().withdrawalsLinkedToDeposits(keys).any { it !in selectedExpenseIds }
        }
    }
}

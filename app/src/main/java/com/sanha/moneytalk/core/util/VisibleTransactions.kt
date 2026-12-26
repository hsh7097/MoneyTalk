package com.sanha.moneytalk.core.util

import com.sanha.moneytalk.core.database.entity.isArchivedIncome

import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.util.CardVisibilityFilter

/** 원결제가 다른 달에 있어도 같은 제외 기준을 적용한다. */
class VisibleTransactions(
    private val keywords: Set<String>,
    private val excludedCards: Set<String>
) {
    fun expenses(rows: List<ExpenseEntity>): List<ExpenseEntity> =
        CardVisibilityFilter.filterVisibleExpenses(
            if (keywords.isEmpty()) rows else rows.filter { visible(it.originalSms) },
            excludedCards
        )

    fun incomes(rows: List<IncomeEntity>): List<IncomeEntity> =
        rows.filter { !it.isArchivedIncome && visible(it.originalSms) }

    private fun visible(body: String?) = body == null || keywords.none { body.contains(it, ignoreCase = true) }

    companion object {
        suspend fun load(exclusions: SmsExclusionRepository, cards: OwnedCardRepository) =
            VisibleTransactions(exclusions.getAllKeywordStrings(), cards.getExcludedCardNames())
    }
}

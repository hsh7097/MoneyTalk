package com.sanha.moneytalk.feature.splitbill.data

import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.splitbill.model.SplitBillExpense
import com.sanha.moneytalk.feature.splitbill.model.toSplitBillExpense
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 공유 직전에 현재 목록과 DB 양쪽에 남은 결제만 확인한다. 검색 결과도 다시 검증한다. */
internal class SplitBillSourceCheck(
    private val expenses: ExpenseRepository,
    private val incomes: IncomeRepository,
    private val exclusions: SmsExclusionRepository,
    private val cards: OwnedCardRepository
) {
    suspend fun read(
        ids: Set<Long>,
        visibleRows: () -> Sequence<ExpenseEntity>?
    ): Map<Long, SplitBillExpense>? {
        fun pageRows() = visibleRows()?.filter { it.id in ids }?.associateBy { it.id }
        val before = pageRows() ?: return null
        val verified = try {
            withContext(Dispatchers.IO) {
                val visibility = VisibleTransactions.load(exclusions, cards)
                val rows = visibility.expenses(expenses.getExpensesByIds(before.keys))
                    .filter { fresh -> before[fresh.id] == fresh }
                val returned = incomes.returnedByPurchase(rows, visibility::incomes)
                rows.mapNotNull { row ->
                    row.toSplitBillExpense(returned[row.smsId] ?: 0)?.let { row.id to it }
                }.toMap()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        val after = pageRows() ?: return null
        return verified.filterKeys { id -> before[id] == after[id] }
    }
}

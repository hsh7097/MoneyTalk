package com.sanha.moneytalk.core.transfer

import androidx.room.withTransaction
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.entity.TransferPairKey
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.refund.VisibleTransactions
import javax.inject.Inject

enum class TransferAction { LINK, UNLINK, DISMISS, SHOW_AGAIN }

class OwnTransferService @Inject constructor(private val database: AppDatabase) {
    private val dao get() = database.ownTransferDao()

    fun observeDismissed() = dao.observeDismissed()

    suspend fun dismissed() = dao.dismissed()

    /** Room 행 번호는 복원 시 바뀐다. 양쪽 원문을 복원한 뒤 가져온 문자 키로만 연결한다. */
    suspend fun restoreTransactions(
        expenses: List<ExpenseEntity>,
        incomes: List<IncomeEntity>,
        links: List<TransferPairKey>,
        dismissed: List<TransferPairKey>
    ) = database.withTransaction {
        val outKeys = expenses.mapTo(mutableSetOf()) { it.smsId }
        val inKeys = incomes.mapNotNullTo(mutableSetOf()) { it.smsId }
        val expenseDao = database.expenseDao()
        val incomeDao = database.incomeDao()
        // REPLACE는 참조를 끊는다. 부분 복원으로 덮어쓴 기존 쌍은 두 행이 여전히 맞을 때만 복구한다.
        val previous = buildSet {
            outKeys.chunked(500).forEach { chunk ->
                expenseDao.getExpensesBySmsIds(chunk).forEach { row ->
                    row.transferPeerSmsId?.let { add(TransferPairKey(row.smsId, it)) }
                }
            }
            inKeys.chunked(500).forEach { chunk ->
                incomeDao.getIncomesBySmsIds(chunk).forEach { row ->
                    val key = row.smsId
                    if (key != null) row.transferPeerSmsId?.let { add(TransferPairKey(it, key)) }
                }
            }
        }
        val skipped = dao.dismissed().filter { it.withdrawalKey in outKeys || it.depositKey in inKeys }
        if (expenses.isNotEmpty()) expenseDao.insertAll(expenses.map { it.copy(transferPeerSmsId = null) })
        if (incomes.isNotEmpty()) incomeDao.insertAll(incomes.map { it.copy(transferPeerSmsId = null) })
        val paired = links.filter { it.withdrawalKey in outKeys && it.depositKey in inKeys }.distinct()
        val outCount = paired.groupingBy { it.withdrawalKey }.eachCount()
        val inCount = paired.groupingBy { it.depositKey }.eachCount()
        val confirmed = paired.filter { outCount[it.withdrawalKey] == 1 && inCount[it.depositKey] == 1 }
        val declined = dismissed.filter { it.withdrawalKey in outKeys && it.depositKey in inKeys }
        for (key in confirmed + previous.filter { it !in declined }) {
            val out = expenseDao.getExpenseBySmsId(key.withdrawalKey) ?: continue
            val incoming = incomeDao.getIncomeBySmsId(key.depositKey) ?: continue
            if (canLink(out, incoming)) setLinked(key, true)
        }
        for (key in (declined + skipped).distinct()) {
            if (key !in confirmed && expenseDao.existsBySmsId(key.withdrawalKey) &&
                incomeDao.existsBySmsId(key.depositKey)
            ) dao.dismiss(key)
        }
    }

    suspend fun load(period: LongRange, visible: VisibleTransactions): TransferReview {
        val start = period.first - OwnTransferMatcher.DATE_MARGIN_MS
        val end = period.last + OwnTransferMatcher.DATE_MARGIN_MS
        val expenses = visible.expenses(database.expenseDao().getExpensesByDateRangeOnce(start, end))
        val incomes = visible.incomes(database.incomeDao().getIncomesByDateRangeOnce(start, end))
        return review(expenses, incomes, period, dao.dismissed())
    }

    suspend fun review(
        expenses: List<ExpenseEntity>,
        incomes: List<IncomeEntity>,
        period: LongRange,
        dismissed: List<TransferPairKey>
    ): TransferReview {
        val result = OwnTransferMatcher.review(expenses, incomes, period, dismissed.toSet())
        val keys = (result.candidates + result.dismissed).map { it.withdrawal.smsId }.distinct()
        val refunded = keys.chunked(500).flatMap { database.incomeDao().refundsForExpenses(it) }
            .mapNotNullTo(mutableSetOf()) { it.refundExpenseSmsId }
        if (refunded.isEmpty()) return result
        return OwnTransferMatcher.review(expenses, incomes, period, dismissed.toSet(), refunded)
    }

    /** 양쪽 행을 다시 확인하고 한 트랜잭션으로 변경한다. 같은 금액의 다른 건은 절대 선택하지 않는다. */
    suspend fun apply(pair: OwnTransferPair, action: TransferAction): Boolean = database.withTransaction {
        val key = pair.key
        val out = database.expenseDao().getExpenseBySmsId(key.withdrawalKey) ?: return@withTransaction false
        val incoming = database.incomeDao().getIncomeBySmsId(key.depositKey) ?: return@withTransaction false
        if (out != pair.withdrawal || incoming != pair.deposit) return@withTransaction false
        if (action == TransferAction.UNLINK) {
            if (out.transferPeerSmsId != incoming.smsId || incoming.transferPeerSmsId != out.smsId) {
                return@withTransaction false
            }
            setLinked(key, false)
            return@withTransaction true
        }
        if (action == TransferAction.SHOW_AGAIN) {
            return@withTransaction dao.showAgain(key.withdrawalKey, key.depositKey) == 1
        }
        if (key in dao.dismissed() || !canLink(out, incoming)) return@withTransaction false
        if (action == TransferAction.DISMISS) return@withTransaction dao.dismiss(key) != -1L
        setLinked(key, true)
        true
    }

    private suspend fun canLink(out: ExpenseEntity, incoming: IncomeEntity): Boolean {
        if (database.expenseDao().hasLinkedRefund(out.smsId)) return false
        return OwnTransferMatcher.review(listOf(out), listOf(incoming), out.dateTime..out.dateTime)
            .candidates.isNotEmpty()
    }

    private suspend fun setLinked(key: TransferPairKey, linked: Boolean) {
        check(dao.setDeposit(key.withdrawalKey, key.depositKey.takeIf { linked }) == 1)
        check(dao.setWithdrawal(key.depositKey, key.withdrawalKey.takeIf { linked }) == 1)
    }
}

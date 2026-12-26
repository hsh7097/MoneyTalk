package com.sanha.moneytalk.feature.transactionactions.data

import androidx.room.withTransaction
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.CustomCategoryRepository
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.CategoryInfo
import com.sanha.moneytalk.core.model.CategoryProvider
import com.sanha.moneytalk.core.model.CategoryType
import com.sanha.moneytalk.core.sms.DeletedSmsTracker
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.transactionactions.model.BulkTransactionAction
import com.sanha.moneytalk.feature.transactionactions.model.BulkTransactionResult
import com.sanha.moneytalk.feature.transactionactions.model.SelectedTransaction
import com.sanha.moneytalk.feature.transactionactions.model.bulkCapabilities
import com.sanha.moneytalk.feature.transactionactions.model.QuickTransaction
import com.sanha.moneytalk.feature.transactionactions.model.TransactionQuickPatch
import com.sanha.moneytalk.feature.transactionactions.model.TransactionQuickUpdateResult
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 사용자가 선택한 거래의 빠른 수정 및 삭제. 거래처 규칙과 분류 학습은 변경하지 않는다. */
@Singleton
class TransactionQuickActionService @Inject constructor(
    private val database: AppDatabase,
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val categoryProvider: CategoryProvider,
    private val customCategoryRepository: CustomCategoryRepository,
    private val dataRefreshEvent: DataRefreshEvent
) {
    internal val splitLedger = com.sanha.moneytalk.feature.splitbill.data.SplitBillLedger(
        database, incomeRepository, dataRefreshEvent
    )

    suspend fun load(target: TransactionTarget): QuickTransaction? = withContext(Dispatchers.IO) {
        if (target.id <= 0L) return@withContext null
        when (target) {
            is TransactionTarget.Expense -> expenseRepository.getExpenseById(target.id)?.toQuickTransaction()
            is TransactionTarget.Income -> incomeRepository.getIncomeById(target.id)?.toQuickTransaction()
        }
    }

    suspend fun categories(type: CategoryType): List<CategoryInfo> = withContext(Dispatchers.IO) {
        when (type) {
            CategoryType.EXPENSE -> categoryProvider.getExpenseEntries()
            CategoryType.INCOME -> categoryProvider.getIncomeEntries()
            CategoryType.TRANSFER -> categoryProvider.getTransferEntries()
        }
    }

    suspend fun update(
        target: TransactionTarget,
        patch: TransactionQuickPatch
    ): TransactionQuickUpdateResult = withContext(Dispatchers.IO) {
        if (target.id <= 0L) return@withContext TransactionQuickUpdateResult.Missing
        val result = database.withTransaction {
            when (target) {
                is TransactionTarget.Expense -> updateExpense(target.id, patch)
                is TransactionTarget.Income -> updateIncome(target.id, patch)
            }
        }
        if (result is TransactionQuickUpdateResult.Updated && result.changed) {
            dataRefreshEvent.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
        }
        result
    }

    /** 선택 시점의 원본과 현재 보이는 행을 모두 재검사하고 하나의 트랜잭션에 반영한다. */
    suspend fun applyBulk(
        rows: Collection<SelectedTransaction>,
        action: BulkTransactionAction
    ): BulkTransactionResult = withContext(Dispatchers.IO) {
        if (rows.isEmpty()) return@withContext BulkTransactionResult.Unsupported
        val distinct = rows.distinct()
        if (distinct.any { it.target.id <= 0L } || distinct.distinctBy { it.target }.size != distinct.size) {
            return@withContext BulkTransactionResult.Stale
        }
        val selection = BulkSelection(distinct)
        currentCoroutineContext().ensureActive()
        if (action == BulkTransactionAction.Delete) {
            val result = withContext(NonCancellable) { deleteBulk(selection) }
            currentCoroutineContext().ensureActive()
            return@withContext result
        }
        val result = database.withTransaction {
            if (!selection.matchesVisibleRows(database, incomeRepository)) return@withTransaction BulkTransactionResult.Stale
            val capabilities = bulkCapabilities(distinct)
            val patch = when (action) {
                is BulkTransactionAction.Category -> {
                    val type = capabilities.categoryType ?: return@withTransaction BulkTransactionResult.Unsupported
                    val name = action.name.trim()
                    if (!isValidCategory(name, type)) return@withTransaction BulkTransactionResult.InvalidCategory
                    TransactionQuickPatch(category = name)
                }
                is BulkTransactionAction.Fixed -> {
                    if (!capabilities.canSetFixed) return@withTransaction BulkTransactionResult.Unsupported
                    TransactionQuickPatch(isFixed = action.value)
                }
                is BulkTransactionAction.StatsExcluded -> {
                    if (!capabilities.canSetStats) return@withTransaction BulkTransactionResult.Unsupported
                    if (action.value) {
                        val affected = selection.expenses.filterNot { it.isExcludedFromStats }.map { it.smsId }
                        if (incomeRepository.refundsForExpenses(affected).isNotEmpty()) {
                            return@withTransaction BulkTransactionResult.Unsupported
                        }
                    }
                    TransactionQuickPatch(isExcludedFromStats = action.value)
                }
                BulkTransactionAction.Delete -> error("Delete is handled separately")
            }
            val changed = selection.expenses.count { writeExpense(it, patch).changed } +
                selection.incomes.count { writeIncome(it, patch).changed }
            BulkTransactionResult.Applied(changed)
        }
        if (result is BulkTransactionResult.Applied && result.count > 0) {
            dataRefreshEvent.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
        }
        result
    }

    private suspend fun deleteBulk(selection: BulkSelection): BulkTransactionResult {
        var pending: DeletedSmsTracker.PendingDeletion? = null
        var committed = false
        val result = try {
            database.withTransaction {
                if (!selection.matchesVisibleRows(database, incomeRepository)) return@withTransaction BulkTransactionResult.Stale
                if (!selection.canDeleteTogether(database)) return@withTransaction BulkTransactionResult.Unsupported
                selection.expenses.forEach { expenseRepository.deleteById(it.id) }
                selection.incomes.forEach { incomeRepository.deleteById(it.id) }
                pending = DeletedSmsTracker.reserveDeletion(selection.smsIds)
                BulkTransactionResult.Applied(selection.expenses.size + selection.incomes.size)
            }.also { committed = it is BulkTransactionResult.Applied }
        } finally {
            pending?.let { DeletedSmsTracker.finishDeletion(it, committed) }
        }
        if (committed) dataRefreshEvent.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
        return result
    }

    suspend fun delete(target: TransactionTarget): Boolean = withContext(Dispatchers.IO) {
        if (target.id <= 0L) return@withContext false
        currentCoroutineContext().ensureActive()
        // 삭제가 시작되면 DB commit과 재수집 방지 기록을 함께 마친 뒤 호출부에 취소를 전파한다.
        // 네트워크 작업은 없으며 실패한 DB 삭제에는 tombstone을 만들지 않는다.
        val deleted = withContext(NonCancellable) {
            val result = database.withTransaction {
                when (target) {
                    is TransactionTarget.Expense -> {
                        val row = expenseRepository.getExpenseById(target.id)
                            ?: return@withTransaction null
                        expenseRepository.deleteById(row.id)
                        DeletedTransaction(row.smsId)
                    }
                    is TransactionTarget.Income -> {
                        val row = incomeRepository.getIncomeById(target.id)
                            ?: return@withTransaction null
                        incomeRepository.deleteById(row.id)
                        DeletedTransaction(row.smsId)
                    }
                }
            }
            if (result != null) {
                result.smsId?.let(DeletedSmsTracker::markDeleted)
                dataRefreshEvent.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
            }
            result != null
        }
        currentCoroutineContext().ensureActive()
        deleted
    }

    private suspend fun updateExpense(id: Long, patch: TransactionQuickPatch): TransactionQuickUpdateResult {
        val current = expenseRepository.getExpenseById(id) ?: return TransactionQuickUpdateResult.Missing
        val category = patch.category?.trim() ?: current.category
        if (category != current.category && !isValidCategory(category, current.categoryType())) {
            return TransactionQuickUpdateResult.InvalidCategory
        }
        return writeExpense(current, patch)
    }

    private suspend fun writeExpense(
        current: ExpenseEntity,
        patch: TransactionQuickPatch
    ): TransactionQuickUpdateResult.Updated {
        val id = current.id
        val updated = current.copy(
            category = patch.category?.trim() ?: current.category,
            isFixed = patch.isFixed ?: current.isFixed,
            isExcludedFromStats = patch.isExcludedFromStats ?: current.isExcludedFromStats
        )
        if (updated.category != current.category) {
            expenseRepository.updateCategoryById(id, updated.category)
        }
        if (updated.isFixed != current.isFixed) {
            expenseRepository.updateFixedById(id, updated.isFixed)
        }
        if (updated.isExcludedFromStats != current.isExcludedFromStats) {
            expenseRepository.updateStatsExcludedById(id, updated.isExcludedFromStats)
        }
        return TransactionQuickUpdateResult.Updated(updated.toQuickTransaction(), updated != current)
    }

    private suspend fun updateIncome(id: Long, patch: TransactionQuickPatch): TransactionQuickUpdateResult {
        val current = incomeRepository.getIncomeById(id) ?: return TransactionQuickUpdateResult.Missing
        if (patch.isExcludedFromStats != null) return TransactionQuickUpdateResult.UnsupportedField
        val category = patch.category?.trim() ?: current.category
        if (category != current.category && !isValidCategory(category, CategoryType.INCOME)) {
            return TransactionQuickUpdateResult.InvalidCategory
        }
        return writeIncome(current, patch)
    }

    private suspend fun writeIncome(
        current: IncomeEntity,
        patch: TransactionQuickPatch
    ): TransactionQuickUpdateResult.Updated {
        val category = patch.category?.trim() ?: current.category
        val isRecurring = patch.isFixed ?: current.isRecurring
        val recurringDay = if (isRecurring == current.isRecurring) {
            current.recurringDay
        } else if (isRecurring) {
            current.recurringDay?.takeIf { it in 1..31 }
                ?: Calendar.getInstance().apply { timeInMillis = current.dateTime }.get(Calendar.DAY_OF_MONTH)
        } else {
            null
        }
        val updated = current.copy(category = category, isRecurring = isRecurring, recurringDay = recurringDay)
        if (updated != current) {
            // 최신 행을 같은 Room transaction 안에서 복사한다. @Update는 없는 ID를 삽입하지 않는다.
            incomeRepository.update(updated)
        }
        return TransactionQuickUpdateResult.Updated(updated.toQuickTransaction(), updated != current)
    }

    private suspend fun isValidCategory(name: String, type: CategoryType): Boolean {
        if (name.isBlank()) return false
        if (Category.entries.any { it.categoryType == type && it.displayName == name }) return true
        // Picker의 캐시와 무관하게 삭제된 사용자 카테고리를 저장하지 않도록 최신 DB로 검증한다.
        return customCategoryRepository.getByType(type).any { it.displayName == name }
    }

    private fun ExpenseEntity.categoryType(): CategoryType =
        if (transactionType == CategoryType.TRANSFER.name) CategoryType.TRANSFER else CategoryType.EXPENSE

    private fun ExpenseEntity.toQuickTransaction() = QuickTransaction(
        target = TransactionTarget.Expense(id),
        title = storeName,
        amount = amount,
        category = category,
        categoryType = categoryType(),
        isFixed = isFixed,
        isExcludedFromStats = isExcludedFromStats
    )

    private fun IncomeEntity.toQuickTransaction() = QuickTransaction(
        target = TransactionTarget.Income(id),
        title = description.ifBlank { source },
        amount = amount,
        category = category,
        categoryType = CategoryType.INCOME,
        isFixed = isRecurring,
        isExcludedFromStats = null
    )

    private data class DeletedTransaction(val smsId: String?)
}

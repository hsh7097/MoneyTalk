package com.sanha.moneytalk.feature.transactionactions.model

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.database.entity.supportsFixedExpense
import com.sanha.moneytalk.core.model.CategoryType

/** Identifies both the ledger table and the exact row reviewed by the user. */
sealed interface SelectedTransaction {
    val target: TransactionTarget

    data class Expense(val row: ExpenseEntity, val returnedAmount: Int = 0) : SelectedTransaction {
        override val target get() = TransactionTarget.Expense(row.id)
    }

    data class Income(val row: IncomeEntity) : SelectedTransaction {
        override val target get() = TransactionTarget.Income(row.id)
    }
}

data class BulkCapabilities(
    val categoryType: CategoryType?,
    val canSetFixed: Boolean,
    val canSetStats: Boolean,
    val canDelete: Boolean
)

fun bulkCapabilities(rows: Collection<SelectedTransaction>): BulkCapabilities {
    val valid = rows.isNotEmpty() && rows.all { it.target.id > 0L }
    val types = rows.map {
        when (it) {
            is SelectedTransaction.Expense -> when (it.row.transactionType) {
                "EXPENSE" -> CategoryType.EXPENSE
                "TRANSFER" -> CategoryType.TRANSFER
                else -> null
            }
            is SelectedTransaction.Income -> CategoryType.INCOME
        }
    }.distinct()
    return BulkCapabilities(
        categoryType = if (valid) types.singleOrNull() else null,
        canSetFixed = valid && rows.all { it !is SelectedTransaction.Expense || it.row.supportsFixedExpense() },
        canSetStats = valid && rows.all { it is SelectedTransaction.Expense },
        canDelete = valid
    )
}

sealed interface BulkTransactionAction {
    data class Category(val name: String) : BulkTransactionAction
    data class Fixed(val value: Boolean) : BulkTransactionAction
    data class StatsExcluded(val value: Boolean) : BulkTransactionAction
    data object Delete : BulkTransactionAction
}

sealed interface BulkTransactionResult {
    /** Number of distinct rows actually changed. */
    data class Applied(val count: Int) : BulkTransactionResult
    data object Stale : BulkTransactionResult
    data object Unsupported : BulkTransactionResult
    data object InvalidCategory : BulkTransactionResult
}

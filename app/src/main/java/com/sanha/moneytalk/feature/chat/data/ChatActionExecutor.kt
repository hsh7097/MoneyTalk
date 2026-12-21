package com.sanha.moneytalk.feature.chat.data

import androidx.room.withTransaction
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.dao.BudgetDao
import com.sanha.moneytalk.core.database.entity.BudgetEntity
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.core.sms.DeletedSmsTracker
import com.sanha.moneytalk.core.util.ActionType
import com.sanha.moneytalk.core.util.CategoryReferenceProvider
import com.sanha.moneytalk.core.util.DataAction
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.core.util.StoreAliasManager
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

sealed interface ChatChange {
    data class Payment(val before: ExpenseEntity?, val after: ExpenseEntity?, val duplicate: Boolean = false) : ChatChange
    data class Keyword(val keyword: String, val add: Boolean) : ChatChange
    data class Budget(val before: BudgetEntity?, val after: BudgetEntity) : ChatChange
}

data class ChatChangePlan(
    val actions: List<DataAction>,
    val changes: List<ChatChange>,
    val createdAt: Long
)

/** AI가 제안한 조건은 미리보기에서만 사용하고 쓰기는 확인한 개별 행에 한정한다. */
class ChatActionExecutor @Inject constructor(
    private val database: AppDatabase,
    private val expenseRepository: ExpenseRepository,
    private val smsExclusionRepository: SmsExclusionRepository,
    private val ownedCards: OwnedCardRepository,
    private val categoryReferenceProvider: CategoryReferenceProvider,
    private val dataRefreshEvent: DataRefreshEvent,
    private val budgetDao: BudgetDao
) {
    suspend fun preview(actions: List<DataAction>): ChatChangePlan? =
        database.withTransaction { prepare(actions, System.currentTimeMillis()) }

    private suspend fun prepare(actions: List<DataAction>, now: Long): ChatChangePlan? {
        if (actions.isEmpty()) return null
        val changes = mutableListOf<ChatChange>()
        val visible = VisibleTransactions.load(smsExclusionRepository, ownedCards)
        val ids = mutableSetOf<Long>()
        val keywords = mutableSetOf<String>()
        val budgets = mutableSetOf<String>()
        actions.forEachIndexed { index, action ->
            when (action.type) {
                ActionType.ADD_EXPENSE -> {
                    val store = action.storeName.clean() ?: return null
                    val amount = action.amount?.takeIf { it > 0 } ?: return null
                    val date = action.date.clean()?.let { value ->
                        runCatching { LocalDate.parse(value).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
                            .getOrNull() ?: return null
                    } ?: now
                    val entry = ExpenseEntity(
                        amount = amount, storeName = store, category = category(action.newCategory)
                            ?: Category.UNCLASSIFIED.displayName,
                        cardName = action.cardName.clean().orEmpty(), dateTime = date, originalSms = "",
                        smsId = "manual_${now}_$index", memo = action.memo, createdAt = now
                    )
                    if (database.expenseDao().getExpensesBySmsIds(listOf(entry.smsId)).isNotEmpty()) return null
                    changes += ChatChange.Payment(null, entry)
                }
                ActionType.ADD_SMS_EXCLUSION, ActionType.REMOVE_SMS_EXCLUSION -> {
                    val key = action.searchKeyword.clean()?.lowercase() ?: return null
                    val add = action.type == ActionType.ADD_SMS_EXCLUSION
                    val existing = smsExclusionRepository.getAllKeywords().firstOrNull { it.keyword == key }
                    if (add != (existing == null) || existing?.source == "default" || !keywords.add(key)) return null
                    changes += ChatChange.Keyword(key, add)
                }
                ActionType.SET_BUDGET -> {
                    val name = category(action.category ?: action.newCategory) ?: return null
                    val amount = action.amount?.takeIf { it >= 0 } ?: return null
                    if (!budgets.add(name)) return null
                    val old = budgetDao.getBudgetByCategory(name, "default")
                    changes += ChatChange.Budget(old, BudgetEntity(name, amount, "default"))
                }
                else -> {
                    val rows = visible.expenses(targets(action)).sortedBy { it.id }
                    if (rows.isEmpty()) return null
                    val deleting = action.type in setOf(
                        ActionType.DELETE_EXPENSE, ActionType.DELETE_BY_KEYWORD, ActionType.DELETE_DUPLICATES
                    )
                    if (deleting || action.type == ActionType.UPDATE_AMOUNT) {
                        if (rows.any { it.transferPeerSmsId != null }) return null
                        // 원결제의 삭제나 감액으로 환불 연결이 무효화되는 경우는 직접 편집으로 넘긴다.
                        if (rows.map { it.smsId }.chunked(500).any {
                                database.incomeDao().refundsForExpenses(it).isNotEmpty()
                            }) return null
                    }
                    for (row in rows) {
                        if (!ids.add(row.id)) return null
                        val after = when (action.type) {
                            ActionType.UPDATE_CATEGORY, ActionType.UPDATE_CATEGORY_BY_STORE,
                            ActionType.UPDATE_CATEGORY_BY_KEYWORD -> row.copy(category = category(action.newCategory) ?: return null)
                            ActionType.UPDATE_AMOUNT -> row.copy(amount = action.newAmount?.takeIf { it > 0 } ?: return null)
                            ActionType.UPDATE_STORE_NAME -> row.copy(storeName = action.newStoreName.clean() ?: return null)
                            ActionType.UPDATE_MEMO -> row.copy(memo = action.memo?.trim() ?: return null)
                            else -> if (deleting) null else return null
                        }
                        if (row != after) changes += ChatChange.Payment(row, after, action.type == ActionType.DELETE_DUPLICATES)
                    }
                }
            }
        }
        if (changes.isEmpty()) return null
        return ChatChangePlan(actions, changes, now)
    }

    private suspend fun targets(action: DataAction): List<ExpenseEntity> = when (action.type) {
        ActionType.DELETE_DUPLICATES -> expenseRepository.getDuplicateExpenses()
        ActionType.DELETE_BY_KEYWORD -> {
            val keyword = action.searchKeyword.clean()
            if (keyword == null) emptyList() else expenseRepository.getAllExpensesOnce().filter { row ->
                listOf(row.storeName, row.category, row.cardName, row.memo.orEmpty()).any { it.contains(keyword, true) }
            }
        }
        ActionType.UPDATE_CATEGORY_BY_STORE, ActionType.UPDATE_CATEGORY_BY_KEYWORD -> {
            val store = if (action.type == ActionType.UPDATE_CATEGORY_BY_STORE) action.storeName else action.searchKeyword
            val aliases = store.clean()?.let { StoreAliasManager.getAllAliases(it) }.orEmpty().filter { it.isNotBlank() }
            expenseRepository.getAllExpensesOnce().filter { row -> aliases.any { row.storeName.contains(it, true) } }
        }
        else -> listOfNotNull(action.expenseId?.let { expenseRepository.getExpenseById(it) })
    }

    suspend fun applyConfirmed(plan: ChatChangePlan, selected: Set<Int>): Boolean {
        if (selected.isEmpty() || selected.any { it !in plan.changes.indices }) return false
        val rows = selected.sorted().map { plan.changes[it] }
        val applied = database.withTransaction {
            if (prepare(plan.actions, plan.createdAt) != plan) return@withTransaction false
            for (change in rows) {
                when (change) {
                    is ChatChange.Payment -> when {
                        change.after == null -> expenseRepository.delete(requireNotNull(change.before))
                        change.before == null -> expenseRepository.insert(change.after)
                        else -> expenseRepository.update(change.after)
                    }
                    is ChatChange.Budget -> budgetDao.insert(change.after)
                    is ChatChange.Keyword -> if (change.add) {
                        check(smsExclusionRepository.addKeyword(change.keyword, source = "chat"))
                    } else {
                        check(smsExclusionRepository.removeKeyword(change.keyword) == 1)
                    }
                }
            }
            true
        }
        if (applied) {
            val payments = rows.filterIsInstance<ChatChange.Payment>()
            payments.filter { it.after == null && !it.duplicate }.forEach { row ->
                row.before?.let { DeletedSmsTracker.markDeleted(it.smsId) }
            }
            if (payments.any { it.before?.category != it.after?.category }) categoryReferenceProvider.invalidateCache()
            dataRefreshEvent.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
        }
        return applied
    }

    private fun String?.clean() = this?.trim()?.takeIf { it.isNotEmpty() }

    private fun category(input: String?): String? {
        val value = input.clean() ?: return null
        val category = Category.fromDisplayName(value)
        return if (category == Category.ETC && value != Category.ETC.displayName) value else category.displayName
    }
}

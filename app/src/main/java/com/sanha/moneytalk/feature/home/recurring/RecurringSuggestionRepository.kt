package com.sanha.moneytalk.feature.home.recurring

import androidx.room.withTransaction
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.recurring.RecurringSuggestion
import com.sanha.moneytalk.core.recurring.RecurringSuggestions
import com.sanha.moneytalk.core.refund.VisibleTransactions
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject

/** 추천을 읽을 때와 저장할 때 동일한 거래·환불·기간 조건을 적용한다. */
class RecurringSuggestionRepository @Inject constructor(private val db: AppDatabase) {
    suspend fun candidates(
        rows: List<ExpenseEntity>,
        now: Instant,
        zone: ZoneId
    ): List<RecurringSuggestion> {
        val suggestions = RecurringSuggestions.find(rows, now, zone)
        if (suggestions.isEmpty()) return emptyList()
        val byId = rows.associate { it.id to it.smsId }
        val keys = suggestions.flatMap { it.records }.mapNotNull { byId[it.id] }.distinct()
        val refunded = keys.chunked(500).flatMap { db.incomeDao().refundsForExpenses(it) }
            .mapNotNullTo(mutableSetOf()) { it.refundExpenseSmsId }
        return suggestions.filterNot { suggestion ->
            suggestion.records.any { byId[it.id] in refunded }
        }
    }

    suspend fun save(
        suggestion: RecurringSuggestion,
        selected: Set<Long>,
        visible: VisibleTransactions,
        now: Instant,
        zone: ZoneId
    ): Boolean = db.withTransaction {
        if (selected.isEmpty() || !suggestion.pendingIds.containsAll(selected)) return@withTransaction false
        val first = YearMonth.from(now.atZone(zone)).minusMonths(3).atDay(1).atStartOfDay(zone)
        val rows = db.expenseDao().getExpensesByDateRangeOnce(first.toInstant().toEpochMilli(), now.toEpochMilli())
        if (suggestion !in candidates(visible.expenses(rows), now, zone)) return@withTransaction false
        selected.forEach { id -> check(db.expenseDao().updateFixedById(id, true) == 1) }
        true
    }

    suspend fun savedCategory(name: String) = db.categoryMappingDao().getCategoryByStoreName(name)?.category
}

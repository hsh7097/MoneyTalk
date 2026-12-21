package com.sanha.moneytalk.feature.categorydetail.ui

import android.content.Context
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.refund.RefundLedger
import com.sanha.moneytalk.core.ui.component.transaction.card.ExpenseTransactionCardInfo
import com.sanha.moneytalk.feature.categorydetail.ui.model.CategoryTransactionItem
import java.util.Calendar
import java.util.Date

/** 카테고리 지출의 정렬/날짜 그룹을 구성한다. 표시 목록과 통계 합계를 구분한다. */
internal class CategoryTransactionListMapper(private val context: Context) {
    // ========== 거래 목록 빌딩 ==========

    fun build(
        expenses: List<ExpenseEntity>,
        sortOrder: CategorySortOrder = CategorySortOrder.DATE_DESC,
        ledger: RefundLedger = RefundLedger(),
        returnedByPurchase: Map<String, Int> = emptyMap()
    ): List<CategoryTransactionItem> {
        val entries = expenses.map {
            CategoryTransactionItem.ExpenseItem(it, ExpenseTransactionCardInfo(it, returnedByPurchase[it.smsId] ?: 0))
        } + ledger.records.filter { it.isLinked }.map { CategoryTransactionItem.RefundItem(it.refund) }
        return sort(entries, sortOrder)
    }

    fun sort(
        entries: List<CategoryTransactionItem.Entry>,
        order: CategorySortOrder
    ): List<CategoryTransactionItem> {
        if (order == CategorySortOrder.AMOUNT_DESC) return entries.sortedByDescending { it.amount }
        val grouped = entries.groupBy { it.dateTime.toDateKey() }
        return buildList {
            for (date in grouped.keys.sortedDescending()) {
                val rows = grouped.getValue(date)
                val calendar = Calendar.getInstance().apply { time = date }
                val title = context.getString(
                    R.string.history_day_header, calendar.get(Calendar.DAY_OF_MONTH),
                    context.getString(getDayOfWeekResId(calendar.get(Calendar.DAY_OF_WEEK)))
                )
                add(CategoryTransactionItem.Header(title, rows.sumOf { it.net }))
                addAll(rows.sortedByDescending { it.dateTime })
            }
        }
    }

    /** timestamp → 날짜 키 (시분초 제거) */
    private fun Long.toDateKey(): Date {
        return try {
            val calendar = Calendar.getInstance().apply {
                timeInMillis = this@toDateKey
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            calendar.time
        } catch (e: Exception) {
            Date()
        }
    }

    /** Calendar.DAY_OF_WEEK → R.string.day_* 리소스 ID */
    private fun getDayOfWeekResId(dayOfWeek: Int): Int {
        return when (dayOfWeek) {
            Calendar.SUNDAY -> R.string.day_sunday
            Calendar.MONDAY -> R.string.day_monday
            Calendar.TUESDAY -> R.string.day_tuesday
            Calendar.WEDNESDAY -> R.string.day_wednesday
            Calendar.THURSDAY -> R.string.day_thursday
            Calendar.FRIDAY -> R.string.day_friday
            Calendar.SATURDAY -> R.string.day_saturday
            else -> R.string.day_sunday
        }
    }

}

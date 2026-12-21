package com.sanha.moneytalk.feature.transactionlist.ui

import android.content.Intent
import androidx.lifecycle.SavedStateHandle
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.feature.spendingalert.SpendingAlert
import com.sanha.moneytalk.feature.spendingalert.SpendingAlertOptions
import com.sanha.moneytalk.feature.spendingalert.SpendingAlertPolicy
import com.sanha.moneytalk.feature.spendingalert.SpendingBasis

/** 알림에 집계된 ID 중 수정·환불로 더 이상 집계 대상이 아닌 거래를 걸러낸다. */
internal class SpendingHistoryFilter private constructor(
    val group: String,
    private val period: LongRange,
    private val options: SpendingAlertOptions
) {
    fun includes(row: ExpenseEntity, returned: Map<String, Int>): Boolean =
        row.dateTime in period && row.amount > (returned[row.smsId] ?: 0) &&
            SpendingAlertPolicy.group(row, options) != null

    companion object {
        private const val GROUP = "spending_history_group"
        private const val MERCHANT = "spending_history_merchant"
        private const val START = "spending_history_start"
        private const val THROUGH = "spending_history_through"
        private const val SKIP_FIXED = "spending_history_skip_fixed"

        fun applyTo(intent: Intent, alert: SpendingAlert): Intent = intent
            .putExtra(GROUP, alert.group)
            .putExtra(MERCHANT, alert.basis == SpendingBasis.MERCHANT)
            .putExtra(START, alert.period.start)
            .putExtra(THROUGH, alert.period.through)
            .putExtra(SKIP_FIXED, alert.excludeFixed)

        fun from(state: SavedStateHandle): SpendingHistoryFilter? {
            val group = state.get<String>(GROUP) ?: return null
            val start = state.get<Long>(START) ?: return null
            val through = state.get<Long>(THROUGH) ?: return null
            val byStore = state.get<Boolean>(MERCHANT) == true
            // 최소 알림 금액은 수신 조건이다. 소액도 누적 내역에 포함한다.
            val options = SpendingAlertOptions(
                enabled = true,
                basis = if (byStore) SpendingBasis.MERCHANT else SpendingBasis.CATEGORY,
                categories = if (byStore) emptySet() else setOf(group),
                merchants = if (byStore) setOf(group) else emptySet(),
                excludeFixed = state.get<Boolean>(SKIP_FIXED) == true
            )
            return SpendingHistoryFilter(group, start..through, options)
        }
    }
}

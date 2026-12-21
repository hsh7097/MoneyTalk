package com.sanha.moneytalk.feature.transactionlist.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.theme.MoneyTalkTheme
import com.sanha.moneytalk.core.theme.ThemeMode
import com.sanha.moneytalk.feature.spendingalert.SpendingAlert
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * 날짜별 거래 상세 목록 Activity.
 *
 * 달력에서 특정 날짜 클릭 시 해당 날짜의 지출+수입 목록을 표시.
 * - EXTRA_DATE: "yyyy-MM-dd" 형식의 날짜 문자열
 */
@AndroidEntryPoint
class TransactionDetailListActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_DATE = "extra_date"
        internal const val EXTRA_SPENDING_IDS = "extra_spending_expense_ids"

        internal fun spendingIntent(context: Context, ids: LongArray): Intent =
            Intent(context, TransactionDetailListActivity::class.java).putExtra(EXTRA_SPENDING_IDS, ids)

        internal fun monthlySpendingIntent(context: Context, alert: SpendingAlert): Intent =
            SpendingHistoryFilter.applyTo(spendingIntent(context, alert.monthlyIds.toLongArray()), alert)

        fun open(context: Context, date: String, filter: TransactionDetailFilter? = null) {
            context.startActivity(
                Intent(context, TransactionDetailListActivity::class.java).apply {
                    putExtra(EXTRA_DATE, date)
                    if (filter != null) {
                        putExtra(TransactionDetailFilter.EXTRA_FILTER_ENABLED, true)
                        putExtra(TransactionDetailFilter.EXTRA_SORT_ORDER, filter.sortOrder.name)
                        putExtra(TransactionDetailFilter.EXTRA_SHOW_EXPENSES, filter.showExpenses)
                        putExtra(TransactionDetailFilter.EXTRA_SHOW_INCOMES, filter.showIncomes)
                        putExtra(TransactionDetailFilter.EXTRA_SHOW_TRANSFERS, filter.showTransfers)
                        putStringArrayListExtra(
                            TransactionDetailFilter.EXTRA_EXPENSE_CATEGORIES, ArrayList(filter.expenseCategories)
                        )
                        putStringArrayListExtra(
                            TransactionDetailFilter.EXTRA_INCOME_CATEGORIES, ArrayList(filter.incomeCategories)
                        )
                        putStringArrayListExtra(
                            TransactionDetailFilter.EXTRA_TRANSFER_CATEGORIES, ArrayList(filter.transferCategories)
                        )
                        putStringArrayListExtra(TransactionDetailFilter.EXTRA_CARD_NAMES, ArrayList(filter.cardNames))
                        putExtra(TransactionDetailFilter.EXTRA_FIXED_FILTER, filter.fixedExpenseFilter.name)
                    }
                }
            )
        }
    }

    @Inject
    lateinit var settingsDataStore: SettingsDataStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val themeModeStr by settingsDataStore.themeModeFlow
                .collectAsStateWithLifecycle(initialValue = "SYSTEM")
            val themeMode = try {
                ThemeMode.valueOf(themeModeStr)
            } catch (_: Exception) {
                ThemeMode.SYSTEM
            }

            MoneyTalkTheme(themeMode = themeMode) {
                TransactionDetailListScreen(onBack = { finish() })
            }
        }
    }
}

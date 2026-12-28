package com.sanha.moneytalk.feature.home.ui

import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.isVisible
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.ui.coachmark.CoachMarkTargetRegistry
import com.sanha.moneytalk.core.ui.coachmark.onboardingTarget
import com.sanha.moneytalk.core.ui.component.transaction.card.ExpenseTransactionCardInfo
import com.sanha.moneytalk.core.ui.component.transaction.card.IncomeTransactionCardInfo
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.feature.home.recurring.FixedReviewAction
import com.sanha.moneytalk.feature.home.recurring.FixedReviewState
import com.sanha.moneytalk.feature.home.recurring.FixedSuggestionEntry
import com.sanha.moneytalk.feature.home.recurring.RecurringExpenseForecastCard
import com.sanha.moneytalk.feature.home.ui.component.CategoryExpenseSection
import com.sanha.moneytalk.feature.home.ui.component.HomeFullSyncCta
import com.sanha.moneytalk.feature.home.ui.component.HomeImportDataCta
import com.sanha.moneytalk.feature.home.ui.component.HomeTransactionCard
import com.sanha.moneytalk.feature.home.ui.component.HomeTrendSection
import com.sanha.moneytalk.feature.home.ui.component.MonthlyOverviewSection
import com.sanha.moneytalk.feature.home.ui.model.HomeSpendingTrendInfo
import com.sanha.moneytalk.feature.spendingalert.PaymentAlertGuide
import com.sanha.moneytalk.feature.spendingalert.SpendingAlertTrialActivity
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * 홈 HorizontalPager의 각 페이지 콘텐츠.
 * pageCache에서 가져온 HomePageData를 기반으로 월간 현황, 카테고리, 오늘 거래 등을 렌더링.
 */
@Composable
fun HomePageContent(
    pageData: HomePageData,
    year: Int,
    month: Int,
    monthStartDay: Int,
    isMonthSynced: Boolean,
    isPartiallyCovered: Boolean,
    isPreviousMonthSynced: Boolean = false,
    hasSmsPermission: Boolean,
    selectedCategory: String?,
    isSyncing: Boolean,
    isAdEnabled: Boolean,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onIncrementalSync: () -> Unit,
    onFullSync: () -> Unit,
    onCategorySelected: (String?) -> Unit,
    onExpenseSelected: (ExpenseEntity) -> Unit,
    onIncomeSelected: (IncomeEntity) -> Unit,
    coachMarkRegistry: CoachMarkTargetRegistry? = null,
    isCurrentPage: Boolean = false,
    coroutineScope: kotlinx.coroutines.CoroutineScope,
    onTransactionLongClick: ((TransactionTarget) -> Unit)? = null,
    onForecastTransactionClick: (Long) -> Unit = {},
    fixedState: FixedReviewState? = null,
    onFixedReview: (FixedReviewAction) -> Unit = {},
    highlightTrial: Boolean = false,
    onDismissTrial: (() -> Unit)? = null
) {
    val listState = rememberLazyListState()

    // 오늘 지출 + 수입을 시간순 통합 (pageData 기준)
    val todayTransactions = remember(
        pageData.todayExpenses,
        pageData.todayIncomes
    ) {
        val items = mutableListOf<TodayItem>()
        pageData.todayExpenses.forEach { items.add(TodayItem.Expense(it)) }
        pageData.todayIncomes.forEach { items.add(TodayItem.Income(it)) }
        items.sortedByDescending { item ->
            when (item) {
                is TodayItem.Expense -> item.expense.dateTime
                is TodayItem.Income -> item.income.dateTime
            }
        }
    }
    val currentMonthSyncLabel = stringResource(R.string.home_current_month_sync_label)
    val syncMonthLabelFormat = stringResource(R.string.home_sync_month_label_format)

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // CTA 표시 조건 계산
            val (effYearCta, effMonthCta) = DateUtils.getEffectiveCurrentMonth(monthStartDay)
            val isCurrentMonth = year == effYearCta && month == effMonthCta
            val hasNoData = !pageData.isLoading &&
                pageData.monthlyExpense == 0L && pageData.monthlyIncome == 0L &&
                pageData.recentExpenses.isEmpty() && pageData.todayIncomes.isEmpty()

            // 데이터 가져오기 CTA:
            // 현재월 + 권한 없음 또는 아직 해당 월 전체 확인 전의 빈 화면
            val showImportCta = isCurrentMonth &&
                    (!hasSmsPermission || (hasNoData && !isMonthSynced))

            // 과거 월 데이터 가져오기 CTA (광고 시청 → 월별 동기화)
            val ctaMonthLabel = if (isCurrentMonth) {
                currentMonthSyncLabel
            } else {
                String.format(syncMonthLabelFormat, month)
            }
            val showPastMonthSyncCta = !showImportCta &&
                    !isCurrentMonth &&
                    !isMonthSynced
            item {
                val targetModifier = if (isCurrentPage && coachMarkRegistry != null) {
                    Modifier.onboardingTarget("home_overview", coachMarkRegistry)
                } else Modifier
                Box(modifier = targetModifier) {
                    MonthlyOverviewSection(
                        year = year,
                        month = month,
                        monthStartDay = monthStartDay,
                        periodLabel = pageData.periodLabel,
                        income = pageData.monthlyIncome,
                        expense = pageData.monthlyExpense,
                        onPreviousMonth = onPreviousMonth,
                        onNextMonth = onNextMonth
                    )
                }
            }

            val currentComplete = isMonthSynced && !isPartiallyCovered && hasSmsPermission && !isSyncing
            if (!pageData.isLoading && (!hasNoData || pageData.lastMonthDailyCumulative.isNotEmpty())) {
                item {
                    val trendInfo = HomeSpendingTrendInfo.from(
                        pageData = pageData,
                        year = year,
                        month = month,
                        isCurrentPeriodComplete = currentComplete,
                        isPreviousPeriodComplete = isPreviousMonthSynced
                    )
                    if (trendInfo != null) {
                        val targetModifier = if (isCurrentPage && coachMarkRegistry != null) {
                            Modifier.onboardingTarget("home_trend", coachMarkRegistry)
                        } else Modifier
                        Box(modifier = targetModifier) {
                            val inspectionPeriodStart = remember(year, month, monthStartDay) {
                                Instant.ofEpochMilli(DateUtils.getCustomMonthPeriod(year, month, monthStartDay).first)
                                    .atZone(ZoneId.systemDefault()).toLocalDate()
                            }
                            HomeSectionCard {
                                HomeTrendSection(trendInfo, inspectionPeriodStart, isCurrentPage)
                            }
                        }
                    }
                }
            }
            if (isCurrentMonth && isCurrentPage && onDismissTrial != null && coachMarkRegistry != null) {
                item(key = "home_spending_trial") {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().onboardingTarget("home_spending_trial", coachMarkRegistry),
                        factory = { context ->
                            View.inflate(context, R.layout.view_spending_trial_card, null).apply {
                                setOnClickListener {
                                    PaymentAlertGuide.defer(context)
                                    SpendingAlertTrialActivity.open(context)
                                }
                            }
                        },
                        update = { card ->
                            card.findViewById<View>(R.id.tv_trial_hint).isVisible = highlightTrial
                            card.findViewById<View>(R.id.btn_trial_hide).setOnClickListener { onDismissTrial() }
                        }
                    )
                }
            }
            if (!hasNoData) item {
                val targetModifier = if (isCurrentPage && coachMarkRegistry != null) {
                    Modifier.onboardingTarget("home_category", coachMarkRegistry)
                } else Modifier
                Box(modifier = targetModifier) {
                    HomeSectionCard(horizontalPadding = 0.dp) {
                        CategoryExpenseSection(
                            categoryExpenses = pageData.categoryExpenses,
                            categoryBudgets = pageData.categoryBudgets,
                            selectedCategory = selectedCategory,
                            onCategorySelected = onCategorySelected
                        )
                    }
                }
            }
            if (isCurrentMonth) {
                pageData.recurringForecast?.takeIf {
                    it.items.isNotEmpty() || it.period.payments.isNotEmpty()
                }?.let { forecast ->
                    item {
                        RecurringExpenseForecastCard(
                            forecast = forecast,
                            canCompare = currentComplete && isPreviousMonthSynced,
                            onTransactionClick = onForecastTransactionClick
                        )
                    }
                }
            }
            if (isCurrentMonth && !hasNoData) {
                item {
                    val numberFormat = remember { NumberFormat.getNumberInstance(Locale.KOREA) }
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.home_today_transactions),
                            Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
                        )
                        Text(
                            stringResource(R.string.home_today_total, numberFormat.format(pageData.todayExpense)),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (todayTransactions.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.home_no_today_transactions),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                    }
                } else {
                    items(
                        count = todayTransactions.size,
                        key = { index ->
                            when (val item = todayTransactions[index]) {
                                is TodayItem.Expense -> "expense_${item.expense.id}"
                                is TodayItem.Income -> "income_${item.income.id}"
                            }
                        }
                    ) { index ->
                        when (val item = todayTransactions[index]) {
                            is TodayItem.Expense -> HomeTransactionCard(
                                info = ExpenseTransactionCardInfo(item.expense),
                                onLongClick = onTransactionLongClick?.let { open ->
                                    { open(TransactionTarget.Expense(item.expense.id)) }
                                },
                                onClick = { onExpenseSelected(item.expense) }
                            )
                            is TodayItem.Income -> HomeTransactionCard(
                                info = IncomeTransactionCardInfo(item.income),
                                onLongClick = onTransactionLongClick?.let { open ->
                                    { open(TransactionTarget.Income(item.income.id)) }
                                },
                                onClick = { onIncomeSelected(item.income) }
                            )
                        }
                    }
                }
            }
            if (isCurrentMonth) {
                if (fixedState != null && !pageData.isLoading && (!hasNoData ||
                    pageData.recurringSuggestions.isNotEmpty() || fixedState.options.rules.isNotEmpty())
                ) {
                    item(key = "fixed-suggestions") {
                        FixedSuggestionEntry(pageData.recurringSuggestions, fixedState, onFixedReview)
                    }
                }
            }
            if (showImportCta) {
                item {
                    val targetModifier = if (isCurrentPage && coachMarkRegistry != null) {
                        Modifier.onboardingTarget("home_sync_cta", coachMarkRegistry)
                    } else Modifier
                    Box(modifier = targetModifier) {
                        HomeImportDataCta(
                            onImportData = onIncrementalSync,
                            isSyncing = isSyncing
                        )
                    }
                }
            }

            if (showPastMonthSyncCta) {
                item {
                    HomeFullSyncCta(
                        onRequestFullSync = onFullSync,
                        monthLabel = ctaMonthLabel,
                        isPartial = isPartiallyCovered,
                        isSyncing = isSyncing,
                        isAdEnabled = isAdEnabled
                    )
                }
            }
            if (!hasNoData && !pageData.isLoading) {
                item {
                    TextButton(
                        onClick = { coroutineScope.launch { listState.animateScrollToItem(0) } },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.common_scroll_to_top)) }
                }
            }
        }
    } // Box
}

/** 오늘 내역 리스트에서 지출/수입을 통합 표현하기 위한 sealed interface */
sealed interface TodayItem {
    data class Expense(val expense: ExpenseEntity) : TodayItem
    data class Income(val income: IncomeEntity) : TodayItem
}

@Composable
private fun HomeSectionCard(horizontalPadding: Dp = 16.dp, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 16.dp)) {
            content()
        }
    }
}

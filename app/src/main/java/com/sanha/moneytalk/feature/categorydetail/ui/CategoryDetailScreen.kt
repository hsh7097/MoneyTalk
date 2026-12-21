package com.sanha.moneytalk.feature.categorydetail.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sanha.moneytalk.R
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import com.sanha.moneytalk.feature.transactionactions.ui.TransactionQuickActionDialog
import com.sanha.moneytalk.feature.transactionactions.ui.TransactionQuickActionViewModel
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.feature.review.ReviewPeriod
import com.sanha.moneytalk.feature.review.TransactionReviewSheet
import androidx.compose.ui.platform.LocalContext
import com.sanha.moneytalk.core.ui.component.BannerAdCompose
import com.sanha.moneytalk.core.ui.component.BannerAdIds
import com.sanha.moneytalk.feature.categorydetail.ui.model.CategoryDetailPageData
import com.sanha.moneytalk.feature.categorydetail.ui.model.CategoryTransactionItem
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditActivity
import com.sanha.moneytalk.core.ui.component.MonthKey
import com.sanha.moneytalk.core.ui.component.MonthPagerUtils
import com.sanha.moneytalk.core.ui.component.rememberMonthPagerPageCount
import com.sanha.moneytalk.core.ui.component.transaction.card.TransactionCardCompose
import com.sanha.moneytalk.core.ui.component.transaction.header.TransactionGroupHeaderCompose
import com.sanha.moneytalk.core.theme.FriendlyMoneyColors
import com.sanha.moneytalk.core.theme.moneyTalkColors
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.core.ui.component.tab.SegmentedTabInfo
import com.sanha.moneytalk.core.ui.component.tab.SegmentedTabRowCompose
import com.sanha.moneytalk.feature.categorydetail.ui.model.CategorySpendingTrendInfo
import com.sanha.moneytalk.feature.home.ui.component.SpendingTrendSection
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

/**
 * 카테고리 상세 화면 메인 Composable.
 *
 * 상단 TopBar(뒤로가기 + 카테고리명) + HorizontalPager(월별 차트 + 거래 목록).
 * 거래 아이템 탭 시 TransactionEditActivity로 이동.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryDetailScreen(
    onBack: () -> Unit,
    viewModel: CategoryDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val quickActions: TransactionQuickActionViewModel = hiltViewModel(key = "CategoryQuickActions")
    TransactionQuickActionDialog(quickActions)

    // HorizontalPager — Virtual Infinite Pager
    val initialPage = remember {
        MonthPagerUtils.yearMonthToPage(uiState.selectedYear, uiState.selectedMonth)
    }
    val pageCount = rememberMonthPagerPageCount(uiState.monthStartDay)
    val pagerState = rememberPagerState(
        initialPage = initialPage,
        pageCount = { pageCount }
    )
    val coroutineScope = rememberCoroutineScope()

    // ViewModel의 선택 월이 변경되면 Pager 위치 동기화
    LaunchedEffect(uiState.selectedYear, uiState.selectedMonth) {
        val selectedPage = MonthPagerUtils.yearMonthToPage(
            uiState.selectedYear, uiState.selectedMonth
        )
        if (pagerState.currentPage != selectedPage) {
            pagerState.scrollToPage(selectedPage)
        }
    }

    // 페이지 변경 시 ViewModel에 월 변경 통지
    LaunchedEffect(pagerState.currentPage) {
        val (year, month) = MonthPagerUtils.pageToYearMonth(pagerState.currentPage)
        viewModel.setMonth(year, month)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        // TopBar: 뒤로가기 + 카테고리 이모지 + 이름
        TopAppBar(
            title = {
                Text(
                    text = "${uiState.categoryEmoji} ${uiState.categoryDisplayName}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.action_back)
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                navigationIconContentColor = MaterialTheme.colorScheme.onSurface
            )
        )

        val isBannerAdEnabled by viewModel.isBannerAdEnabledFlow
            .collectAsStateWithLifecycle(initialValue = false)

        // HorizontalPager: 각 페이지 = 월별 콘텐츠
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f),
            beyondViewportPageCount = 1,
            key = { it }
        ) { page ->
            val (pageYear, pageMonth) = remember(page) {
                MonthPagerUtils.pageToYearMonth(page)
            }
            val pageData = uiState.pageCache[MonthKey(pageYear, pageMonth)]
                ?: CategoryDetailPageData()

            CategoryDetailPageContent(
                pageData = pageData,
                year = pageYear,
                month = pageMonth,
                monthStartDay = uiState.monthStartDay,
                categoryName = uiState.categoryDisplayName,
                sortOrder = uiState.sortOrder,
                onSortOrderChange = { viewModel.setSortOrder(it) },
                onPreviousMonth = {
                    coroutineScope.launch {
                        pagerState.animateScrollToPage(pagerState.currentPage - 1)
                    }
                },
                onNextMonth = {
                    coroutineScope.launch {
                        val target = pagerState.currentPage + 1
                        if (!MonthPagerUtils.isFutureMonth(target, uiState.monthStartDay)) {
                            pagerState.animateScrollToPage(target)
                        }
                    }
                },
                onExpenseLongClick = { quickActions.open(TransactionTarget.Expense(it.id)) },
                onExpenseSelected = { expense ->
                    TransactionEditActivity.open(context, expenseId = expense.id)
                }
            )
        }

        // 배너 광고 (RTDB reward_ad_enabled + 앱 진입 5회 이상)
        if (isBannerAdEnabled) {
            BannerAdCompose(adUnitId = BannerAdIds.CATEGORY_DETAIL)
        }
    }

}

/**
 * 카테고리 상세 페이지 콘텐츠 (월별).
 *
 * 월 네비게이션 + 누적 추이 차트 + 거래 목록.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CategoryDetailPageContent(
    pageData: CategoryDetailPageData,
    year: Int,
    month: Int,
    monthStartDay: Int,
    categoryName: String,
    sortOrder: CategorySortOrder = CategorySortOrder.DATE_DESC,
    onSortOrderChange: (CategorySortOrder) -> Unit = {},
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onExpenseSelected: (ExpenseEntity) -> Unit,
    onExpenseLongClick: (ExpenseEntity) -> Unit
) {
    if (pageData.isLoading) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
        return
    }

    var review by remember(year, month) { mutableStateOf<ReviewPeriod?>(null) }
    review?.let { TransactionReviewSheet(period = it, onDismiss = { review = null }) }
    val openRefund: (IncomeEntity) -> Unit = { review = ReviewPeriod.forRefund(it, monthStartDay) }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 월 네비게이션 헤더
        item(key = "month_header") {
            MonthNavigationHeader(
                year = year,
                month = month,
                monthStartDay = monthStartDay,
                periodLabel = pageData.periodLabel,
                onPreviousMonth = onPreviousMonth,
                onNextMonth = onNextMonth
            )
        }

        item(key = "summary") {
            CategoryDetailHeroCard(
                pageData = pageData,
                categoryName = categoryName
            )
        }

        // 누적 추이 차트
        item(key = "spending_trend") {
            val trendInfo = CategorySpendingTrendInfo.from(pageData, categoryName)
            if (trendInfo != null) {
                SpendingTrendSection(
                    info = trendInfo,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
        }

        // 거래 목록
        if (pageData.transactionItems.isEmpty() && pageData.monthlyExpense == 0) {
            item(key = "empty") {
                Spacer(modifier = Modifier.height(32.dp))
                Text(
                    text = stringResource(R.string.category_detail_empty, categoryName),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else {
            item(key = "list_header") {
                CategoryTransactionListHeader(
                    categoryName = categoryName,
                    sortOrder = sortOrder,
                    onSortOrderChange = onSortOrderChange
                )
            }

            val transactionItems = pageData.transactionItems
            val headerIndices = transactionItems.mapIndexedNotNull { index, item ->
                if (item is CategoryTransactionItem.Header) index else null
            }

            if (headerIndices.isEmpty()) {
                items(
                    items = transactionItems.filterIsInstance<CategoryTransactionItem.Entry>(),
                    key = { it.key }
                ) { item ->
                    CategoryTransactionRow(item, onExpenseSelected, onExpenseLongClick, openRefund)
                }
            } else {
                headerIndices.forEachIndexed { groupIndex, headerIndex ->
                    val header = transactionItems[headerIndex] as CategoryTransactionItem.Header
                    val end = headerIndices.getOrNull(groupIndex + 1) ?: transactionItems.size
                    stickyHeader(key = "header_$headerIndex") {
                        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                            TransactionGroupHeaderCompose(info = header)
                        }
                    }
                    items(
                        count = end - headerIndex - 1,
                        key = { (transactionItems[headerIndex + 1 + it] as CategoryTransactionItem.Entry).key }
                    ) { index ->
                        CategoryTransactionRow(
                            transactionItems[headerIndex + 1 + index] as CategoryTransactionItem.Entry,
                            onExpenseSelected, onExpenseLongClick, openRefund
                        )
                    }
                }
            }
        }

        // 하단 여백
        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun CategoryTransactionRow(
    item: CategoryTransactionItem.Entry,
    onExpenseSelected: (ExpenseEntity) -> Unit,
    onExpenseLongClick: (ExpenseEntity) -> Unit,
    onRefund: (IncomeEntity) -> Unit
) {
    when (item) {
        is CategoryTransactionItem.ExpenseItem -> TransactionCardCompose(
            info = item.cardInfo,
            onLongClick = { onExpenseLongClick(item.expense) },
            onClick = { onExpenseSelected(item.expense) }
        )
        is CategoryTransactionItem.RefundItem -> TransactionCardCompose(
            info = item.cardInfo,
            onClick = { onRefund(item.refund) }
        )
    }
}

@Composable
private fun CategoryDetailHeroCard(
    pageData: CategoryDetailPageData,
    categoryName: String
) {
    val numberFormat = remember { NumberFormat.getNumberInstance(Locale.KOREA) }
    val budget = pageData.categoryBudget
    val budgetStatus = when {
        budget == null || budget <= 0 -> stringResource(R.string.category_detail_budget_not_set)
        pageData.monthlyExpense <= budget -> stringResource(
            R.string.category_detail_budget_remaining,
            numberFormat.format(budget - pageData.monthlyExpense)
        )
        else -> stringResource(
            R.string.category_detail_budget_over,
            numberFormat.format(abs(budget - pageData.monthlyExpense))
        )
    }
    val budgetStatusColor = when {
        budget == null || budget <= 0 -> MaterialTheme.colorScheme.onSurfaceVariant
        pageData.monthlyExpense <= budget -> MaterialTheme.moneyTalkColors.income
        else -> MaterialTheme.colorScheme.error
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.category_detail_monthly_summary, categoryName),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(
                    R.string.common_won,
                    numberFormat.format(pageData.monthlyExpense)
                ),
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (pageData.linkedRefundAmount > 0) {
                    Text(
                        text = stringResource(
                            R.string.category_refund_summary,
                            numberFormat.format(pageData.monthlyExpense + pageData.linkedRefundAmount),
                            numberFormat.format(pageData.linkedRefundAmount)
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (pageData.periodLabel.isNotBlank()) {
                    Text(
                        text = pageData.periodLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = budgetStatus,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = budgetStatusColor
                )
            }
        }
    }
}

@Composable
private fun CategoryTransactionListHeader(
    categoryName: String,
    sortOrder: CategorySortOrder,
    onSortOrderChange: (CategorySortOrder) -> Unit
) {
    val selectedSurface = FriendlyMoneyColors.action
    val selectedContent = FriendlyMoneyColors.onAction
    val dateSortLabel = stringResource(R.string.category_sort_date)
    val amountSortLabel = stringResource(R.string.category_sort_amount)

    val sortTabs = remember(sortOrder, selectedSurface, selectedContent, dateSortLabel, amountSortLabel) {
        listOf(
            object : SegmentedTabInfo {
                override val label = dateSortLabel
                override val isSelected = sortOrder == CategorySortOrder.DATE_DESC
                override val selectedColor = selectedSurface
                override val selectedTextColor = selectedContent
            },
            object : SegmentedTabInfo {
                override val label = amountSortLabel
                override val isSelected = sortOrder == CategorySortOrder.AMOUNT_DESC
                override val selectedColor = selectedSurface
                override val selectedTextColor = selectedContent
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.category_detail_recent_transactions, categoryName),
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        SegmentedTabRowCompose(
            tabs = sortTabs,
            containerColor = FriendlyMoneyColors.controlSurface,
            onTabClick = { index ->
                val newOrder = when (index) {
                    0 -> CategorySortOrder.DATE_DESC
                    else -> CategorySortOrder.AMOUNT_DESC
                }
                onSortOrderChange(newOrder)
            }
        )
    }
}

/**
 * 월 네비게이션 헤더.
 * 좌우 화살표 + 년월 표시 + 기간 레이블.
 */
@Composable
private fun MonthNavigationHeader(
    year: Int,
    month: Int,
    monthStartDay: Int,
    periodLabel: String,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onPreviousMonth) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.home_previous_month),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = DateUtils.formatCustomYearMonth(year, month, monthStartDay),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (periodLabel.isNotBlank()) {
                Text(
                    text = periodLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }

        val (effYear, effMonth) = DateUtils.getEffectiveCurrentMonth(monthStartDay)
        val isCurrentMonth = year >= effYear && month >= effMonth
        IconButton(
            onClick = onNextMonth,
            enabled = !isCurrentMonth
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = stringResource(R.string.home_next_month),
                tint = if (isCurrentMonth) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
    }
}

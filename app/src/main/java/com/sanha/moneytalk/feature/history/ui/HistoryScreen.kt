package com.sanha.moneytalk.feature.history.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.activity.compose.BackHandler
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.refund.isRefund
import com.sanha.moneytalk.feature.review.ReviewPeriod
import com.sanha.moneytalk.feature.review.TransactionReviewSheet
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.sanha.moneytalk.R
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import com.sanha.moneytalk.feature.transactionactions.ui.TransactionQuickActionViewModel
import com.sanha.moneytalk.ScreenSyncUiState
import com.sanha.moneytalk.core.ui.coachmark.CoachMarkOverlay
import com.sanha.moneytalk.core.ui.coachmark.CoachMarkState
import com.sanha.moneytalk.core.ui.coachmark.CoachMarkTargetRegistry
import com.sanha.moneytalk.core.ui.coachmark.onboardingTarget
import com.sanha.moneytalk.core.ui.component.MonthKey
import com.sanha.moneytalk.core.ui.component.MonthPagerUtils
import com.sanha.moneytalk.core.ui.component.rememberMonthPagerPageCount
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import com.sanha.moneytalk.feature.transactionactions.model.SelectedTransaction
import com.sanha.moneytalk.feature.transactionactions.ui.BulkTransactionMenu
import com.sanha.moneytalk.feature.splitbill.ui.SelectablePaymentCard
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillListHost
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillSelection
import com.sanha.moneytalk.core.ui.component.transaction.header.TransactionGroupHeaderCompose
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.activity.ComponentActivity
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditActivity
import com.sanha.moneytalk.feature.transactionlist.ui.TransactionDetailFilter
import com.sanha.moneytalk.feature.transactionlist.ui.TransactionDetailListActivity
import com.sanha.moneytalk.MainViewModel
import com.sanha.moneytalk.core.ui.component.BannerAdCompose
import com.sanha.moneytalk.core.ui.component.BannerAdIds
import com.sanha.moneytalk.core.ui.component.cta.FullSyncCtaSection
import com.sanha.moneytalk.core.ui.component.cta.ImportDataCtaSection
import com.sanha.moneytalk.feature.history.ui.coachmark.historyCoachMarkSteps
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 탭 진입과 정산 기간 변경 시 최신 월에서 시작하고, 같은 기간의 화면 갱신에는 수동 탐색을 유지한다. */
@Composable
internal fun rememberHistoryPagerState(
    monthStartDay: Int,
    pageCount: Int,
    initialPage: Int = pageCount - 1,
    onMonthSelected: (Int, Int) -> Unit
): PagerState {
    // 일반 진입은 최신 기간, 진행 중인 선택을 복원할 때는 해당 거래가 있던 기간에서 시작한다.
    val pager = remember(monthStartDay, pageCount) {
        PagerState(currentPage = initialPage.coerceIn(0, pageCount - 1)) { pageCount }
    }
    LaunchedEffect(pager, pager.currentPage) {
        val (year, month) = MonthPagerUtils.pageToYearMonth(pager.currentPage)
        onMonthSelected(year, month)
    }
    return pager
}

/**
 * History 탭 메인 화면
 * 검색/필터/목록/달력 뷰 전환 + 다이얼로그 관리
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel = hiltViewModel(),
    onRequestSmsPermission: (onGranted: () -> Unit) -> Unit,
    filterCategory: String? = null,
    historyTabReClickEvent: kotlinx.coroutines.flow.SharedFlow<Unit>? = null
) {
    // 외부에서 전달된 카테고리 필터 적용 (홈 → 내역 이동 시, 일회성)
    var filterConsumed by remember { mutableStateOf(false) }
    LaunchedEffect(filterCategory) {
        if (filterCategory != null && !filterConsumed) {
            filterConsumed = true
            viewModel.applyFilter(
                sortOrder = SortOrder.DATE_DESC,
                showExpenses = true,
                showIncomes = true,
                category = filterCategory
            )
        }
    }

    val context = LocalContext.current
    val quickActions: TransactionQuickActionViewModel = hiltViewModel(key = "HistoryQuickActions")
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val selection = viewModel.splitBillSelection
    val currentPage = uiState.pageCache[MonthKey(uiState.selectedYear, uiState.selectedMonth)]
    HistoryPaymentSelectionMenu(quickActions, selection, currentPage)
    var reviewPeriod by remember(context) { mutableStateOf<ReviewPeriod?>(null) }
    BackHandler(enabled = uiState.isSearchMode && reviewPeriod == null && !selection.isActive) { viewModel.exitSearchMode() }
    reviewPeriod?.let { range ->
        TransactionReviewSheet(period = range, onDismiss = { reviewPeriod = null })
    }
    var viewMode by remember { mutableStateOf(ViewMode.LIST) }
    var headerResetGeneration by remember { mutableIntStateOf(0) }
    // showAddDialog 제거됨 — "+" 버튼은 TransactionEditActivity로 직접 이동

    // Activity-scoped MainViewModel (동기화/권한/광고 상태)
    val mainViewModel: MainViewModel = hiltViewModel(
        viewModelStoreOwner = context as ComponentActivity
    )
    val mainScreenUiState by mainViewModel.screenSyncUiState
        .collectAsStateWithLifecycle(initialValue = ScreenSyncUiState())

    val pageCount = rememberMonthPagerPageCount(uiState.monthStartDay)
    val pagerState = rememberHistoryPagerState(
        monthStartDay = uiState.monthStartDay,
        pageCount = pageCount,
        initialPage = if (selection.isActive) MonthPagerUtils.yearMonthToPage(
            uiState.selectedYear, uiState.selectedMonth
        ) else pageCount - 1,
        onMonthSelected = viewModel::setMonth
    )
    val coroutineScope = rememberCoroutineScope()

    // 내역 탭 재클릭 → 오늘(현재 커스텀 월) 페이지로 이동 + 필터 초기화
    LaunchedEffect(historyTabReClickEvent, pagerState) {
        historyTabReClickEvent?.collect {
            if (selection.isActive) return@collect
            headerResetGeneration += 1
            viewModel.resetFilters()
            val todayPage = pagerState.pageCount - 1
            if (pagerState.currentPage != todayPage) {
                pagerState.animateScrollToPage(todayPage)
            }
        }
    }

    // ===== 코치마크 (화면별 온보딩) =====
    val coachMarkRegistry = remember { CoachMarkTargetRegistry() }
    val coachMarkState = remember { CoachMarkState() }
    val allHistorySteps = remember { historyCoachMarkSteps() }
    val hasSeenHistoryOnboarding by viewModel.hasSeenScreenOnboardingFlow("history")
        .collectAsStateWithLifecycle(initialValue = true)

    LaunchedEffect(hasSeenHistoryOnboarding) {
        if (!hasSeenHistoryOnboarding) {
            delay(1000)
            val visibleSteps = allHistorySteps.filter { it.targetKey in coachMarkRegistry.targets }
            if (visibleSteps.isNotEmpty()) {
                coachMarkState.show(visibleSteps)
            }
        }
    }

    // 필터 BottomSheet 코치마크
    val hasSeenFilterOnboarding by viewModel.hasSeenScreenOnboardingFlow("history_filter")
        .collectAsStateWithLifecycle(initialValue = true)

    fun currentRows(keys: Set<com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget>?) =
        viewModel.uiState.value.let { latest ->
            latest.pageCache[MonthKey(latest.selectedYear, latest.selectedMonth)].selectedRows(keys)
        }
    SplitBillListHost(selection, validateForShare = viewModel::validateSplitBillForShare, applySplit = {
        quickActions.applySplit(selection, it, currentRows(selection.rows.keys), viewModel::refreshCurrentPages)
    }, selectionBar = {
        BulkTransactionMenu(selection, quickActions, visibleRows = ::currentRows, onReload = viewModel::refreshCurrentPages)
    }) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val isBannerAdEnabled by mainViewModel.adManager.isBannerAdEnabledFlow
            .collectAsStateWithLifecycle(initialValue = false)
        val isCreditRewardAdEnabled by mainViewModel.adManager.isCreditRewardAdEnabledFlow
            .collectAsStateWithLifecycle(initialValue = false)

        HistoryScrollLayout(
            resetKey = Triple(
                Triple(uiState.selectedYear, uiState.selectedMonth, uiState.monthStartDay),
                uiState.isSearchMode,
                headerResetGeneration
            ),
            scrollEnabled = !uiState.isSearchMode,
            modifier = Modifier.weight(1f),
            header = {
                if (!selection.isActive) Column {
                    // 검색 모드일 때 검색 바, 아니면 일반 헤더
                    if (uiState.isSearchMode) {
                        SearchBar(
                            query = uiState.searchQuery,
                            onQueryChange = { viewModel.search(it) },
                            onClose = { viewModel.exitSearchMode() }
                        )
                        val data = uiState.pageCache[MonthKey(uiState.selectedYear, uiState.selectedMonth)]
                        SearchSummary(
                            query = uiState.searchQuery,
                            count = data?.takeUnless { it.isLoading }?.let { it.expenses.size + it.incomes.size },
                            filtered = uiState.hasActiveFilter,
                            onQueryChange = viewModel::search
                        )
                    } else {
                        HistoryTitleBar(
                            onSearchClick = { viewModel.enterSearchMode() },
                            onAddClick = { TransactionEditActivity.open(context) }
                        )

                        // 기간 선택 및 지출/수입 요약
                        Box(modifier = Modifier.testTag("history_period_summary").onboardingTarget("history_period", coachMarkRegistry)) {
                            PeriodSummaryCard(
                                year = uiState.selectedYear,
                                month = uiState.selectedMonth,
                                monthStartDay = uiState.monthStartDay,
                                totalExpense = uiState.filteredExpenseTotal,
                                totalIncome = uiState.filteredIncomeTotal,
                                linkedAmount = uiState.pageCache[MonthKey(uiState.selectedYear, uiState.selectedMonth)]
                                    ?.refundLedger?.linkedAmount ?: 0,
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
                                }
                            )
                        }
                    }
                }
            },
            controls = {
                // 검색 모드에서는 필터/탭 숨기기 (달력 의미 없음)
                if (!uiState.isSearchMode && !selection.isActive) {
                    // 고정 도구: 목록/달력 + 필터와 전용 초기화
                    Box(modifier = Modifier.onboardingTarget("history_view_mode", coachMarkRegistry)) {
                        FilterTabRow(
                            currentMode = viewMode,
                            onModeChange = { viewMode = it },
                            sortOrder = uiState.sortOrder,
                            showExpenses = uiState.showExpenses,
                            showIncomes = uiState.showIncomes,
                            showTransfers = uiState.showTransfers,
                            selectedExpenseCategories = uiState.selectedExpenseCategories,
                            selectedIncomeCategories = uiState.selectedIncomeCategories,
                            selectedTransferCategories = uiState.selectedTransferCategories,
                            selectedCardNames = uiState.selectedCardNames,
                            availableCardNames = uiState.availableCardNames,
                            expenseCategories = uiState.expenseCategories,
                            incomeCategories = uiState.incomeCategories,
                            transferCategories = uiState.transferCategories,
                            fixedExpenseFilter = uiState.fixedExpenseFilter,
                            onApplyFilter = { sortOrder, showExp, showInc, showTransfer, expenseCategories, incomeCategories, transferCategories, cardNames, fixedFilter ->
                                viewModel.applyFilter(
                                    sortOrder = sortOrder,
                                    showExpenses = showExp,
                                    showIncomes = showInc,
                                    showTransfers = showTransfer,
                                    expenseCategories = expenseCategories,
                                    incomeCategories = incomeCategories,
                                    transferCategories = transferCategories,
                                    cardNames = cardNames,
                                    fixedExpenseFilter = fixedFilter
                                )
                            },
                            onResetFilter = { viewModel.resetFilters() },
                            hasSeenFilterOnboarding = hasSeenFilterOnboarding,
                            onFilterCoachMarkComplete = { viewModel.markScreenOnboardingSeen("history_filter") }
                        )
                    } // Box (history_view_mode)
                }
            }
        ) { restoreHeader ->
            // 콘텐츠 — HorizontalPager로 월별 페이징
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                key = { it },
                userScrollEnabled = !uiState.isSearchMode && !selection.isActive
            ) { page ->
                // 이 페이지의 (year, month) 계산
                val (pageYear, pageMonth) = remember(page) {
                    MonthPagerUtils.pageToYearMonth(page)
                }
                // pageCache에서 이 페이지의 데이터 읽기
                // 캐시 미적재 페이지는 isLoading=false로 처리하여 CTA 조건이 즉시 평가되도록 함
                val pageData = uiState.pageCache[MonthKey(pageYear, pageMonth)]
                    ?: HistoryPageData(isLoading = false)

                // CTA 판별용: 현재 실효 월 여부
                val (effYearCta, effMonthCta) = com.sanha.moneytalk.core.util.DateUtils.getEffectiveCurrentMonth(uiState.monthStartDay)
                val isCurrentMonth = pageYear == effYearCta && pageMonth == effMonthCta
                val currentMonthSyncLabel = stringResource(R.string.home_current_month_sync_label)
                val syncMonthLabelFormat = stringResource(R.string.home_sync_month_label_format)
                val pageMonthLabel = if (isCurrentMonth) {
                    currentMonthSyncLabel
                } else {
                    String.format(syncMonthLabelFormat, pageMonth)
                }

                when {
                    viewMode == ViewMode.LIST || uiState.isSearchMode -> {
                        TransactionListView(
                            items = pageData.transactionListItems,
                            splitBillSelection = selection,
                            isLoading = pageData.isLoading,
                            showExpenses = uiState.showExpenses,
                            showIncomes = uiState.showIncomes,
                            hasActiveFilter = uiState.hasActiveFilter,
                            hasSearchQuery = uiState.searchQuery.isNotBlank(),
                            isCurrentMonth = isCurrentMonth,
                            isMonthSynced = mainViewModel.isMonthSynced(pageYear, pageMonth),
                            isPartiallyCovered = mainViewModel.isPagePartiallyCovered(pageYear, pageMonth),
                            hasSmsPermission = mainScreenUiState.hasSmsPermission,
                            monthLabel = pageMonthLabel,
                            isAdEnabled = isCreditRewardAdEnabled,
                            onImportData = {
                                onRequestSmsPermission {
                                    mainViewModel.syncMonthData(pageYear, pageMonth)
                                }
                            },
                            onRequestFullSync = {
                                if (isCurrentMonth) {
                                    // 현재월 → 현재 페이지 구간을 다시 동기화
                                    onRequestSmsPermission {
                                        mainViewModel.syncMonthData(pageYear, pageMonth)
                                    }
                                } else {
                                    onRequestSmsPermission {
                                        mainViewModel.requestMonthSync(pageYear, pageMonth)
                                    }
                                }
                            },
                            onRefund = { refund ->
                                reviewPeriod = ReviewPeriod.forRefund(refund, uiState.monthStartDay)
                            },
                            onTransactionLongClick = quickActions::open,
                            onScrollToTop = restoreHeader,
                            scrollResetKey = Triple(
                                Triple(
                                    uiState.selectedExpenseCategories,
                                    uiState.selectedIncomeCategories,
                                    uiState.selectedTransferCategories
                                ),
                                uiState.sortOrder,
                                pageYear to pageMonth
                            )
                        )
                    }

                    viewMode == ViewMode.CALENDAR -> {
                        BillingCycleCalendarView(
                            year = pageYear,
                            month = pageMonth,
                            monthStartDay = uiState.monthStartDay,
                            dailyTotals = pageData.dailyTotals,
                            dailyIncomeTotals = pageData.dailyIncomeTotals,
                            onDateClick = { date ->
                                TransactionDetailListActivity.open(
                                    context,
                                    date,
                                    TransactionDetailFilter(
                                        sortOrder = uiState.sortOrder,
                                        showExpenses = uiState.showExpenses,
                                        showIncomes = uiState.showIncomes,
                                        showTransfers = uiState.showTransfers,
                                        expenseCategories = uiState.selectedExpenseCategories,
                                        incomeCategories = uiState.selectedIncomeCategories,
                                        transferCategories = uiState.selectedTransferCategories,
                                        cardNames = uiState.selectedCardNames,
                                        fixedExpenseFilter = uiState.fixedExpenseFilter
                                    )
                                )
                            }
                        )
                    }
                }
            }
        }

        // 배너 광고 (RTDB reward_ad_enabled + 앱 진입 5회 이상)
        if (isBannerAdEnabled && !selection.isActive) {
            BannerAdCompose(adUnitId = BannerAdIds.HISTORY)
        }
    } // Column

    if (!selection.isActive) CoachMarkOverlay(
        state = coachMarkState,
        targetRegistry = coachMarkRegistry,
        onComplete = { viewModel.markScreenOnboardingSeen("history") }
    )
    } // SplitBillListHost

    uiState.selectedIncome?.let { income ->
        IncomeDetailDialog(
            income = income,
            onDismiss = { viewModel.onIntent(HistoryIntent.DismissDialog) },
            onDelete = { viewModel.onIntent(HistoryIntent.DeleteIncome(income)) },
            onMemoChange = { memo ->
                viewModel.onIntent(HistoryIntent.UpdateIncomeMemo(income.id, memo))
            }
        )
    }

    // AddExpenseDialog 제거됨 — TransactionEditActivity로 대체

    // 동기화/광고 다이얼로그는 Activity 레벨(MoneyTalkApp)에서 전역 관리
}

enum class ViewMode {
    LIST, CALENDAR
}

/**
 * 통합 거래 목록 뷰
 * ViewModel에서 가공된 TransactionListItem 리스트를 순수 렌더링만 담당
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TransactionListView(
    items: List<TransactionListItem>,
    isLoading: Boolean,
    showExpenses: Boolean = true,
    showIncomes: Boolean = true,
    hasActiveFilter: Boolean = false,
    hasSearchQuery: Boolean = false,
    isCurrentMonth: Boolean = true,
    isMonthSynced: Boolean = false,
    isPartiallyCovered: Boolean = false,
    hasSmsPermission: Boolean = true,
    monthLabel: String = "",
    isAdEnabled: Boolean = true,
    onImportData: () -> Unit = {},
    onRequestFullSync: () -> Unit = {},
    scrollResetKey: Any? = null,
    onTransactionLongClick: ((TransactionTarget) -> Unit)? = null,
    onRefund: ((IncomeEntity) -> Unit)? = null,
    splitBillSelection: SplitBillSelection? = null,
    onScrollToTop: () -> Unit = {}
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    // 필터/월 변경 시에만 최상단 스크롤 (DB emit에는 반응하지 않음)
    LaunchedEffect(scrollResetKey) {
        listState.scrollToItem(0)
    }

    val showScrollToTop by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 ||
                    (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset > 200)
        }
    }

    if (isLoading) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
        return
    }

    val allowSyncActions = splitBillSelection?.isActive != true
    if (items.isEmpty()) {
        // 데이터 가져오기 CTA:
        // 현재월 + 필터 없음 + (권한 없음 또는 아직 해당 월 전체 확인 전)
        val showImportCta = allowSyncActions && isCurrentMonth &&
                !hasActiveFilter &&
                !hasSearchQuery &&
                (!hasSmsPermission || !isMonthSynced)
        // 월별 데이터 CTA: 과거 월 + 미동기화 + 필터 없음
        val showFullSyncCta = allowSyncActions && !isCurrentMonth && !isMonthSynced && !hasActiveFilter && !hasSearchQuery
        if (showImportCta || showFullSyncCta) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "empty_state_cta") {
                    if (showImportCta) {
                        ImportDataCtaSection(
                            onImportData = onImportData
                        )
                    } else {
                        FullSyncCtaSection(
                            onRequestFullSync = onRequestFullSync,
                            monthLabel = monthLabel,
                            isAdEnabled = isAdEnabled
                        )
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val isIncomeOnly = !showExpenses && showIncomes
                    val emptyMessageRes = when {
                        hasSearchQuery -> R.string.history_no_search_results
                        hasActiveFilter -> R.string.history_no_filtered
                        isIncomeOnly -> R.string.history_no_income
                        else -> R.string.history_no_expense
                    }
                    Text(
                        text = if (hasSearchQuery || hasActiveFilter) "🔍" else if (isIncomeOnly) "💰" else "📭",
                        style = MaterialTheme.typography.displayLarge
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(emptyMessageRes),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    if (hasSearchQuery) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.history_no_search_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 현재월 + 권한 없음 → 데이터 가져오기 CTA (데이터 있어도 표시)
            val showCurrentMonthImportCta = allowSyncActions && isCurrentMonth && !hasSmsPermission && !hasSearchQuery && !hasActiveFilter

            if (showCurrentMonthImportCta) {
                item(key = "import_cta") {
                    ImportDataCtaSection(
                        onImportData = onImportData
                    )
                }
            }

            // 부분 데이터 안내 CTA (데이터 있지만 일부 기간 누락)
            if (
                allowSyncActions && !showCurrentMonthImportCta && !hasSearchQuery && !hasActiveFilter &&
                !isCurrentMonth &&
                !isMonthSynced
            ) {
                item(key = "partial_cta") {
                    FullSyncCtaSection(
                        onRequestFullSync = onRequestFullSync,
                        monthLabel = monthLabel,
                        isPartial = isPartiallyCovered,
                        isAdEnabled = !isCurrentMonth && isAdEnabled
                    )
                }
            }

            // Sticky 헤더: 그룹 헤더를 상단에 고정하여 스크롤 시에도 날짜 확인 가능
            val headerIndices = items.mapIndexedNotNull { index, item ->
                if (item is TransactionListItem.Header) index else null
            }

            headerIndices.forEachIndexed { groupIdx, headerIdx ->
                val header = items[headerIdx] as TransactionListItem.Header
                val nextHeaderIdx = headerIndices.getOrNull(groupIdx + 1) ?: items.size
                val childStart = headerIdx + 1
                val childCount = nextHeaderIdx - childStart

                stickyHeader(key = "header_$headerIdx") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        TransactionGroupHeaderCompose(info = header)
                    }
                }

                items(
                    count = childCount,
                    key = { childIdx ->
                        val actualIdx = childStart + childIdx
                        when (val item = items[actualIdx]) {
                            is TransactionListItem.ExpenseItem -> "expense_${item.expense.id}"
                            is TransactionListItem.IncomeItem -> "income_${item.income.id}"
                            else -> "item_$actualIdx"
                        }
                    }
                ) { childIdx ->
                    val actualIdx = childStart + childIdx
                    when (val item = items[actualIdx]) {
                        is TransactionListItem.ExpenseItem -> {
                            SelectablePaymentCard(
                                source = SelectedTransaction.Expense(item.expense),
                                selection = splitBillSelection,
                                info = item.cardInfo,
                                onLongClick = onTransactionLongClick?.let { open ->
                                    { open(TransactionTarget.Expense(item.expense.id)) }
                                },
                                onClick = {
                                    TransactionEditActivity.open(context, expenseId = item.expense.id)
                                }
                            )
                        }

                        is TransactionListItem.IncomeItem -> {
                            SelectablePaymentCard(
                                source = SelectedTransaction.Income(item.income),
                                selection = splitBillSelection,
                                info = item.cardInfo,
                                onLongClick = onTransactionLongClick?.let { open ->
                                    { open(TransactionTarget.Income(item.income.id)) }
                                },
                                onClick = {
                                    if (item.income.isRefund && onRefund != null) onRefund(item.income)
                                    else TransactionEditActivity.open(context, incomeId = item.income.id)
                                }
                            )
                        }

                        else -> { /* Header — already rendered as stickyHeader */ }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }

        // Scroll to Top FAB
        AnimatedVisibility(
            visible = showScrollToTop,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        ) {
            SmallFloatingActionButton(
                onClick = {
                    coroutineScope.launch {
                        listState.animateScrollToItem(0)
                        onScrollToTop()
                    }
                },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 4.dp,
                    pressedElevation = 8.dp
                )
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_arrow_up),
                    contentDescription = stringResource(R.string.common_scroll_to_top),
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

package com.sanha.moneytalk.feature.home.ui

import com.sanha.moneytalk.core.transfer.OwnTransferMatcher
import com.sanha.moneytalk.core.transfer.OwnTransferService
import com.sanha.moneytalk.core.util.MoneyTalkLogger
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.dao.CategorySum
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.database.entity.isIncludedInExpenseStats
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.ui.ClassificationState
import com.sanha.moneytalk.core.ui.component.MonthKey
import com.sanha.moneytalk.core.ui.component.MonthPagerUtils
import com.sanha.moneytalk.core.sms.DeletedSmsTracker
import com.sanha.moneytalk.core.util.CumulativeChartDataBuilder
import com.sanha.moneytalk.core.database.entity.isIncludedInTransferIncomeStats
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.core.refund.earnedIncome
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.feature.home.data.CategoryClassifierService
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import java.time.Instant
import java.time.ZoneId
import com.sanha.moneytalk.feature.home.briefing.BriefingExpense
import com.sanha.moneytalk.feature.home.briefing.SpendingBriefingCalculator
import com.sanha.moneytalk.feature.home.recurring.RecurringExpenseForecastCalculator
import com.sanha.moneytalk.feature.home.recurring.RecurringSuggestionRepository
import com.sanha.moneytalk.feature.home.recurring.FixedReviewController
import com.sanha.moneytalk.feature.home.recurring.FixedReviewAction

/**
 * 홈 화면 ViewModel
 *
 * 홈 화면의 월간 지출 현황, 카테고리별 지출, 최근 지출 내역을 관리합니다.
 * SMS 동기화는 Activity-scoped MainViewModel에서 처리합니다.
 *
 * 주요 기능:
 * - 월별 수입/지출/잔여 예산 표시 (페이지별 독립 캐시)
 * - 카테고리별 지출 합계 표시
 * - 기기 내 지출 브리핑과 고정 결제 예상
 * - Pull-to-Refresh 지원
 * - 카테고리 수동 변경
 */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val recurringRepository: RecurringSuggestionRepository,
    val fixedReview: FixedReviewController,
    private val transfers: OwnTransferService,
    private val categoryClassifierService: CategoryClassifierService,
    private val classificationState: ClassificationState,
    private val settingsDataStore: SettingsDataStore,
    private val dataRefreshEvent: DataRefreshEvent,
    private val smsExclusionRepository: com.sanha.moneytalk.core.database.SmsExclusionRepository,
    private val ownedCardRepository: OwnedCardRepository,
    private val budgetDao: com.sanha.moneytalk.core.database.dao.BudgetDao
) : ViewModel() {

    companion object {

        /** 기본 조회 기간 (1년, 밀리초) */
        private const val ONE_YEAR_MILLIS = 365L * 24 * 60 * 60 * 1000

        /** 카테고리 분류 최대 반복 횟수 */
        private const val MAX_CLASSIFICATION_ROUNDS = 3

        /** 페이지 캐시 최대 허용 범위 (현재 월 ± 이 값) */
        private const val PAGE_CACHE_RANGE = 2
    }

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    /** 페이지별 로드 Job 관리 (월별 독립 취소) */
    private val pageLoadJobs = mutableMapOf<MonthKey, Job>()

    private var lastForegroundDate = java.time.LocalDate.now()

    init {
        loadSettings()
        observeDataRefreshEvents()
        viewModelScope.launch(Dispatchers.IO) {
            fixedReview.observe(uiState.map { state ->
                state.pageCache[MonthKey(state.selectedYear, state.selectedMonth)]?.recurringSuggestions.orEmpty()
            })
        }
    }

    fun reviewFixed(action: FixedReviewAction) {
        viewModelScope.launch(Dispatchers.IO) { fixedReview.dispatch(action) }
    }

    // ========== 페이지 캐시 관리 ==========

    /** 특정 월의 페이지 캐시 업데이트 */
    private fun updatePageCache(key: MonthKey, data: HomePageData) {
        _uiState.update { state ->
            state.copy(pageCache = state.pageCache + (key to data))
        }
    }

    /** 현재 월 ± PAGE_CACHE_RANGE 밖의 캐시 + Job 정리 */
    private fun evictDistantCache(year: Int, month: Int) {
        val currentTotal = year * 12 + month
        // 범위 밖 Job 취소
        val evictKeys = pageLoadJobs.keys.filter { key ->
            kotlin.math.abs(key.year * 12 + key.month - currentTotal) > PAGE_CACHE_RANGE
        }
        evictKeys.forEach { key ->
            pageLoadJobs.remove(key)?.cancel()
        }
        _uiState.update { state ->
            val filtered = state.pageCache.filter { (key, _) ->
                val keyTotal = key.year * 12 + key.month
                kotlin.math.abs(keyTotal - currentTotal) <= PAGE_CACHE_RANGE
            }
            state.copy(pageCache = filtered)
        }
    }

    /** 전체 페이지 캐시 클리어 */
    private fun clearAllPageCache() {
        pageLoadJobs.values.forEach { it.cancel() }
        pageLoadJobs.clear()
        _uiState.update { it.copy(pageCache = emptyMap()) }
    }

    /**
     * 현재 + 인접 페이지 데이터 새로고침 (캐시를 비우지 않고 덮어쓰기).
     * 백그라운드 데이터 변경 시 스크롤 위치를 유지하면서 데이터만 갱신.
     */
    private fun refreshCurrentPages() {
        val state = _uiState.value
        val year = state.selectedYear
        val month = state.selectedMonth

        loadPageData(year, month, forceReload = true)
        val (prevY, prevM) = MonthPagerUtils.adjacentMonth(year, month, -1)
        loadPageData(prevY, prevM, forceReload = true)
        val (nextY, nextM) = MonthPagerUtils.adjacentMonth(year, month, +1)
        if (!MonthPagerUtils.isFutureYearMonth(nextY, nextM, state.monthStartDay)) {
            loadPageData(nextY, nextM, forceReload = true)
        }
    }

    /** 현재 + 인접 월 데이터 로드 (공통 진입점) */
    private fun loadCurrentAndAdjacentPages() {
        val state = _uiState.value
        val year = state.selectedYear
        val month = state.selectedMonth

        loadPageData(year, month)
        val (prevY, prevM) = MonthPagerUtils.adjacentMonth(year, month, -1)
        loadPageData(prevY, prevM)
        val (nextY, nextM) = MonthPagerUtils.adjacentMonth(year, month, +1)
        if (!MonthPagerUtils.isFutureYearMonth(nextY, nextM, state.monthStartDay)) {
            loadPageData(nextY, nextM)
        }
        evictDistantCache(year, month)
    }

    // ========== 전역 이벤트 처리 ==========

    /**
     * 전역 데이터 새로고침 이벤트 구독
     * 설정에서 전체 삭제 등의 이벤트 발생 시 홈 화면 데이터를 새로고침
     */
    private fun observeDataRefreshEvents() {
        viewModelScope.launch {
            dataRefreshEvent.refreshEvent.collect { event ->
                when (event) {
                    DataRefreshEvent.RefreshType.ALL_DATA_DELETED -> {
                        clearAllPageCache()
                        loadSettings()
                    }

                    DataRefreshEvent.RefreshType.CATEGORY_UPDATED,
                    DataRefreshEvent.RefreshType.OWNED_CARD_UPDATED -> {
                        refreshCurrentPages()
                    }

                    DataRefreshEvent.RefreshType.TRANSACTION_ADDED -> {
                        refreshCurrentPages()
                    }

                    else -> { /* SMS_RECEIVED 등은 MainViewModel에서 처리 */ }
                }
            }
        }
    }

    /**
     * 설정 로드 및 월 시작일 변경 감지
     * 월 시작일이 변경되면 자동으로 홈 데이터를 다시 로드합니다.
     */
    private fun loadSettings() {
        var isFirstEmit = true
        viewModelScope.launch {
            settingsDataStore.monthStartDayFlow
                .distinctUntilChanged()
                .collect { monthStartDay ->
                    if (isFirstEmit) {
                        // 최초: 커스텀 시작일 기준 실효 월로 selectedYear/selectedMonth 설정
                        val (year, month) = DateUtils.getEffectiveCurrentMonth(monthStartDay)
                        _uiState.update {
                            it.copy(
                                monthStartDay = monthStartDay,
                                selectedYear = year,
                                selectedMonth = month
                            )
                        }
                        isFirstEmit = false
                    } else {
                        // 이후: monthStartDay만 갱신 (사용자가 보고 있는 월은 유지)
                        _uiState.update {
                            it.copy(monthStartDay = monthStartDay)
                        }
                        // coverage 도입 전 저장된 syncedMonths fallback은
                        // 시작일이 바뀌면 stale 해질 수 있으므로 정리한다.
                        settingsDataStore.resetSyncedMonths()
                    }
                    clearAllPageCache()
                    loadCurrentAndAdjacentPages()
                }
        }
    }

    // ========== 페이지별 데이터 로드 ==========

    /**
     * 특정 월의 페이지 데이터 로드
     * 해당 월의 수입, 지출, 카테고리별 합계, 오늘 내역을 조회하여 pageCache에 저장.
     * @param year 대상 연도
     * @param month 대상 월
     */
    private fun loadPageData(
        year: Int,
        month: Int,
        forceReload: Boolean = false
    ) {
        val key = MonthKey(year, month)
        if (!forceReload) {
            // 이미 로드 완료된 캐시가 있으면 스킵 (스와이프 시 불필요한 재로드 방지)
            val existing = _uiState.value.pageCache[key]
            if (existing != null && !existing.isLoading) return
        }

        pageLoadJobs[key]?.cancel()
        pageLoadJobs[key] = viewModelScope.launch {
            // forceReload가 아니고 캐시에 없으면 로딩 상태로 초기화
            if (!forceReload && _uiState.value.pageCache[key] == null) {
                updatePageCache(key, HomePageData(isLoading = true))
            }

            try {
                val state = _uiState.value
                val (monthStart, monthEnd) = DateUtils.getCustomMonthPeriod(
                    year, month, state.monthStartDay
                )
                val periodLabel = DateUtils.formatCustomMonthPeriod(
                    year, month, state.monthStartDay
                )

                val visible = withContext(Dispatchers.IO) {
                    VisibleTransactions.load(smsExclusionRepository, ownedCardRepository)
                }
                val todayStart = DateUtils.getTodayStartTimestamp()
                val todayEnd = DateUtils.getTodayEndTimestamp()
                // 비교 기간에도 해당 환불일에 연결된 금액만 차감한다.
                val loadFilteredExpenses: suspend (Long, Long) -> List<ExpenseEntity> = { start, end ->
                    val rows = expenseRepository.getExpensesByDateRangeOnce(start, end)
                    val refunds = visible.incomes(incomeRepository.refundsInPeriod(start, end))
                    visible.expenses(rows).filter { it.isIncludedInExpenseStats() } +
                        incomeRepository.refundLedger(refunds, visible::expenses).adjustments()
                }

                // 전월 동일 기간 지출 조회
                val now = System.currentTimeMillis()
                val referencePoint = if (now in monthStart..monthEnd) now else monthEnd
                val elapsedDays = ((referencePoint - monthStart) / (24L * 60 * 60 * 1000)).toInt()
                val prevYear = if (month == 1) year - 1 else year
                val prevMonth = if (month == 1) 12 else month - 1
                val (lastMonthStart, lastMonthEnd) = DateUtils.getCustomMonthPeriod(
                    prevYear, prevMonth, state.monthStartDay
                )
                val lastMonthSamePoint = HomeComparisonPeriod.endOfElapsedDay(
                    periodStart = lastMonthStart,
                    periodEnd = lastMonthEnd,
                    elapsedDays = elapsedDays
                )
                val fullLastMonthExpenses = withContext(Dispatchers.IO) {
                    loadFilteredExpenses(lastMonthStart, lastMonthEnd)
                }
                val filteredLastMonthExpense = fullLastMonthExpenses
                    .filter { it.dateTime <= lastMonthSamePoint }.sumOf { it.spendingAmount }

                // 비교 기간 레이블 생성
                val dateFormat = java.text.SimpleDateFormat("M/d", java.util.Locale.KOREA)
                val comparisonLabel = "${dateFormat.format(java.util.Date(lastMonthStart))} ~ ${dateFormat.format(java.util.Date(lastMonthSamePoint))}"

                // ── 누적 지출 차트 데이터 (1회성) ──
                val daysInMonth = ((monthEnd - monthStart) / (24L * 60 * 60 * 1000)).toInt() + 1
                // +1: points[0]=0원 시작점이므로 1일=index1, 2일=index2, ...
                val todayDayIndex = if (now in monthStart..monthEnd) {
                    ((now - monthStart) / (24L * 60 * 60 * 1000)).toInt() + 1
                } else -1

                val lastMonthDaysInMonth = ((lastMonthEnd - lastMonthStart) / (24L * 60 * 60 * 1000)).toInt() + 1
                val lastMonthCumulative = CumulativeChartDataBuilder.buildDailyCumulative(
                    fullLastMonthExpenses,
                    lastMonthStart,
                    lastMonthDaysInMonth
                )

                val avgThreeMonthCumulative = withContext(Dispatchers.IO) {
                    CumulativeChartDataBuilder.buildAvgNMonthCumulative(
                        3, year, month, state.monthStartDay, daysInMonth, loadFilteredExpenses
                    )
                }
                val avgSixMonthCumulative = withContext(Dispatchers.IO) {
                    CumulativeChartDataBuilder.buildAvgNMonthCumulative(
                        6, year, month, state.monthStartDay, daysInMonth, loadFilteredExpenses
                    )
                }

                // 예산 로드 (전체 + 카테고리별 예산을 일괄 조회, "default"로 모든 월 공통)
                val allBudgets = withContext(Dispatchers.IO) {
                    budgetDao.migrateToDefault()
                    budgetDao.getBudgetsByMonthOnce("default")
                }
                val monthlyBudgetValue = allBudgets.find { it.category == "전체" }?.monthlyLimit
                val categoryBudgetsMap = allBudgets
                    .filter { it.category != "전체" }
                    .associate { it.category to it.monthlyLimit }

                // 1회성 데이터를 먼저 캐시에 저장 (Flow 수집 전)
                // 기존 캐시가 있으면 isLoading 유지 (깜빡임 방지)
                val existingData = _uiState.value.pageCache[key]
                val basePage = (existingData ?: HomePageData()).copy(
                    periodLabel = periodLabel,
                    lastMonthExpense = filteredLastMonthExpense,
                    comparisonPeriodLabel = comparisonLabel,
                    lastMonthDailyCumulative = lastMonthCumulative.takeIf {
                        fullLastMonthExpenses.any { it.dateTime <= lastMonthSamePoint }
                    }.orEmpty(),
                    avgThreeMonthDailyCumulative = avgThreeMonthCumulative,
                    avgSixMonthDailyCumulative = avgSixMonthCumulative,
                    monthlyBudget = monthlyBudgetValue,
                    categoryBudgets = categoryBudgetsMap,
                    daysInMonth = daysInMonth,
                    todayDayIndex = todayDayIndex
                )
                updatePageCache(key, basePage)

                // 지출과 수입을 함께 관찰해 환불 연결과 오늘의 거래를 즉시 갱신한다.
                val zoneId = ZoneId.systemDefault()
                val periodStartDate = Instant.ofEpochMilli(monthStart).atZone(zoneId).toLocalDate()
                val periodEndDate = Instant.ofEpochMilli(monthEnd).atZone(zoneId).toLocalDate()
                val isCurrentPeriod = now in monthStart..monthEnd
                // 현재 월은 과거 반복 결제와 월 경계를 넘는 7일 비교도 같은 Room Flow로 갱신한다.
                val previousStartDate = Instant.ofEpochMilli(lastMonthStart).atZone(zoneId).toLocalDate()
                val observationStart = if (isCurrentPeriod) {
                    // 지난 회계월 첫 결제도 앞선 고정 내역과 같은 조건으로 대조한다.
                    previousStartDate.withDayOfMonth(1).minusMonths(3)
                        .atStartOfDay(zoneId).toInstant().toEpochMilli()
                } else monthStart

                val margin = OwnTransferMatcher.DATE_MARGIN_MS
                val period = monthStart..monthEnd
                val window = monthStart - margin..monthEnd + margin
                combine(
                    expenseRepository.getExpensesByDateRange(minOf(observationStart, window.first), window.last),
                    incomeRepository.getIncomesByDateRange(window.first, window.last),
                    transfers.observeDismissed()
                ) { allExpenses, allIncomes, dismissed ->
                    val rows = visible.expenses(allExpenses)
                    val deposits = visible.incomes(allIncomes)
                    val review = transfers.review(rows.filter { it.dateTime in window }, deposits, period, dismissed)
                    val visibleHistory = rows.filter { it.dateTime in observationStart..monthEnd }
                    val expenses = visibleHistory.filter { it.dateTime in period }
                    val incomes = deposits.filter { it.dateTime in period }
                    val ledger = incomeRepository.refundLedger(incomes, visible::expenses)
                    val grossExpenses = expenses.filter { it.isIncludedInExpenseStats() }
                    val statsExpenses = grossExpenses + ledger.adjustments()
                    val totalExpense = statsExpenses.sumOf { it.spendingAmount }
                    val todayExpenses = expenses.filter { it.dateTime in todayStart..todayEnd }
                    val todayIncomes = incomes.filter { it.dateTime in todayStart..todayEnd }
                    val categories = statsExpenses
                        .groupBy { expense ->
                            val cat = Category.fromDisplayName(expense.category)
                            // 카테고리별 화면은 실제 저장된 leaf 카테고리 기준으로 분리한다.
                            if (cat == Category.ETC && expense.category != Category.ETC.displayName) {
                                expense.category
                            } else {
                                cat.displayName
                            }
                        }
                        .map { (category, items) ->
                            CategorySum(category = category, total = items.sumOf { it.spendingAmount })
                        }
                        .sortedByDescending { it.total }

                    // 이번 달 일별 누적 지출 계산
                    val dailyCumulative = CumulativeChartDataBuilder.buildDailyCumulative(statsExpenses, monthStart, daysInMonth)

                    val observedAt = Instant.now()
                    val forecast = if (isCurrentPeriod) {
                        RecurringExpenseForecastCalculator.calculate(
                            visibleHistory, observedAt, zoneId, periodStartDate..periodEndDate,
                            previousStart = previousStartDate
                        )
                    } else null
                    val suggestions = if (forecast != null) {
                        val matched = forecast.period.paid.filter { it.matchedFrom != null }.map { it.sourceExpenseId }
                        recurringRepository.candidates(visibleHistory, observedAt, zoneId)
                            .filterNot { it.latest.id in matched }
                    } else emptyList()

                    // 현재 캐시의 1회성 데이터를 유지하면서 지출 데이터 업데이트
                    basePage.copy(
                        isLoading = false,
                        monthlyExpense = totalExpense,
                        grossExpense = grossExpenses.sumOf { it.amount },
                        refundLedger = ledger,
                        transferCandidates = review.pendingCount,
                        linkedTransfers = review.linked.size,
                        hasTransferReview = !review.isEmpty,
                        returnedByPurchase = incomeRepository.returnedByPurchase(todayExpenses, visible::incomes),
                        monthlyIncome = incomes.earnedIncome() +
                            expenses.filter { it.isIncludedInTransferIncomeStats() }.sumOf { it.amount },
                        todayExpense = statsExpenses.filter { it.dateTime in todayStart..todayEnd }.sumOf { it.spendingAmount },
                        todayExpenseCount = todayExpenses.size + todayIncomes.size,
                        todayExpenses = todayExpenses.sortedByDescending { it.dateTime },
                        todayIncomes = todayIncomes.sortedByDescending { it.dateTime },
                        categoryExpenses = categories,
                        recentExpenses = expenses.sortedByDescending { e -> e.dateTime },
                        dailyCumulativeExpenses = dailyCumulative,
                        spendingBriefing = SpendingBriefingCalculator.calculate(
                            expenses = visibleHistory.filter { it.isIncludedInExpenseStats() }.map {
                                BriefingExpense(it.spendingAmount.toLong(), it.category, it.dateTime, isFixed = it.isFixed)
                            },
                            periodStart = periodStartDate,
                            periodEndInclusive = periodEndDate,
                            now = Instant.now(),
                            zoneId = zoneId,
                            monthlyBudget = monthlyBudgetValue?.toLong()
                        ),
                        recurringSuggestions = suggestions,
                        recurringForecast = forecast
                    )
                }.flowOn(Dispatchers.Default).collect { updatePageCache(key, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updatePageCache(key, (_uiState.value.pageCache[key] ?: HomePageData())
                    .copy(isLoading = false))
                _uiState.update { it.copy(errorMessage = e.message) }
            }
        }
    }

    /** 앱을 다음 날 다시 열면 남은 날짜와 예상 결제일을 갱신한다. */
    fun refreshForDateChange() {
        val today = java.time.LocalDate.now()
        if (today != lastForegroundDate) {
            lastForegroundDate = today
            // 인접 월 밖에 남아 있는 현재 월 캐시도 이전 날짜의 예상을 보관할 수 있다.
            clearAllPageCache()
            loadCurrentAndAdjacentPages()
        }
    }

    // ========== 월 이동 ==========

    /** 이전 월로 이동 */
    fun previousMonth() {
        val state = _uiState.value
        var newYear = state.selectedYear
        var newMonth = state.selectedMonth - 1
        if (newMonth < 1) {
            newMonth = 12
            newYear -= 1
        }
        _uiState.update { it.copy(selectedYear = newYear, selectedMonth = newMonth) }
        loadCurrentAndAdjacentPages()
    }

    /** 다음 월로 이동 (현재 실효 월 이후로는 이동 불가) */
    fun nextMonth() {
        val state = _uiState.value
        val (effectiveYear, effectiveMonth) = DateUtils.getEffectiveCurrentMonth(state.monthStartDay)
        if (state.selectedYear >= effectiveYear && state.selectedMonth >= effectiveMonth) return

        var newYear = state.selectedYear
        var newMonth = state.selectedMonth + 1
        if (newMonth > 12) {
            newMonth = 1
            newYear += 1
        }
        _uiState.update { it.copy(selectedYear = newYear, selectedMonth = newMonth) }
        loadCurrentAndAdjacentPages()
    }

    /** 특정 년/월로 이동 (HorizontalPager에서 호출) */
    fun setMonth(year: Int, month: Int) {
        val state = _uiState.value
        if (state.selectedYear == year && state.selectedMonth == month) return
        _uiState.update { it.copy(selectedYear = year, selectedMonth = month) }
        loadCurrentAndAdjacentPages()
    }

    /**
     * Pull-to-Refresh 및 외부에서 호출 가능한 데이터 새로고침
     */
    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }

            try {
                val (monthStartDay, year, month) = withContext(Dispatchers.IO) {
                    val msd = settingsDataStore.getMonthStartDay()
                    val (_, endTs) = DateUtils.getCurrentCustomMonthPeriod(msd)
                    val calendar = java.util.Calendar.getInstance().apply { timeInMillis = endTs }
                    Triple(
                        msd,
                        calendar.get(java.util.Calendar.YEAR),
                        calendar.get(java.util.Calendar.MONTH) + 1
                    )
                }

                _uiState.update {
                    it.copy(
                        monthStartDay = monthStartDay,
                        selectedYear = year,
                        selectedMonth = month,
                        isRefreshing = false
                    )
                }

                refreshCurrentPages()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isRefreshing = false, errorMessage = e.message)
                }
            }
        }
    }

    /** 카테고리 필터 선택/해제 */
    fun selectCategory(category: String?) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    /** 에러 메시지 초기화 */
    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    /**
     * 미분류 항목을 Gemini로 일괄 분류
     */
    fun classifyUnclassifiedExpenses(onResult: (Int) -> Unit) {
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val count = withContext(Dispatchers.IO) {
                    categoryClassifierService.classifyUnclassifiedExpenses()
                }
                if (count > 0) {
                    clearAllPageCache()
                    loadCurrentAndAdjacentPages()
                }
                onResult(count)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MoneyTalkLogger.e("분류 실패: ${e.message}")
                onResult(0)
            }
        }
        if (classificationState.tryRegisterJob(job)) {
            job.start()
        } else {
            job.cancel()
            onResult(0)
        }
    }

    /**
     * 미분류 항목 수 조회
     */
    fun getUnclassifiedCount(onResult: (Int) -> Unit) {
        viewModelScope.launch {
            val count = withContext(Dispatchers.IO) {
                categoryClassifierService.getUnclassifiedCount()
            }
            onResult(count)
        }
    }

    /**
     * 동기화 완료 후 미분류 항목 확인하고 분류 다이얼로그 표시
     */
    fun checkUnclassifiedAfterSync() {
        viewModelScope.launch {
            val (count, hasApiKey) = withContext(Dispatchers.IO) {
                Pair(
                    categoryClassifierService.getUnclassifiedCount(),
                    categoryClassifierService.hasGeminiApiKey()
                )
            }
            if (count > 0 && hasApiKey) {
                _uiState.update {
                    it.copy(showClassifyDialog = true, unclassifiedCount = count)
                }
            }
        }
    }

    fun dismissClassifyDialog() {
        _uiState.update { it.copy(showClassifyDialog = false) }
    }

    /**
     * 미분류 항목 전체 분류 시작 (최대 3라운드)
     */
    fun startFullClassification() {
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val initialCount = withContext(Dispatchers.IO) {
                categoryClassifierService.getUnclassifiedCount()
            }

            _uiState.update {
                it.copy(
                    showClassifyDialog = false,
                    isClassifying = true,
                    classifyProgress = "정리 준비 중...",
                    classifyProgressCurrent = 0,
                    classifyProgressTotal = initialCount
                )
            }

            try {
                val totalClassified = withContext(Dispatchers.IO) {
                    categoryClassifierService.classifyAllUntilComplete(
                        onProgress = { _, classifiedInRound, remaining ->
                            _uiState.update {
                                it.copy(
                                    classifyProgress = "${classifiedInRound}건 정리 완료 (남은: ${remaining}건)",
                                    classifyProgressCurrent = initialCount - remaining,
                                    classifyProgressTotal = initialCount
                                )
                            }
                        },
                        onStepProgress = { step, current, total ->
                            _uiState.update {
                                val progressText =
                                    if (total > 0) "$step ($current/$total)" else step
                                it.copy(classifyProgress = progressText)
                            }
                        },
                        maxRounds = MAX_CLASSIFICATION_ROUNDS
                    )
                }

                // 수입 분류
                val incomeClassified = withContext(Dispatchers.IO) {
                    val incomeCount = categoryClassifierService.getUnclassifiedIncomeCount()
                    if (incomeCount > 0) {
                        _uiState.update {
                            it.copy(classifyProgress = "수입 항목 분류 중...")
                        }
                        categoryClassifierService.classifyUnclassifiedIncomes()
                    } else 0
                }

                clearAllPageCache()
                loadCurrentAndAdjacentPages()

                val totalAll = totalClassified + incomeClassified
                val finalRemaining = withContext(Dispatchers.IO) {
                    categoryClassifierService.getUnclassifiedCount()
                }
                val resultMessage = if (finalRemaining > 0) {
                    "${totalAll}건 정리 완료. ${finalRemaining}건은 직접 확인이 필요합니다."
                } else {
                    "${totalAll}건 정리 완료!"
                }

                _uiState.update {
                    it.copy(
                        isClassifying = false,
                        classifyProgress = "",
                        classifyProgressCurrent = 0,
                        classifyProgressTotal = 0,
                        errorMessage = resultMessage
                    )
                }
            } catch (e: CancellationException) {
                _uiState.update {
                    it.copy(
                        isClassifying = false,
                        classifyProgress = "",
                        classifyProgressCurrent = 0,
                        classifyProgressTotal = 0
                    )
                }
                throw e
            } catch (e: Exception) {
                MoneyTalkLogger.e("전체 분류 실패: ${e.message}")
                _uiState.update {
                    it.copy(
                        isClassifying = false,
                        classifyProgress = "",
                        classifyProgressCurrent = 0,
                        classifyProgressTotal = 0,
                        errorMessage = "카테고리 정리 실패: ${e.message}"
                    )
                }
            }
        }
        if (classificationState.tryRegisterJob(job)) {
            job.start()
        } else {
            job.cancel()
        }
    }

    // buildDailyCumulative, buildAvgNMonthCumulative → CumulativeChartDataBuilder로 이동

    fun hasGeminiApiKey(callback: (Boolean) -> Unit) {
        viewModelScope.launch {
            val hasKey = withContext(Dispatchers.IO) {
                categoryClassifierService.hasGeminiApiKey()
            }
            callback(hasKey)
        }
    }

    /**
     * 특정 지출의 카테고리 변경
     */
    fun updateExpenseCategory(storeName: String, newCategory: String) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    categoryClassifierService.updateCategoryForAllSameStore(
                        storeName,
                        newCategory
                    )
                }
                clearAllPageCache()
                loadCurrentAndAdjacentPages()
            } catch (e: Exception) {
                MoneyTalkLogger.e("카테고리 변경 실패: ${e.message}")
            }
        }
    }

    fun deleteExpense(expense: ExpenseEntity) {
        viewModelScope.launch {
            try {
                DeletedSmsTracker.markDeleted(expense.smsId)
                withContext(Dispatchers.IO) {
                    expenseRepository.delete(expense)
                }
                _uiState.update { it.copy(errorMessage = "지출이 삭제되었습니다") }
                clearAllPageCache()
                loadCurrentAndAdjacentPages()
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "삭제 실패: ${e.message}") }
            }
        }
    }

    fun updateExpenseMemo(expenseId: Long, memo: String?) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    expenseRepository.updateMemo(expenseId, memo?.ifBlank { null })
                }
                clearAllPageCache()
                loadCurrentAndAdjacentPages()
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "메모 저장 실패: ${e.message}") }
            }
        }
    }

    fun deleteIncome(income: IncomeEntity) {
        viewModelScope.launch {
            try {
                income.smsId?.let { DeletedSmsTracker.markDeleted(it) }
                withContext(Dispatchers.IO) { incomeRepository.delete(income) }
                _uiState.update { it.copy(errorMessage = "수입이 삭제되었습니다") }
                clearAllPageCache()
                loadCurrentAndAdjacentPages()
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "수입 삭제 실패: ${e.message}") }
            }
        }
    }

    fun updateIncomeMemo(incomeId: Long, memo: String?) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    incomeRepository.updateMemo(incomeId, memo?.ifBlank { null })
                }
                clearAllPageCache()
                loadCurrentAndAdjacentPages()
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "메모 저장 실패: ${e.message}") }
            }
        }
    }

    // ===== 화면별 온보딩 =====

    /** 특정 화면의 온보딩 완료 여부 Flow */
    fun hasSeenScreenOnboardingFlow(screenId: String) =
        settingsDataStore.hasSeenScreenOnboardingFlow(screenId)

    /** 특정 화면의 온보딩 완료 처리 */
    fun markScreenOnboardingSeen(screenId: String) {
        viewModelScope.launch {
            settingsDataStore.setScreenOnboardingSeen(screenId)
        }
    }
}

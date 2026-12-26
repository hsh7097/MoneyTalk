package com.sanha.moneytalk.feature.categorydetail.ui

import com.sanha.moneytalk.core.util.MoneyTalkLogger
import android.content.Context
import androidx.compose.runtime.Stable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sanha.moneytalk.core.ad.RewardAdManager
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.dao.BudgetDao
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.refund.RefundLedger
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.CategoryProvider
import com.sanha.moneytalk.core.ui.component.MonthKey
import com.sanha.moneytalk.core.ui.component.MonthPagerUtils
import com.sanha.moneytalk.core.util.CumulativeChartDataBuilder
import com.sanha.moneytalk.core.sms.DeletedSmsTracker
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.feature.categorydetail.ui.model.CategoryDetailPageData
import com.sanha.moneytalk.feature.categorydetail.ui.model.CategoryTransactionItem
import com.sanha.moneytalk.feature.home.data.CategoryClassifierService
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject

private const val EXTRA_CATEGORY = "extra_category"
private const val EXTRA_YEAR = "extra_year"
private const val EXTRA_MONTH = "extra_month"
private const val EXTRA_INCLUDE_SUBCATEGORIES = "extra_include_subcategories"

/**
 * 카테고리 상세 정렬 방식
 */
enum class CategorySortOrder {
    DATE_DESC,     // 최신순
    AMOUNT_DESC    // 가격순
}

/**
 * 카테고리 상세 화면 UI 상태
 */
@Stable
data class CategoryDetailUiState(
    val pageCache: Map<MonthKey, CategoryDetailPageData> = emptyMap(),
    val selectedYear: Int = DateUtils.getCurrentYear(),
    val selectedMonth: Int = DateUtils.getCurrentMonth(),
    val monthStartDay: Int = 1,
    val categoryDisplayName: String = "",
    val categoryEmoji: String = "",
    val sortOrder: CategorySortOrder = CategorySortOrder.DATE_DESC
)

/**
 * 카테고리 상세 화면 ViewModel
 *
 * 특정 카테고리의 월별 누적 지출 차트 + 거래 목록을 관리.
 * HomeViewModel의 페이지 캐시 패턴을 따르되, 카테고리 필터를 적용.
 *
 * - 차트 데이터: CumulativeChartDataBuilder로 빌딩 (카테고리 필터 적용)
 * - 거래 목록: Room Flow로 실시간 갱신
 * - 크로스 스크린 동기화: DataRefreshEvent 구독
 */
@HiltViewModel
class CategoryDetailViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val settingsDataStore: SettingsDataStore,
    private val dataRefreshEvent: DataRefreshEvent,
    private val smsExclusionRepository: SmsExclusionRepository,
    private val ownedCardRepository: OwnedCardRepository,
    private val categoryClassifierService: CategoryClassifierService,
    private val categoryProvider: CategoryProvider,
    private val budgetDao: BudgetDao,
    private val rewardAdManager: RewardAdManager,
    @ApplicationContext private val appContext: Context
) : ViewModel() {

    companion object {
        /** 페이지 캐시 최대 허용 범위 (현재 월 ± 이 값) */
        private const val PAGE_CACHE_RANGE = 2
    }

    /** 배너 광고 노출 여부 (RTDB reward_ad_enabled + 앱 진입 5회 이상) */
    val isBannerAdEnabledFlow: Flow<Boolean> = rewardAdManager.isBannerAdEnabledFlow

    // Intent extras (SavedStateHandle로 주입)
    private val categoryDisplayName: String =
        savedStateHandle[EXTRA_CATEGORY] ?: ""
    private val initialYear: Int =
        savedStateHandle[EXTRA_YEAR] ?: DateUtils.getCurrentYear()
    private val initialMonth: Int =
        savedStateHandle[EXTRA_MONTH] ?: DateUtils.getCurrentMonth()
    private val includeSubcategories: Boolean =
        savedStateHandle[EXTRA_INCLUDE_SUBCATEGORIES] ?: false

    // 홈 카테고리별 화면에서 진입한 상세는 leaf 카테고리 기준으로 조회한다.
    private val category: Category = Category.fromDisplayName(categoryDisplayName)
    private val isCustomCategory: Boolean =
        category == Category.ETC && categoryDisplayName != Category.ETC.displayName
    private val categoryNames: List<String> =
        when {
            isCustomCategory -> listOf(categoryDisplayName)
            includeSubcategories -> category.displayNamesIncludingSub
            else -> listOf(category.displayName)
        }

    private val transactionListMapper = CategoryTransactionListMapper(appContext)

    private val _uiState = MutableStateFlow(
        CategoryDetailUiState(
            selectedYear = initialYear,
            selectedMonth = initialMonth,
            categoryDisplayName = if (isCustomCategory) categoryDisplayName else category.displayName,
            categoryEmoji = if (isCustomCategory) {
                categoryProvider.resolveEmoji(categoryDisplayName)
            } else {
                category.emoji
            }
        )
    )
    val uiState: StateFlow<CategoryDetailUiState> = _uiState.asStateFlow()

    /** 페이지별 로드 Job 관리 (월별 독립 취소) */
    private val pageLoadJobs = mutableMapOf<MonthKey, Job>()

    init {
        if (isCustomCategory) {
            loadCustomCategoryEmoji()
        }
        loadSettings()
        observeDataRefreshEvents()
    }

    // ========== 페이지 캐시 관리 ==========

    /** 특정 월의 페이지 캐시 업데이트 */
    private fun updatePageCache(key: MonthKey, data: CategoryDetailPageData) {
        _uiState.update { state ->
            state.copy(pageCache = state.pageCache + (key to data))
        }
    }

    private fun loadCustomCategoryEmoji() {
        viewModelScope.launch {
            categoryProvider.getCustomCategories()
            _uiState.update { state ->
                state.copy(categoryEmoji = categoryProvider.resolveEmoji(categoryDisplayName))
            }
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

    /** 현재 + 인접 월 데이터 로드 */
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

    /** 전역 데이터 새로고침 이벤트 구독 */
    private fun observeDataRefreshEvents() {
        viewModelScope.launch {
            dataRefreshEvent.refreshEvent.collect { event ->
                when (event) {
                    DataRefreshEvent.RefreshType.ALL_DATA_DELETED -> {
                        clearAllPageCache()
                    }
                    DataRefreshEvent.RefreshType.CATEGORY_UPDATED,
                    DataRefreshEvent.RefreshType.TRANSACTION_ADDED,
                    DataRefreshEvent.RefreshType.OWNED_CARD_UPDATED -> {
                        clearAllPageCache()
                        loadCurrentAndAdjacentPages()
                    }
                    DataRefreshEvent.RefreshType.SMS_RECEIVED -> {
                        // SMS 동기화는 Home에서 처리 — 여기서는 무시
                    }

                    DataRefreshEvent.RefreshType.DEBUG_FULL_SYNC_ALL_MESSAGES -> {
                        // MainViewModel이 디버그 전체 동기화 수행 후 TRANSACTION_ADDED로 갱신됨
                    }

                    DataRefreshEvent.RefreshType.DEBUG_SYNC_TODAY_MESSAGES -> {
                        // MainViewModel이 오늘 문자 동기화 수행 후 TRANSACTION_ADDED로 갱신됨
                    }
                }
            }
        }
    }

    /** 설정 로드 및 월 시작일 변경 감지 */
    private fun loadSettings() {
        viewModelScope.launch {
            settingsDataStore.monthStartDayFlow
                .distinctUntilChanged()
                .collect { monthStartDay ->
                    _uiState.update { it.copy(monthStartDay = monthStartDay) }
                    clearAllPageCache()
                    loadCurrentAndAdjacentPages()
                }
        }
    }

    // ========== 정렬 ==========

    /** 정렬 순서 설정 (캐시 내 거래 목록만 재정렬, 로딩 없음) */
    fun setSortOrder(order: CategorySortOrder) {
        if (_uiState.value.sortOrder == order) return
        _uiState.update { state ->
            val resortedCache = state.pageCache.mapValues { (_, pageData) ->
                val entries = pageData.transactionItems.filterIsInstance<CategoryTransactionItem.Entry>()
                pageData.copy(transactionItems = transactionListMapper.sort(entries, order))
            }
            state.copy(sortOrder = order, pageCache = resortedCache)
        }
    }

    // ========== 월 변경 ==========

    /** 페이지 스와이프 시 호출 */
    fun setMonth(year: Int, month: Int) {
        val state = _uiState.value
        if (state.selectedYear == year && state.selectedMonth == month) return

        _uiState.update { it.copy(selectedYear = year, selectedMonth = month) }
        loadCurrentAndAdjacentPages()
    }

    // ========== 페이지별 데이터 로드 ==========

    /**
     * 특정 월의 카테고리 상세 데이터 로드.
     *
     * 1) 1회성 데이터: 전월 누적, 3/6개월 평균, 예산, daysInMonth, todayDayIndex
     * 2) Flow 데이터: 이번 달 지출 → 실시간 누적 + 거래 목록 갱신
     */
    private fun loadPageData(year: Int, month: Int) {
        val key = MonthKey(year, month)
        val existing = _uiState.value.pageCache[key]
        if (existing != null && !existing.isLoading) return

        pageLoadJobs[key]?.cancel()
        pageLoadJobs[key] = viewModelScope.launch {
            if (_uiState.value.pageCache[key] == null) {
                updatePageCache(key, CategoryDetailPageData(isLoading = true))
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
                suspend fun categoryRefunds(rows: List<IncomeEntity>): RefundLedger {
                    val ledger = incomeRepository.refundLedger(visible.incomes(rows), visible::expenses)
                    return RefundLedger(ledger.records.filter { it.purchase?.category?.let(categoryNames::contains) == true })
                }

                val now = System.currentTimeMillis()
                val daysInMonth = ((monthEnd - monthStart) / (24L * 60 * 60 * 1000)).toInt() + 1
                val todayDayIndex = if (now in monthStart..monthEnd) {
                    ((now - monthStart) / (24L * 60 * 60 * 1000)).toInt() + 1
                } else -1

                // 전월 일별 누적 (카테고리 필터 적용)
                val prevYear = if (month == 1) year - 1 else year
                val prevMonth = if (month == 1) 12 else month - 1
                val (lastMonthFullStart, lastMonthFullEnd) = DateUtils.getCustomMonthPeriod(
                    prevYear, prevMonth, state.monthStartDay
                )
                val lastMonthDaysInMonth =
                    ((lastMonthFullEnd - lastMonthFullStart) / (24L * 60 * 60 * 1000)).toInt() + 1
                // 전월과 3·6개월 평균이 같은 달을 반복 조회하지 않도록 이 페이지에서만 재사용한다.
                val periods = mutableMapOf<Pair<Long, Long>, List<ExpenseEntity>>()
                val loadFilteredExpenses: suspend (Long, Long) -> List<ExpenseEntity> = { start, end ->
                    periods.getOrPut(start to end) {
                        val raw = expenseRepository.getExpensesByCategoriesAndDateRangeOnce(categoryNames, start, end)
                        val refunds = categoryRefunds(incomeRepository.refundsInPeriod(start, end))
                        CategoryDetailExpenseFilters.filterStatsExpenses(visible.expenses(raw)) + refunds.adjustments()
                    }
                }
                val lastMonthCumulative = withContext(Dispatchers.IO) {
                    CumulativeChartDataBuilder.buildDailyCumulative(
                        loadFilteredExpenses(lastMonthFullStart, lastMonthFullEnd),
                        lastMonthFullStart,
                        lastMonthDaysInMonth
                    )
                }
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

                periods.clear()

                // 카테고리 예산 로드
                val yearMonth = String.format(Locale.ROOT, "%04d-%02d", year, month)
                val categoryBudget = withContext(Dispatchers.IO) {
                    budgetDao.getBudgetByCategory(categoryDisplayName, yearMonth)?.monthlyLimit
                }

                // 1회성 데이터 캐시 저장
                val existingData = _uiState.value.pageCache[key]
                updatePageCache(
                    key, CategoryDetailPageData(
                        isLoading = existingData == null,
                        periodLabel = periodLabel,
                        lastMonthDailyCumulative = lastMonthCumulative,
                        avgThreeMonthDailyCumulative = avgThreeMonthCumulative,
                        avgSixMonthDailyCumulative = avgSixMonthCumulative,
                        categoryBudget = categoryBudget,
                        daysInMonth = daysInMonth,
                        todayDayIndex = todayDayIndex
                    )
                )

                // Flow로 실시간 거래 목록 + 이번 달 누적 갱신
                combine(
                    expenseRepository.getExpensesFilteredByCategories(null, categoryNames, monthStart, monthEnd),
                    incomeRepository.getIncomesByDateRange(monthStart, monthEnd)
                ) { expenses, incomes -> visible.expenses(expenses) to categoryRefunds(incomes) }
                    .catch { e ->
                        MoneyTalkLogger.e("Flow 수집 오류: ${e.message}")
                        updatePageCache(
                            key,
                            (_uiState.value.pageCache[key] ?: CategoryDetailPageData())
                                .copy(isLoading = false)
                        )
                    }
                    .collect { (displayExpenses, ledger) ->
                        val statsExpenses = CategoryDetailExpenseFilters.filterStatsExpenses(displayExpenses) +
                            ledger.adjustments()
                        val returned = incomeRepository.returnedByPurchase(displayExpenses, visible::incomes)
                        val totalExpense = statsExpenses.sumOf { it.spendingAmount }

                        // 이번 달 일별 누적 지출
                        val dailyCumulative = CumulativeChartDataBuilder.buildDailyCumulative(
                            statsExpenses, monthStart, daysInMonth
                        )

                        // 날짜별 그룹핑 거래 목록 (정렬 적용)
                        val transactionItems = transactionListMapper.build(
                            displayExpenses, _uiState.value.sortOrder, ledger, returned
                        )

                        val current =
                            _uiState.value.pageCache[key] ?: CategoryDetailPageData()
                        updatePageCache(
                            key, current.copy(
                                isLoading = false,
                                monthlyExpense = totalExpense,
                                linkedRefundAmount = ledger.linkedAmount,
                                dailyCumulativeExpenses = dailyCumulative,
                                transactionItems = transactionItems
                            )
                        )
                    }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                MoneyTalkLogger.e("loadPageData 오류: ${e.message}")
                updatePageCache(
                    key,
                    (_uiState.value.pageCache[key] ?: CategoryDetailPageData())
                        .copy(isLoading = false)
                )
            }
        }
    }

    // ========== CRUD ==========

    /** 지출 삭제 */
    fun deleteExpense(expense: ExpenseEntity) {
        viewModelScope.launch {
            try {
                DeletedSmsTracker.markDeleted(expense.smsId)
                withContext(Dispatchers.IO) {
                    expenseRepository.delete(expense)
                }
            } catch (e: Exception) {
                MoneyTalkLogger.e("삭제 실패: ${e.message}")
            }
        }
    }

    /** 특정 지출의 카테고리 변경 (동일 가게명 전체 변경) */
    fun updateExpenseCategory(storeName: String, newCategory: String) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    categoryClassifierService.updateCategoryForAllSameStore(
                        storeName, newCategory
                    )
                }
            } catch (e: Exception) {
                MoneyTalkLogger.e("카테고리 변경 실패: ${e.message}")
            }
        }
    }

    /** 지출 메모 변경 */
    fun updateExpenseMemo(expenseId: Long, memo: String?) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    expenseRepository.updateMemo(expenseId, memo?.ifBlank { null })
                }
            } catch (e: Exception) {
                MoneyTalkLogger.e("메모 변경 실패: ${e.message}")
            }
        }
    }
}

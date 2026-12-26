package com.sanha.moneytalk.feature.history.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.database.entity.isIncludedInExpenseStats
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.firebase.AnalyticsEvent
import com.sanha.moneytalk.core.firebase.AnalyticsHelper
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.CategoryProvider
import com.sanha.moneytalk.core.ui.AppSnackbarBus
import com.sanha.moneytalk.core.ui.component.MonthKey
import com.sanha.moneytalk.core.ui.component.MonthPagerUtils
import com.sanha.moneytalk.core.sms.DeletedSmsTracker
import com.sanha.moneytalk.core.util.CardVisibilityFilter
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.feature.home.data.CategoryClassifierService
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import com.sanha.moneytalk.core.database.entity.isIncludedInTransferIncomeStats
import com.sanha.moneytalk.core.refund.RefundLedger
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.core.refund.earnedIncome
import com.sanha.moneytalk.core.refund.isRefund
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.sanha.moneytalk.feature.splitbill.data.SplitBillSourceCheck
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillSelection
import javax.inject.Inject

/**
 * 내역 화면 ViewModel
 *
 * 월별 지출 내역을 조회하고 필터링하는 기능을 제공합니다.
 * 카테고리별, 카드별 필터와 월 이동 기능을 지원합니다.
 *
 * 주요 기능:
 * - 월별 지출 내역 조회
 * - 카테고리/카드별 필터링
 * - 지출 항목 삭제
 * - 카테고리 수동 변경
 * - Pull-to-Refresh 지원
 */
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val settingsDataStore: SettingsDataStore,
    private val categoryClassifierService: CategoryClassifierService,
    private val categoryProvider: CategoryProvider,
    private val dataRefreshEvent: DataRefreshEvent,
    private val snackbarBus: AppSnackbarBus,
    private val smsExclusionRepository: com.sanha.moneytalk.core.database.SmsExclusionRepository,
    private val ownedCardRepository: OwnedCardRepository,
    @ApplicationContext private val context: Context,
    private val analyticsHelper: AnalyticsHelper
) : ViewModel() {

    internal val splitBillSelection = SplitBillSelection()
    private val splitBillSource = SplitBillSourceCheck(
        expenseRepository, incomeRepository, smsExclusionRepository, ownedCardRepository
    )

    internal suspend fun validateSplitBillForShare(): Boolean {
        val snapshot = splitBillSelection.expenses
        val latest = splitBillSource.read(snapshot.keys) {
            val state = uiState.value
            val page = state.pageCache[MonthKey(state.selectedYear, state.selectedMonth)]
            page?.takeUnless { it.isLoading }?.transactionListItems?.asSequence()
                ?.filterIsInstance<TransactionListItem.ExpenseItem>()?.map { it.expense }
        }
        if (!splitBillSelection.isEditing || splitBillSelection.expenses !== snapshot) return false
        val verified = splitBillSelection.applyShareCheck(latest)
        if (!verified) refreshCurrentPages()
        return verified
    }


    private val transactionListMapper = HistoryTransactionListMapper(context)

    private val _uiState = MutableStateFlow(HistoryUiState())
    val uiState: StateFlow<HistoryUiState> = _uiState.asStateFlow()

    /** 페이지별 로드 Job 관리 (월별 독립 취소) */
    private val pageLoadJobs = mutableMapOf<MonthKey, Job>()
    private var searchJob: Job? = null

    /** 페이지 캐시 최대 허용 범위 (현재 월 ± 이 값) */
    private companion object {
        const val PAGE_CACHE_RANGE = 2
    }

    init {
        loadSettings()
        loadFilterCategories()
        observeDataRefreshEvents()
    }

    // ========== 페이지 캐시 관리 ==========

    /** 특정 월의 페이지 캐시 업데이트 */
    private fun updatePageCache(key: MonthKey, data: HistoryPageData) {
        _uiState.update { state ->
            state.copy(pageCache = state.pageCache + (key to data))
        }
    }

    /** 현재 월 ± PAGE_CACHE_RANGE 밖의 캐시 정리 */
    private fun evictDistantCache(year: Int, month: Int) {
        val currentTotal = year * 12 + month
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
        searchJob?.cancel()
        searchJob = null
        pageLoadJobs.values.forEach { it.cancel() }
        pageLoadJobs.clear()
        _uiState.update { it.copy(pageCache = emptyMap()) }
    }

    /**
     * 현재 + 인접 페이지 데이터 새로고침 (캐시를 비우지 않고 덮어쓰기).
     * 백그라운드 동기화 후 목록 전체가 비었다가 다시 나타나는 깜빡임을 줄인다.
     */
    internal fun refreshCurrentPages() {
        val state = _uiState.value
        if (state.searchQuery.isNotBlank()) {
            searchTransactions(state.searchQuery)
            return
        }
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
        if (state.searchQuery.isNotBlank()) {
            searchTransactions(state.searchQuery)
            return
        }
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

    private fun loadFilterCategories() {
        viewModelScope.launch {
            val expenseCategories = withContext(Dispatchers.IO) {
                categoryProvider.getExpenseEntries()
            }
            val incomeCategories = withContext(Dispatchers.IO) {
                categoryProvider.getIncomeEntries()
            }
            val transferCategories = withContext(Dispatchers.IO) {
                categoryProvider.getTransferEntries()
            }
            _uiState.update {
                it.copy(
                    expenseCategories = expenseCategories,
                    incomeCategories = incomeCategories,
                    transferCategories = transferCategories
                )
            }
        }
    }

    /** 내 카드 변경 등 전역 이벤트 감지 */
    private fun observeDataRefreshEvents() {
        viewModelScope.launch {
            dataRefreshEvent.refreshEvent.collect { event ->
                when (event) {
                    DataRefreshEvent.RefreshType.OWNED_CARD_UPDATED,
                    DataRefreshEvent.RefreshType.CATEGORY_UPDATED -> {
                        // 전체 월 데이터에 영향 → 비가시 캐시 제거 + 현재 페이지 갱신
                        loadFilterCategories()
                        clearAllPageCache()
                        loadCurrentAndAdjacentPages()
                    }

                    DataRefreshEvent.RefreshType.ALL_DATA_DELETED -> {
                        clearAllPageCache()
                        loadCurrentAndAdjacentPages()
                    }

                    DataRefreshEvent.RefreshType.TRANSACTION_ADDED -> {
                        refreshCurrentPages()
                    }

                    DataRefreshEvent.RefreshType.SMS_RECEIVED -> {
                        // MainViewModel이 증분 동기화 처리 → TRANSACTION_ADDED로 갱신됨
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

    /**
     * 설정 로드 및 월 시작일 변경 감지
     * 월 시작일이 변경되면 자동으로 지출 내역을 다시 로드합니다.
     */
    private fun loadSettings() {
        viewModelScope.launch {
            settingsDataStore.monthStartDayFlow
                .distinctUntilChanged()
                .collect { startDay ->
                    val (year, month) = DateUtils.getEffectiveCurrentMonth(startDay)
                    clearAllPageCache()
                    _uiState.update {
                        it.copy(
                            monthStartDay = startDay,
                            selectedYear = year,
                            selectedMonth = month
                        )
                    }
                    loadCurrentAndAdjacentPages()
                }
        }
    }

    // ========== 페이지별 데이터 로드 ==========

    /**
     * 특정 월의 페이지 데이터 로드
     * 해당 월의 지출, 수입, 일별 합계, 가공된 리스트를 조회하여 pageCache에 저장.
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
            // forceReload가 아니고 캐시에 없을 때만 로딩 상태로 초기화
            if (!forceReload && _uiState.value.pageCache[key] == null) {
                updatePageCache(key, HistoryPageData(isLoading = true))
            }

            val state = _uiState.value
            val (startTime, endTime) = DateUtils.getCustomMonthPeriod(
                year, month, state.monthStartDay
            )

            val visible = withContext(Dispatchers.IO) {
                VisibleTransactions.load(smsExclusionRepository, ownedCardRepository)
            }
            combine(
                expenseRepository.getExpensesByDateRange(startTime, endTime),
                incomeRepository.getIncomesByDateRange(startTime, endTime)
            ) { expenses, incomes ->
                val rows = visible.expenses(expenses)
                val page = buildPage(rows, visible.incomes(incomes), visible, _uiState.value)
                rows to page
            }.flowOn(Dispatchers.Default)
                .catch {
                    val cached = _uiState.value.pageCache[key] ?: HistoryPageData()
                    updatePageCache(key, cached.copy(isLoading = false))
                }
                .collect { (rows, page) ->
                    updateAvailableCardNamesIfCurrent(key, rows)
                    updatePageCache(key, page)
                }
        }
    }

    /** 월별 목록과 전체 기간 검색에서 같은 필터와 환불 검증을 사용한다. */
    private suspend fun buildPage(
        expenses: List<ExpenseEntity>,
        incomes: List<IncomeEntity>,
        visible: VisibleTransactions,
        state: HistoryUiState
    ): HistoryPageData {
        val expenseCategories = resolveExpenseFilterCategories(state)
        fun included(expense: ExpenseEntity): Boolean {
            val typeIncluded = if (expense.transferPeerSmsId != null) {
                state.showTransfers && (state.selectedTransferCategories.isEmpty() ||
                    Category.TRANSFER_SELF.displayName in state.selectedTransferCategories)
            } else if (expense.transactionType == "TRANSFER") {
                state.showTransfers && (state.selectedTransferCategories.isEmpty() ||
                    expense.category in state.selectedTransferCategories)
            } else {
                state.showExpenses && (expenseCategories == null || expense.category in expenseCategories)
            }
            return typeIncluded && CardVisibilityFilter.isSelected(expense.cardName, state.selectedCardNames)
        }

        val filtered = expenses.filter(::included).filterExpensesByFixed(state.fixedExpenseFilter)
        val sorted = transactionListMapper.sortExpenses(filtered, state.sortOrder)
        val receipts = if (state.selectedCardNames.isNotEmpty()) emptyList() else {
            incomes.filter { row ->
                if (row.transferPeerSmsId != null) {
                    state.showTransfers && (state.selectedTransferCategories.isEmpty() ||
                        Category.TRANSFER_SELF.displayName in state.selectedTransferCategories)
                } else {
                    state.showIncomes && !row.isRefund &&
                        (state.selectedIncomeCategories.isEmpty() || row.category in state.selectedIncomeCategories)
                }
            }.filterIncomesByFixed(state.fixedExpenseFilter)
        }
        // 원결제가 다른 달이어도 환불일에 차감하고 원결제의 카드·분류·고정 여부를 따른다.
        val refunds = incomeRepository.refundLedger(incomes, visible::expenses)
        val ledger = RefundLedger(refunds.records.filter { record ->
            if (!state.showExpenses) return@filter false
            val purchase = record.purchase
            if (purchase != null) {
                included(purchase) && listOf(purchase).filterExpensesByFixed(state.fixedExpenseFilter).isNotEmpty()
            } else {
                state.selectedCardNames.isEmpty() && expenseCategories == null &&
                    state.fixedExpenseFilter != FixedExpenseFilter.FIXED_ONLY
            }
        })
        val history = (receipts + ledger.records.map { it.refund }).sortedByDescending { it.dateTime }
        val net = filtered.filter { it.isIncludedInExpenseStats() } + ledger.adjustments()
        val deposits = filtered.filter { it.isIncludedInTransferIncomeStats() }
        val format = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.KOREA)
        fun key(time: Long) = format.format(java.util.Date(time))
        val dailyIncome = receipts.groupBy { key(it.dateTime) }.mapValues { it.value.earnedIncome() }.toMutableMap()
        for (row in deposits) {
            val date = key(row.dateTime)
            dailyIncome[date] = dailyIncome.getOrDefault(date, 0) + row.amount
        }
        val returned = incomeRepository.returnedByPurchase(sorted, visible::incomes)
        return HistoryPageData(
            isLoading = false,
            expenses = sorted,
            returnedByPurchase = returned,
            incomes = history,
            refundLedger = ledger,
            monthlyIncomeTotal = receipts.earnedIncome() + deposits.sumOf { it.amount },
            dailyIncomeTotals = dailyIncome,
            monthlyTotal = net.sumOf { it.spendingAmount },
            dailyTotals = net.groupBy { key(it.dateTime) }.mapValues { it.value.sumOf { row -> row.spendingAmount } },
            transactionListItems = transactionListMapper.build(
                sorted, history, state.sortOrder, state.showExpenses, state.showIncomes,
                state.showTransfers, state.fixedExpenseFilter, ledger, returned
            )
        )
    }

    private fun resolveExpenseFilterCategories(state: HistoryUiState): Set<String>? {
        if (state.selectedExpenseCategories.isNotEmpty()) {
            return state.selectedExpenseCategories
        }
        return state.selectedCategory?.let { resolveExactExpenseCategorySet(it) }
    }

    private fun resolveExactExpenseCategorySet(categoryName: String): Set<String> {
        val category = Category.fromDisplayName(categoryName)
        if (category == Category.ETC && categoryName != Category.ETC.displayName) {
            return setOf(categoryName)
        }
        return setOf(category.displayName)
    }

    private fun updateAvailableCardNamesIfCurrent(
        key: MonthKey,
        expenses: List<ExpenseEntity>
    ) {
        val state = _uiState.value
        if (key != MonthKey(state.selectedYear, state.selectedMonth)) return

        val cardNames = expenses
            .map { it.cardName }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
        if (state.availableCardNames == cardNames) return
        _uiState.update { it.copy(availableCardNames = cardNames) }
    }

    /** 정렬 순서 변경 */
    fun setSortOrder(sortOrder: SortOrder) {
        _uiState.update { it.copy(sortOrder = sortOrder) }
        // 캐시 내 모든 페이지의 transactionListItems 재빌드
        rebuildAllPageListItems()
    }

    /** 특정 년/월로 이동 (HorizontalPager에서 호출) */
    fun setMonth(year: Int, month: Int) {
        val state = _uiState.value
        if (state.selectedYear == year && state.selectedMonth == month) return
        _uiState.update { it.copy(selectedYear = year, selectedMonth = month) }
        loadCurrentAndAdjacentPages()
    }

    /** 이전 월로 이동 */
    fun previousMonth() {
        val state = _uiState.value
        var newYear = state.selectedYear
        var newMonth = state.selectedMonth - 1
        if (newMonth < 1) {
            newMonth = 12
            newYear -= 1
        }
        setMonth(newYear, newMonth)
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
        setMonth(newYear, newMonth)
    }

    /** 카테고리 필터 적용 (null이면 전체) */
    fun filterByCategory(category: String?) {
        analyticsHelper.logClick(AnalyticsEvent.SCREEN_HISTORY, AnalyticsEvent.CLICK_CATEGORY_FILTER)
        val selectedExpenseCategories = category?.let { resolveExactExpenseCategorySet(it) } ?: emptySet()
        _uiState.update {
            it.copy(
                selectedCategory = category,
                selectedExpenseCategories = selectedExpenseCategories,
                selectedIncomeCategories = emptySet(),
                selectedTransferCategories = emptySet(),
                selectedCardNames = emptySet(),
                showExpenses = true,
                showIncomes = true,
                showTransfers = true
            )
        }
        clearAllPageCache()
        loadCurrentAndAdjacentPages()
    }

    /** 지출 항목 삭제 */
    fun deleteExpense(expense: ExpenseEntity) {
        viewModelScope.launch {
            try {
                DeletedSmsTracker.markDeleted(expense.smsId)
                withContext(Dispatchers.IO) { expenseRepository.delete(expense) }
                clearAllPageCache()
                loadCurrentAndAdjacentPages()
                dataRefreshEvent.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message) }
            }
        }
    }

    /** 수입 항목 삭제 */
    fun deleteIncome(income: IncomeEntity) {
        viewModelScope.launch {
            try {
                income.smsId?.let { DeletedSmsTracker.markDeleted(it) }
                withContext(Dispatchers.IO) { incomeRepository.delete(income) }
                snackbarBus.show("수입이 삭제되었습니다")
                clearAllPageCache()
                loadCurrentAndAdjacentPages()
                dataRefreshEvent.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "수입 삭제 실패: ${e.message}") }
            }
        }
    }

    /** 에러 메시지 초기화 */
    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    /**
     * 특정 지출의 카테고리 변경
     * 동일 가게명의 모든 지출을 일괄 변경 + 벡터 학습 + 유사 가게 전파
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
                dataRefreshEvent.emit(DataRefreshEvent.RefreshType.CATEGORY_UPDATED)
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "카테고리 변경 실패: ${e.message}") }
            }
        }
    }

    /**
     * Pull-to-Refresh 및 외부에서 호출 가능한 데이터 새로고침
     * 다른 화면에서 DB 변경 시에도 호출됨
     */
    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            refreshCurrentPages()
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    // ========== 검색 기능 ==========

    /** 검색 모드 진입 */
    fun enterSearchMode() {
        _uiState.update { it.copy(isSearchMode = true) }
    }

    /** 검색 모드 종료 */
    fun exitSearchMode() {
        _uiState.update { it.copy(isSearchMode = false, searchQuery = "") }
        clearAllPageCache()
        loadCurrentAndAdjacentPages()
    }

    /** 검색어 변경 및 검색 실행 */
    fun search(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        if (query.isBlank()) {
            clearAllPageCache()
            loadCurrentAndAdjacentPages()
        } else {
            searchTransactions(query)
        }
    }

    /** 전체 기간의 지출/수입 검색. 검색 결과는 현재 월의 pageCache에 저장한다. */
    private fun searchTransactions(query: String) {
        val state = _uiState.value
        val key = MonthKey(state.selectedYear, state.selectedMonth)
        searchJob?.cancel()
        pageLoadJobs[key]?.cancel()
        val job = viewModelScope.launch {
            updatePageCache(key, HistoryPageData(isLoading = true))

            try {
                val page = withContext(Dispatchers.IO) {
                    val visible = VisibleTransactions.load(smsExclusionRepository, ownedCardRepository)
                    val results = visible.expenses(expenseRepository.searchExpenses(query))
                    val incomes = incomeRepository.searchIncomes(query)
                    val linked = incomeRepository.refundsForExpenses(results.map { it.smsId })
                    val rows = visible.incomes((incomes + linked).distinctBy { it.id })
                    buildPage(results, rows, visible, _uiState.value)
                }
                currentCoroutineContext().ensureActive()
                updatePageCache(key, page)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                updatePageCache(key, HistoryPageData(isLoading = false))
                _uiState.update { it.copy(errorMessage = e.message) }
            }
        }
        searchJob = job
        pageLoadJobs[key] = job
    }

    // ========== 수동 지출 추가 기능 ==========

    /**
     * 수동으로 지출 추가
     * SMS가 아닌 현금 결제 등을 직접 입력할 때 사용
     */
    fun addManualExpense(
        amount: Int,
        storeName: String,
        category: String,
        cardName: String = "현금",
        dateTime: Long = System.currentTimeMillis()
    ) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val expense = ExpenseEntity(
                        amount = amount,
                        storeName = storeName,
                        cardName = cardName,
                        dateTime = dateTime,
                        category = category,
                        originalSms = "수동 입력",
                        smsId = "manual_${System.currentTimeMillis()}"
                    )
                    expenseRepository.insert(expense)
                }
                snackbarBus.show("지출이 추가되었습니다")
                clearAllPageCache()
                loadCurrentAndAdjacentPages()
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "지출 추가 실패: ${e.message}") }
            }
        }
    }

    /** 지출 메모 업데이트 */
    fun updateExpenseMemo(expenseId: Long, memo: String?) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    expenseRepository.updateMemo(expenseId, memo?.ifBlank { null })
                }
                snackbarBus.show("메모가 저장되었습니다")
                clearAllPageCache()
                loadCurrentAndAdjacentPages()
                dataRefreshEvent.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "메모 저장 실패: ${e.message}") }
            }
        }
    }

    /** 수입 메모 업데이트 */
    fun updateIncomeMemo(incomeId: Long, memo: String?) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    incomeRepository.updateMemo(incomeId, memo?.ifBlank { null })
                }
                snackbarBus.show("메모가 저장되었습니다")
                clearAllPageCache()
                loadCurrentAndAdjacentPages()
                dataRefreshEvent.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "메모 저장 실패: ${e.message}") }
            }
        }
    }

    /**
     * BottomSheet에서 필터 적용
     * 정렬/거래유형/카테고리를 한 번에 반영
     */
    fun applyFilter(
        sortOrder: SortOrder,
        showExpenses: Boolean,
        showIncomes: Boolean,
        category: String?,
        fixedExpenseFilter: FixedExpenseFilter = FixedExpenseFilter.ALL
    ) {
        val selectedExpenseCategories = category?.let { resolveExactExpenseCategorySet(it) } ?: emptySet()
        _uiState.update {
            it.copy(
                sortOrder = sortOrder,
                showExpenses = showExpenses,
                showIncomes = showIncomes,
                showTransfers = true,
                selectedCategory = category,
                selectedExpenseCategories = selectedExpenseCategories,
                selectedIncomeCategories = emptySet(),
                selectedTransferCategories = emptySet(),
                selectedCardNames = emptySet(),
                fixedExpenseFilter = fixedExpenseFilter
            )
        }
        clearAllPageCache()
        loadCurrentAndAdjacentPages()
    }

    fun applyFilter(
        sortOrder: SortOrder,
        showExpenses: Boolean,
        showIncomes: Boolean,
        showTransfers: Boolean,
        expenseCategories: Set<String>,
        incomeCategories: Set<String>,
        transferCategories: Set<String>,
        cardNames: Set<String>,
        fixedExpenseFilter: FixedExpenseFilter = FixedExpenseFilter.ALL
    ) {
        _uiState.update {
            it.copy(
                sortOrder = sortOrder,
                showExpenses = showExpenses,
                showIncomes = showIncomes,
                showTransfers = showTransfers,
                selectedCategory = null,
                selectedExpenseCategories = expenseCategories,
                selectedIncomeCategories = incomeCategories,
                selectedTransferCategories = transferCategories,
                selectedCardNames = cardNames,
                fixedExpenseFilter = fixedExpenseFilter
            )
        }
        clearAllPageCache()
        loadCurrentAndAdjacentPages()
    }

    /** 필터/검색 상태를 초기값으로 리셋 (탭 재클릭 시 호출) */
    fun resetFilters() {
        val state = _uiState.value
        val needsReload = state.selectedCategory != null ||
                state.selectedExpenseCategories.isNotEmpty() ||
                state.selectedIncomeCategories.isNotEmpty() ||
                state.selectedTransferCategories.isNotEmpty() ||
                state.selectedCardNames.isNotEmpty() ||
                state.isSearchMode ||
                state.searchQuery.isNotEmpty() ||
                state.sortOrder != SortOrder.DATE_DESC ||
                !state.showExpenses ||
                !state.showIncomes ||
                !state.showTransfers ||
                state.fixedExpenseFilter != FixedExpenseFilter.ALL
        if (!needsReload) return

        _uiState.update {
            it.copy(
                selectedCategory = null,
                selectedExpenseCategories = emptySet(),
                selectedIncomeCategories = emptySet(),
                selectedTransferCategories = emptySet(),
                selectedCardNames = emptySet(),
                isSearchMode = false,
                searchQuery = "",
                sortOrder = SortOrder.DATE_DESC,
                showExpenses = true,
                showIncomes = true,
                showTransfers = true,
                fixedExpenseFilter = FixedExpenseFilter.ALL
            )
        }
        clearAllPageCache()
        loadCurrentAndAdjacentPages()
    }

    // ========== Intent 처리 ==========

    /** 모든 사용자 인터랙션을 Intent로 처리 */
    fun onIntent(intent: HistoryIntent) {
        when (intent) {
            is HistoryIntent.SelectExpense -> {
                _uiState.update { it.copy(selectedExpense = intent.expense) }
            }

            is HistoryIntent.SelectIncome -> {
                _uiState.update { it.copy(selectedIncome = intent.income) }
            }

            is HistoryIntent.DismissDialog -> {
                _uiState.update { it.copy(selectedExpense = null, selectedIncome = null) }
            }

            is HistoryIntent.DeleteExpense -> {
                _uiState.update { it.copy(selectedExpense = null) }
                deleteExpense(intent.expense)
            }

            is HistoryIntent.ChangeCategory -> {
                _uiState.update { it.copy(selectedExpense = null) }
                updateExpenseCategory(intent.storeName, intent.newCategory)
            }

            is HistoryIntent.UpdateExpenseMemo -> {
                _uiState.update { it.copy(selectedExpense = null) }
                updateExpenseMemo(intent.expenseId, intent.memo)
            }

            is HistoryIntent.DeleteIncome -> {
                _uiState.update { it.copy(selectedIncome = null) }
                deleteIncome(intent.income)
            }

            is HistoryIntent.UpdateIncomeMemo -> {
                _uiState.update { it.copy(selectedIncome = null) }
                updateIncomeMemo(intent.incomeId, intent.memo)
            }
        }
    }

    // ========== 리스트 데이터 가공 ==========

    /** 캐시 내 모든 페이지의 transactionListItems 재빌드 (정렬/필터 변경 시) */
    private fun rebuildAllPageListItems() {
        val state = _uiState.value
        val updatedCache = state.pageCache.mapValues { (_, pageData) ->
            val incomesForList = pageData.incomes
            val sortedExpenses = transactionListMapper.sortExpenses(pageData.expenses, state.sortOrder)
            pageData.copy(
                expenses = sortedExpenses,
                transactionListItems = transactionListMapper.build(
                    sortedExpenses, incomesForList, state.sortOrder,
                    state.showExpenses, state.showIncomes, state.showTransfers, state.fixedExpenseFilter,
                    pageData.refundLedger, pageData.returnedByPurchase
                )
            )
        }
        _uiState.update { it.copy(pageCache = updatedCache) }
    }

    // ===== 화면별 온보딩 =====

    fun hasSeenScreenOnboardingFlow(screenId: String) =
        settingsDataStore.hasSeenScreenOnboardingFlow(screenId)

    fun markScreenOnboardingSeen(screenId: String) {
        viewModelScope.launch {
            settingsDataStore.setScreenOnboardingSeen(screenId)
        }
    }
}

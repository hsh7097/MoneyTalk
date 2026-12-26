package com.sanha.moneytalk.feature.transactionedit.ui

import android.content.Context
import android.widget.Toast
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.CustomCategoryRepository
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.CategoryInfo
import com.sanha.moneytalk.core.model.CategoryProvider
import com.sanha.moneytalk.core.model.CategoryType
import com.sanha.moneytalk.core.model.TransferDirection
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.ui.AppSnackbarBus
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.feature.transactionactions.data.TransactionQuickActionService
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import com.sanha.moneytalk.feature.transactionedit.ui.model.TransactionType
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.home.data.StoreRuleRepository
import com.sanha.moneytalk.feature.home.data.StoreRuleSyncService
import com.sanha.moneytalk.feature.splitbill.data.SplitBillSourceCheck
import com.sanha.moneytalk.feature.splitbill.data.SplitBillLedger
import com.sanha.moneytalk.feature.splitbill.model.SplitBillResult
import com.sanha.moneytalk.feature.splitbill.model.SplitBillExpense
import com.sanha.moneytalk.feature.splitbill.model.toSplitBillExpense
import com.sanha.moneytalk.core.database.entity.StoreRuleEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject

/**
 * 거래 편집/추가 ViewModel.
 *
 * SavedStateHandle로 Intent extra를 수신:
 * - extra_expense_id: 기존 지출 편집 시 ID, -1이면 새 거래
 * - extra_income_id: 기존 수입 편집 시 ID, -1이면 무시
 * - extra_initial_date: 새 거래 추가 시 기본 날짜 (Long)
 *
 * 수입/지출/이체 전환:
 * - 지출 ↔ 이체: category만 변경 (같은 ExpenseEntity)
 * - 지출/이체 → 수입: 저장 시 ExpenseEntity 삭제 + IncomeEntity 생성
 * - 수입 → 지출/이체: 저장 시 IncomeEntity 삭제 + ExpenseEntity 생성
 */
@HiltViewModel
class TransactionEditViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val database: AppDatabase,
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val transactionQuickActionService: TransactionQuickActionService,
    private val dataRefreshEvent: DataRefreshEvent,
    private val snackbarBus: AppSnackbarBus,
    private val storeRuleRepository: StoreRuleRepository,
    private val storeRuleSyncService: StoreRuleSyncService,
    private val customCategoryRepository: CustomCategoryRepository,
    private val categoryProvider: CategoryProvider,
    private val settingsDataStore: SettingsDataStore,
    smsExclusionRepository: SmsExclusionRepository,
    ownedCardRepository: OwnedCardRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val splitBillSource = SplitBillSourceCheck(
        expenseRepository, incomeRepository, smsExclusionRepository, ownedCardRepository
    )
    private val splitLedger = SplitBillLedger(database, incomeRepository, dataRefreshEvent)

    private val expenseId: Long = savedStateHandle[TransactionEditArgs.EXPENSE_ID] ?: -1L
    private val incomeId: Long = savedStateHandle[TransactionEditArgs.INCOME_ID] ?: -1L
    private val initialDate: Long = savedStateHandle[TransactionEditArgs.INITIAL_DATE]
        ?: System.currentTimeMillis()

    private val _uiState = MutableStateFlow(TransactionEditUiState())
    val uiState: StateFlow<TransactionEditUiState> = _uiState.asStateFlow()

    private var initialSnapshot: TransactionEditSnapshot? = null
    // 저장 충돌을 병합할 때 originalExpenseEntity가 갱신되어도 상세에 표시한 기준 행은 유지한다.
    private var displayedSplitExpense: ExpenseEntity? = null

    /** Called only after the user reviews the amount or explicitly confirms undo. */
    internal fun changeSplit(result: SplitBillResult?) {
        val state = _uiState.value
        val row = displayedSplitExpense ?: return
        if (state.isLoading || hasPendingChanges(state) || state.isSaved || state.isDeleted) return
        if (result != null && !canStartSplitBill(state)) return
        _uiState.update { it.copy(isLoading = true) }
        viewModelScope.launch {
            val message = try {
                val saved = if (result == null) splitLedger.undo(row) else splitLedger.apply(listOf(row), result)
                when {
                    !saved -> R.string.transaction_split_recheck
                    result == null -> R.string.split_reverted
                    else -> R.string.split_applied
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                R.string.quick_transaction_save_failed
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            loadExpense(expenseId)
        }
    }

    fun hasPendingChanges(state: TransactionEditUiState): Boolean {
        val original = initialSnapshot ?: return false
        return !state.isSaved && !state.isDeleted && state.toEditSnapshot() != original
    }

    fun isSplitBillCandidate(state: TransactionEditUiState): Boolean =
        state.hasSplitBillSource && state.transactionType == TransactionType.EXPENSE &&
            !state.isLoading && state.loadErrorResId == null && !state.isSaved && !state.isDeleted

    fun canStartSplitBill(state: TransactionEditUiState): Boolean =
        isSplitBillCandidate(state) && initialSnapshot != null && !hasPendingChanges(state)

    /** 진입·공유 모두 상세가 보여 준 원거래와 현재 저장된 결제가 일치하는지 확인한다. */
    suspend fun readSplitBillExpense(): SplitBillExpense? =
        splitBillSource.read(setOf(expenseId)) {
            displayedSplitExpense?.takeIf { canStartSplitBill(_uiState.value) }?.let { sequenceOf(it) }
        }?.get(expenseId)

    /** 원본 entity (수정 시 smsId 등 보존용) */
    private var originalExpenseEntity: ExpenseEntity? = null
    private var originalIncomeEntity: IncomeEntity? = null
    /** 편집 진입 시점에 매칭된 거래처 규칙 (키워드 변경 시 이전 규칙 정리용) */
    private var originalMatchedRule: StoreRuleEntity? = null

    /** 최초 로드 시 타입 (크로스 테이블 이동 판단용) */
    private var originalTransactionType: TransactionType = TransactionType.EXPENSE

    init {
        when {
            incomeId > 0 -> loadIncome(incomeId)
            expenseId > 0 -> loadExpense(expenseId)
            else -> initNewExpense()
        }
    }

    private fun loadExpense(id: Long) {
        viewModelScope.launch {
            val expense = expenseRepository.getExpenseById(id)
            if (expense != null) {
                originalExpenseEntity = expense
                val cal = Calendar.getInstance().apply { timeInMillis = expense.dateTime }
                val type = if (expense.transactionType == "TRANSFER") {
                    TransactionType.TRANSFER
                } else {
                    TransactionType.EXPENSE
                }
                val direction = TransferDirection.fromDbValue(expense.transferDirection)
                originalTransactionType = type

                // StoreRule이 있으면 "동일 거래처 일괄 적용" 체크박스만 사전 체크
                // DB 값(category, isFixed)은 소급 적용 시 이미 반영되어 있으므로 override하지 않음
                // → 사용자가 개별 변경한 DB 값을 존중
                // contains 매칭으로 규칙 조회 (keyword가 storeName에 포함되는 규칙)
                val matchingRule = if (
                    type == TransactionType.EXPENSE ||
                    supportsFixedExpense(type)
                ) {
                    storeRuleRepository.findMatchingRule(expense.storeName.trim())
                } else {
                    null
                }
                originalMatchedRule = matchingRule
                val hasCategoryRule = matchingRule?.category != null
                val hasFixedRule = supportsFixedExpense(type) && matchingRule?.isFixed != null
                val hasStatsExcludeRule = matchingRule?.isExcludedFromStats != null
                val hasSplitBillSource = expense.toSplitBillExpense(0) != null &&
                    splitBillSource.read(setOf(id)) { sequenceOf(expense) }?.containsKey(id) == true
                displayedSplitExpense = expense.takeIf { hasSplitBillSource || it.split != null }

                _uiState.update {
                    it.copy(
                        isNew = false,
                        hasSplitBillSource = hasSplitBillSource,
                        split = expense.split,
                        transactionType = type,
                        isLoading = false,
                        isOwnTransfer = expense.transferPeerSmsId != null,
                        amount = expense.amount.toString(),
                        storeName = expense.storeName,
                        category = expense.category,
                        cardName = expense.cardName,
                        dateMillis = TransactionEditDateTimeMapper.toDatePickerMillis(
                            expense.dateTime
                        ),
                        hour = cal.get(Calendar.HOUR_OF_DAY),
                        minute = cal.get(Calendar.MINUTE),
                        memo = expense.memo ?: "",
                        originalSms = expense.originalSms,
                        isFixed = expense.isFixed && supportsFixedExpense(type),
                        isExcludedFromStats = expense.isExcludedFromStats,
                        transferDirection = direction,
                        applyCategoryToAll = hasCategoryRule,
                        applyFixedToAll = hasFixedRule,
                        applyStatsExcludeToAll = hasStatsExcludeRule,
                        ruleKeyword = matchingRule?.keyword ?: expense.storeName.trim(),
                        categoryEntries = defaultCategoryEntries(type)
                    ).also { loaded -> initialSnapshot = loaded.toEditSnapshot() }
                }
                refreshCategoryEntries(type)
            } else {
                _uiState.update { it.copy(
                    isNew = false,
                    isLoading = false,
                    loadErrorResId = R.string.transaction_edit_not_found
                ) }
            }
        }
    }

    private fun loadIncome(id: Long) {
        viewModelScope.launch {
            val income = incomeRepository.getIncomeById(id)
            if (income != null) {
                originalIncomeEntity = income
                originalMatchedRule = null
                val cal = Calendar.getInstance().apply { timeInMillis = income.dateTime }
                originalTransactionType = TransactionType.INCOME
                _uiState.update {
                    it.copy(
                        isNew = false,
                        transactionType = TransactionType.INCOME,
                        isLoading = false,
                        isOwnTransfer = income.transferPeerSmsId != null,
                        amount = income.amount.toString(),
                        storeName = income.description,
                        category = income.category,
                        incomeType = income.type,
                        source = income.source,
                        dateMillis = TransactionEditDateTimeMapper.toDatePickerMillis(
                            income.dateTime
                        ),
                        hour = cal.get(Calendar.HOUR_OF_DAY),
                        minute = cal.get(Calendar.MINUTE),
                        memo = income.memo ?: "",
                        originalSms = income.originalSms ?: "",
                        isFixed = income.isRecurring,
                        isExcludedFromStats = false,
                        applyStatsExcludeToAll = false,
                        categoryEntries = defaultCategoryEntries(TransactionType.INCOME)
                    )
                }
                initialSnapshot = _uiState.value.toEditSnapshot()
                refreshCategoryEntries(TransactionType.INCOME)
            } else {
                _uiState.update { it.copy(
                    isNew = false,
                    isLoading = false,
                    loadErrorResId = R.string.transaction_edit_not_found
                ) }
            }
        }
    }

    private fun initNewExpense() {
        val cal = Calendar.getInstance().apply { timeInMillis = initialDate }
        originalMatchedRule = null
        originalTransactionType = TransactionType.EXPENSE
        _uiState.update {
            it.copy(
                isNew = true,
                transactionType = TransactionType.EXPENSE,
                isLoading = false,
                dateMillis = TransactionEditDateTimeMapper.toDatePickerMillis(initialDate),
                hour = cal.get(Calendar.HOUR_OF_DAY),
                minute = cal.get(Calendar.MINUTE),
                applyStatsExcludeToAll = false,
                categoryEntries = defaultCategoryEntries(TransactionType.EXPENSE)
            )
        }
        initialSnapshot = _uiState.value.toEditSnapshot()
        refreshCategoryEntries(TransactionType.EXPENSE)
    }

    /**
     * 거래 유형 변경.
     * 타입 변경 시 카테고리를 미분류로 리셋.
     */
    fun setTransactionType(type: TransactionType) {
        if (_uiState.value.split != null) return
        val currentType = _uiState.value.transactionType
        if (currentType == type) return

        _uiState.update { state ->
            when (type) {
                TransactionType.TRANSFER -> state.copy(
                    transactionType = type,
                    category = Category.UNCLASSIFIED.displayName,
                    transferDirection = TransferDirection.WITHDRAWAL,
                    isExcludedFromStats = state.isExcludedFromStats,
                    applyCategoryToAll = false,
                    applyFixedToAll = false,
                    applyStatsExcludeToAll = false,
                    categoryEntries = defaultCategoryEntries(type)
                )
                TransactionType.EXPENSE -> state.copy(
                    transactionType = type,
                    category = Category.UNCLASSIFIED.displayName,
                    transferDirection = null,
                    isExcludedFromStats = state.isExcludedFromStats,
                    applyCategoryToAll = false,
                    applyFixedToAll = false,
                    applyStatsExcludeToAll = false,
                    categoryEntries = defaultCategoryEntries(type)
                )
                TransactionType.INCOME -> state.copy(
                    transactionType = type,
                    category = Category.INCOME_UNCLASSIFIED.displayName,
                    transferDirection = null,
                    isExcludedFromStats = false,
                    applyCategoryToAll = false,
                    applyFixedToAll = false,
                    applyStatsExcludeToAll = false,
                    categoryEntries = defaultCategoryEntries(type)
                )
            }
        }
        refreshCategoryEntries(type)
    }

    fun updateTransferDirection(direction: TransferDirection) {
        _uiState.update { state ->
            state.copy(transferDirection = direction)
        }
    }

    fun updateAmount(value: String) {
        _uiState.update { if (it.split == null) it.copy(amount = value) else it }
    }

    fun updateStoreName(value: String) {
        _uiState.update { it.copy(storeName = value) }
    }

    fun updateCategory(value: String) {
        _uiState.update { it.copy(category = value) }
    }

    fun showCategoryPicker() {
        refreshCategoryEntries()
        _uiState.update { it.copy(showCategoryPicker = true) }
    }

    fun dismissCategoryPicker() {
        _uiState.update {
            it.copy(
                showCategoryPicker = false,
                showAddCategoryDialog = false
            )
        }
    }

    fun selectCategory(value: String?) {
        _uiState.update { state ->
            state.copy(
                category = value ?: state.category,
                showCategoryPicker = false,
                showAddCategoryDialog = false
            )
        }
    }

    fun showAddCategoryDialog() {
        _uiState.update {
            it.copy(
                showAddCategoryDialog = true,
                addCategoryEmoji = "\uD83D\uDCE6",
                addCategoryName = "",
                addCategoryErrorResId = null
            )
        }
    }

    fun dismissAddCategoryDialog() {
        _uiState.update { it.copy(showAddCategoryDialog = false) }
    }

    fun updateAddCategoryEmoji(emoji: String) {
        _uiState.update { it.copy(addCategoryEmoji = emoji) }
    }

    fun updateAddCategoryName(name: String) {
        _uiState.update { it.copy(addCategoryName = name, addCategoryErrorResId = null) }
    }

    fun addCategoryFromPicker() {
        val state = _uiState.value
        val name = state.addCategoryName.trim()

        if (name.isBlank()) {
            _uiState.update {
                it.copy(addCategoryErrorResId = R.string.category_settings_error_name_required)
            }
            return
        }

        viewModelScope.launch {
            val type = state.transactionType.toCategoryType()
            val isDuplicate = customCategoryRepository.isDuplicate(name, type)
            if (isDuplicate) {
                _uiState.update {
                    it.copy(addCategoryErrorResId = R.string.category_settings_error_duplicate)
                }
                return@launch
            }

            customCategoryRepository.add(name, state.addCategoryEmoji, type)
            categoryProvider.invalidateCache()
            val entries = loadCategoryEntries(type)
            dataRefreshEvent.emit(DataRefreshEvent.RefreshType.CATEGORY_UPDATED)
            _uiState.update {
                it.copy(
                    category = name,
                    categoryEntries = entries,
                    showCategoryPicker = false,
                    showAddCategoryDialog = false,
                    addCategoryName = "",
                    addCategoryErrorResId = null
                )
            }
        }
    }

    fun updateIncomeType(value: String) {
        _uiState.update { it.copy(incomeType = value) }
    }

    fun updateSource(value: String) {
        _uiState.update { it.copy(source = value) }
    }

    fun updateDate(millis: Long) {
        _uiState.update { it.copy(dateMillis = millis) }
    }

    fun updateTime(hour: Int, minute: Int) {
        _uiState.update { it.copy(hour = hour, minute = minute) }
    }

    fun updateMemo(value: String) {
        _uiState.update { it.copy(memo = value) }
    }

    fun updateIsFixed(value: Boolean) {
        _uiState.update { it.copy(isFixed = value) }
    }

    fun updateStatsExcluded(value: Boolean) {
        _uiState.update { it.copy(isExcludedFromStats = value) }
    }

    fun updateApplyCategoryToAll(value: Boolean) {
        _uiState.update { state ->
            state.copy(
                applyCategoryToAll = value,
                ruleKeyword = if (value && state.ruleKeyword.isBlank()) {
                    state.storeName.trim()
                } else {
                    state.ruleKeyword
                }
            )
        }
    }

    fun updateApplyFixedToAll(value: Boolean) {
        _uiState.update { state ->
            state.copy(
                applyFixedToAll = value,
                ruleKeyword = if (value && state.ruleKeyword.isBlank()) {
                    state.storeName.trim()
                } else {
                    state.ruleKeyword
                }
            )
        }
    }

    fun updateApplyStatsExcludeToAll(value: Boolean) {
        _uiState.update { state ->
            state.copy(
                applyStatsExcludeToAll = value,
                ruleKeyword = if (value && state.ruleKeyword.isBlank()) {
                    state.storeName.trim()
                } else {
                    state.ruleKeyword
                }
            )
        }
    }

    fun updateRuleKeyword(value: String) {
        _uiState.update { it.copy(ruleKeyword = value) }
    }

    fun save() {
        val state = _uiState.value
        if (state.isLoading || state.loadErrorResId != null) return
        when (state.transactionType) {
            TransactionType.INCOME -> saveAsIncome(state)
            TransactionType.EXPENSE, TransactionType.TRANSFER -> saveAsExpense(state)
        }
    }

    /**
     * 지출/이체로 저장.
     * 원래 수입이었던 거래를 지출/이체로 전환하는 경우 IncomeEntity 삭제 후 ExpenseEntity 생성.
     */
    private fun saveAsExpense(state: TransactionEditUiState) {
        val amount = state.amount.replace(",", "").toIntOrNull()
        if (amount == null || amount <= 0 || state.storeName.isBlank()) {
            snackbarBus.show(context.getString(R.string.transaction_edit_input_required))
            return
        }

        viewModelScope.launch {
            try {
                var storeRuleSyncFailed = false
                val saved = database.withTransaction {
                    val latestState = resolveSaveState(state) ?: return@withTransaction false
                    val dateTime = resolveSaveDateTime(state, latestState)
                    val state = latestState
                    val amount = state.amount.replace(",", "").toInt()
                    val txType = if (state.transactionType == TransactionType.TRANSFER) "TRANSFER" else "EXPENSE"
                    val txDirection = state.transferDirection?.dbValue ?: ""
                    val effectiveIsFixed = state.isFixed && supportsFixedExpense(state.transactionType)

                    // 수입 → 지출/이체 크로스 테이블 이동 (insert 먼저, delete 후 — 원자성 보장)
                    if (originalTransactionType == TransactionType.INCOME && !state.isNew) {
                        val entity = ExpenseEntity(
                            amount = amount,
                            storeName = state.storeName.trim(),
                            category = state.category,
                            cardName = state.cardName.trim(),
                            dateTime = dateTime,
                            originalSms = state.originalSms,
                            smsId = originalIncomeEntity?.smsId ?: "manual_${System.currentTimeMillis()}",
                            senderAddress = originalIncomeEntity?.senderAddress ?: "",
                            memo = state.memo.ifBlank { null },
                            isFixed = effectiveIsFixed,
                            isExcludedFromStats = state.isExcludedFromStats,
                            transactionType = txType,
                            transferDirection = txDirection
                        )
                        expenseRepository.insert(entity)
                        if (incomeId > 0) {
                            incomeRepository.deleteById(incomeId)
                        }
                    } else if (state.isNew) {
                        val entity = ExpenseEntity(
                            amount = amount,
                            storeName = state.storeName.trim(),
                            category = state.category,
                            cardName = state.cardName.trim(),
                            dateTime = dateTime,
                            originalSms = "",
                            smsId = "manual_${System.currentTimeMillis()}",
                            memo = state.memo.ifBlank { null },
                            isFixed = effectiveIsFixed,
                            isExcludedFromStats = state.isExcludedFromStats,
                            transactionType = txType,
                            transferDirection = txDirection
                        )
                        expenseRepository.insert(entity)
                    } else {
                        val orig = originalExpenseEntity ?: return@withTransaction false
                        val updated = orig.copy(
                            amount = amount,
                            storeName = state.storeName.trim(),
                            category = state.category,
                            cardName = state.cardName.trim(),
                            dateTime = dateTime,
                            isFixed = effectiveIsFixed,
                            isExcludedFromStats = state.isExcludedFromStats,
                            memo = state.memo.ifBlank { null },
                            transactionType = txType,
                            transferDirection = txDirection
                        )
                        expenseRepository.update(updated)
                    }

                    true
                }
                if (!saved) {
                    showMissingTransaction()
                    return@launch
                }
                val effectiveIsFixed = state.isFixed && supportsFixedExpense(state.transactionType)

                val trimmedStore = state.storeName.trim()
                val ruleKeyword = state.ruleKeyword.trim().ifBlank { trimmedStore }
                val supportsFixedRuleEditing = supportsFixedExpense(state.transactionType)
                val shouldSyncStoreRule = !state.isNew && hasStoreRuleChanges(state) &&
                    ruleKeyword.isNotBlank() &&
                    (
                        state.applyCategoryToAll ||
                            originalMatchedRule?.category != null ||
                            (
                                supportsFixedRuleEditing &&
                                    (state.applyFixedToAll || originalMatchedRule?.isFixed != null)
                                ) ||
                            state.applyStatsExcludeToAll ||
                            originalMatchedRule?.isExcludedFromStats != null
                        )

                if (shouldSyncStoreRule) {
                    try {
                        val keywordRule = storeRuleRepository.getByKeyword(ruleKeyword)
                        val previousRule = originalMatchedRule?.takeIf { matched ->
                            !matched.keyword.equals(ruleKeyword, ignoreCase = true)
                        } ?: keywordRule ?: originalMatchedRule
                        val newRule = if (
                            state.applyCategoryToAll ||
                            state.applyFixedToAll ||
                            state.applyStatsExcludeToAll
                        ) {
                            StoreRuleEntity(
                                id = keywordRule?.id ?: previousRule?.id ?: 0,
                                keyword = ruleKeyword,
                                category = if (state.applyCategoryToAll) state.category else null,
                                isFixed = if (state.applyFixedToAll) effectiveIsFixed else null,
                                isExcludedFromStats = if (state.applyStatsExcludeToAll) {
                                    state.isExcludedFromStats
                                } else {
                                    null
                                },
                                createdAt = keywordRule?.createdAt ?: previousRule?.createdAt ?: System.currentTimeMillis()
                            )
                        } else {
                            null
                        }

                        // 명시적인 일괄 변경은 규칙 값이 같아도 단건 예외에 다시 적용해야 한다.
                        storeRuleSyncService.applyRuleChange(
                            previousRule = previousRule,
                            newRule = newRule
                        )
                        originalMatchedRule = newRule
                    } catch (e: Exception) {
                        storeRuleSyncFailed = true
                    }
                }

                dataRefreshEvent.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
                snackbarBus.show(
                    context.getString(
                        if (storeRuleSyncFailed) {
                            R.string.transaction_edit_saved_rule_failed
                        } else {
                            R.string.transaction_edit_saved
                        }
                    )
                )
                _uiState.update { it.copy(isSaved = true) }
            } catch (_: SplitChanged) {
                snackbarBus.show(context.getString(R.string.transaction_split_recheck))
            } catch (e: Exception) {
                snackbarBus.show(context.getString(R.string.transaction_edit_save_failed))
            }
        }
    }

    /**
     * 수입으로 저장.
     * 원래 지출/이체였던 거래를 수입으로 전환하는 경우 ExpenseEntity 삭제 후 IncomeEntity 생성.
     */
    private fun saveAsIncome(state: TransactionEditUiState) {
        val amount = state.amount.replace(",", "").toIntOrNull()
        if (amount == null || amount <= 0) {
            snackbarBus.show(context.getString(R.string.transaction_edit_income_input_required))
            return
        }

        viewModelScope.launch {
            try {
                val saved = database.withTransaction {
                    val latestState = resolveSaveState(state) ?: return@withTransaction false
                    val dateTime = resolveSaveDateTime(state, latestState)
                    val state = latestState
                    val amount = state.amount.replace(",", "").toInt()
                    // 지출/이체 → 수입 크로스 테이블 이동 (insert 먼저, delete 후 — 원자성 보장)
                    if (originalTransactionType != TransactionType.INCOME && !state.isNew) {
                        val entity = IncomeEntity(
                            amount = amount,
                            type = state.incomeType.trim().ifBlank {
                                context.getString(R.string.income_type_default)
                            },
                            source = state.source.trim(),
                            description = state.storeName.trim(),
                            isRecurring = state.isFixed,
                            dateTime = dateTime,
                            originalSms = state.originalSms.ifBlank { null },
                            smsId = originalExpenseEntity?.smsId,
                            senderAddress = originalExpenseEntity?.senderAddress ?: "",
                            memo = state.memo.ifBlank { null },
                            category = state.category
                        )
                        incomeRepository.insert(entity)
                        if (expenseId > 0) {
                            expenseRepository.deleteById(expenseId)
                        }
                    } else if (state.isNew) {
                        val entity = IncomeEntity(
                            amount = amount,
                            type = state.incomeType.trim().ifBlank {
                                context.getString(R.string.income_type_default)
                            },
                            source = state.source.trim(),
                            description = state.storeName.trim(),
                            isRecurring = state.isFixed,
                            dateTime = dateTime,
                            memo = state.memo.ifBlank { null },
                            category = state.category
                        )
                        incomeRepository.insert(entity)
                    } else {
                        val orig = originalIncomeEntity ?: return@withTransaction false
                        val type = state.incomeType.trim().ifBlank { orig.type }
                        val updated = orig.copy(
                            amount = amount,
                            type = type,
                            refundExpenseSmsId = orig.refundExpenseSmsId.takeIf { type == "환불" },
                            source = state.source.trim(),
                            description = state.storeName.trim(),
                            isRecurring = state.isFixed,
                            dateTime = dateTime,
                            memo = state.memo.ifBlank { null },
                            category = state.category
                        )
                        incomeRepository.update(updated)
                    }

                    true
                }
                if (!saved) {
                    showMissingTransaction()
                    return@launch
                }

                val ruleKeyword = state.ruleKeyword.trim().ifBlank { state.storeName.trim() }
                if (!state.isNew && ruleKeyword.isNotBlank()) {
                    if (state.applyCategoryToAll) {
                        incomeRepository.updateCategoryByKeyword(ruleKeyword, state.category)
                    }
                    if (state.applyFixedToAll) {
                        incomeRepository.updateRecurringByKeyword(ruleKeyword, state.isFixed)
                    }
                }

                dataRefreshEvent.emit(DataRefreshEvent.RefreshType.TRANSACTION_ADDED)
                snackbarBus.show(context.getString(R.string.transaction_edit_saved))
                _uiState.update { it.copy(isSaved = true) }
            } catch (_: SplitChanged) {
                snackbarBus.show(context.getString(R.string.transaction_split_recheck))
            } catch (e: Exception) {
                snackbarBus.show(context.getString(R.string.transaction_edit_save_failed))
            }
        }
    }

    private fun hasStoreRuleChanges(state: TransactionEditUiState): Boolean {
        val initial = initialSnapshot ?: return false
        val keyword = state.ruleKeyword.trim().ifBlank { state.storeName.trim() }
        val initialKeyword = initial.ruleKeyword.trim().ifBlank { initial.storeName.trim() }
        return state.transactionType != initial.transactionType ||
            keyword != initialKeyword ||
            state.applyCategoryToAll != initial.applyCategoryToAll ||
            state.applyFixedToAll != initial.applyFixedToAll ||
            state.applyStatsExcludeToAll != initial.applyStatsExcludeToAll ||
            (state.applyCategoryToAll && state.category != initial.category) ||
            (state.applyFixedToAll && state.isFixed != initial.isFixed) ||
            (state.applyStatsExcludeToAll && state.isExcludedFromStats != initial.isExcludedFromStats)
    }

    /** DB transaction 안에서 읽어야 원본 확인과 유형 전환 사이에 삭제가 끼어들지 않는다. */
    private suspend fun resolveSaveState(state: TransactionEditUiState): TransactionEditUiState? {
        if (state.isNew) return state
        val initial = initialSnapshot ?: return null
        val typeChanged = state.transactionType != initial.transactionType

        // 편집자가 실제로 바꾼 필드만 덮어쓰고 알림/다른 화면에서 바뀐 값은 유지한다.
        fun <T> merge(input: T, original: T, latest: T): T =
            if (input != original) input else latest

        val latestDateTime: Long
        val merged = if (originalTransactionType == TransactionType.INCOME) {
            val latest = incomeRepository.getIncomeById(incomeId) ?: return null
            originalIncomeEntity = latest
            latestDateTime = latest.dateTime
            state.copy(
                amount = merge(state.amount, initial.amount, latest.amount.toString()),
                storeName = merge(state.storeName, initial.storeName, latest.description),
                category = if (typeChanged) state.category else merge(state.category, initial.category, latest.category),
                incomeType = merge(state.incomeType, initial.incomeType, latest.type),
                source = merge(state.source, initial.source, latest.source),
                memo = merge(state.memo, initial.memo, latest.memo.orEmpty()),
                isFixed = merge(state.isFixed, initial.isFixed, latest.isRecurring),
                originalSms = latest.originalSms.orEmpty()
            )
        } else {
            val latest = expenseRepository.getExpenseById(expenseId) ?: return null
            // A second screen may have applied a split while the amount or type was being edited.
            if (latest.split != null && (typeChanged || state.amount != initial.amount)) throw SplitChanged()
            originalExpenseEntity = latest
            latestDateTime = latest.dateTime
            val latestType = if (latest.transactionType == "TRANSFER") {
                TransactionType.TRANSFER
            } else {
                TransactionType.EXPENSE
            }
            state.copy(
                transactionType = if (typeChanged) state.transactionType else latestType,
                amount = merge(state.amount, initial.amount, latest.amount.toString()),
                storeName = merge(state.storeName, initial.storeName, latest.storeName),
                category = if (typeChanged) state.category else merge(state.category, initial.category, latest.category),
                cardName = merge(state.cardName, initial.cardName, latest.cardName),
                memo = merge(state.memo, initial.memo, latest.memo.orEmpty()),
                isFixed = merge(state.isFixed, initial.isFixed, latest.isFixed),
                isExcludedFromStats = if (state.transactionType == TransactionType.INCOME) {
                    false
                } else {
                    merge(state.isExcludedFromStats, initial.isExcludedFromStats, latest.isExcludedFromStats)
                },
                transferDirection = if (typeChanged || state.transferDirection?.dbValue != initial.transferDirection) {
                    state.transferDirection
                } else {
                    TransferDirection.fromDbValue(latest.transferDirection)
                },
                originalSms = latest.originalSms
            )
        }
        val calendar = Calendar.getInstance().apply { timeInMillis = latestDateTime }
        val timeChanged = state.hour != initial.hour || state.minute != initial.minute
        return merged.copy(
            dateMillis = merge(state.dateMillis, initial.dateMillis,
                TransactionEditDateTimeMapper.toDatePickerMillis(latestDateTime)),
            hour = if (timeChanged) state.hour else calendar.get(Calendar.HOUR_OF_DAY),
            minute = if (timeChanged) state.minute else calendar.get(Calendar.MINUTE)
        )
    }

    private fun resolveSaveDateTime(
        input: TransactionEditUiState,
        merged: TransactionEditUiState
    ): Long {
        val initial = initialSnapshot
        if (!input.isNew && initial != null &&
            input.dateMillis == initial.dateMillis && input.hour == initial.hour && input.minute == initial.minute
        ) {
            // 날짜/시간을 편집하지 않았다면 정본의 초·밀리초까지 그대로 보존한다.
            val latest = if (originalTransactionType == TransactionType.INCOME) {
                originalIncomeEntity?.dateTime
            } else {
                originalExpenseEntity?.dateTime
            }
            if (latest != null) return latest
        }
        return TransactionEditDateTimeMapper.buildDateTime(merged.dateMillis, merged.hour, merged.minute)
    }

    private class SplitChanged : Exception()

    private fun showMissingTransaction() {
        _uiState.update { it.copy(loadErrorResId = R.string.transaction_edit_not_found) }
        snackbarBus.show(context.getString(R.string.transaction_edit_not_found))
    }

    fun delete() {
        viewModelScope.launch {
            try {
                // 원래 타입 기준으로 삭제 (전환 전 원본 삭제)
                val target = when (originalTransactionType) {
                    TransactionType.INCOME -> {
                        if (incomeId <= 0) return@launch
                        TransactionTarget.Income(incomeId)
                    }
                    TransactionType.EXPENSE, TransactionType.TRANSFER -> {
                        if (expenseId <= 0) return@launch
                        TransactionTarget.Expense(expenseId)
                    }
                }
                if (!transactionQuickActionService.delete(target)) {
                    showMissingTransaction()
                    return@launch
                }
                snackbarBus.show(context.getString(R.string.transaction_edit_deleted))
                _uiState.update { it.copy(isDeleted = true) }
            } catch (e: Exception) {
                snackbarBus.show(context.getString(R.string.transaction_edit_delete_failed))
            }
        }
    }

    // ===== 화면별 온보딩 =====

    fun hasSeenScreenOnboardingFlow(screenId: String) =
        settingsDataStore.hasSeenScreenOnboardingFlow(screenId)

    fun markScreenOnboardingSeen(screenId: String) {
        viewModelScope.launch {
            settingsDataStore.setScreenOnboardingSeen(screenId)
        }
    }

    private fun supportsFixedExpense(transactionType: TransactionType): Boolean {
        return transactionType == TransactionType.EXPENSE ||
            transactionType == TransactionType.TRANSFER
    }

    private fun refreshCategoryEntries(transactionType: TransactionType = _uiState.value.transactionType) {
        viewModelScope.launch {
            val type = transactionType.toCategoryType()
            val entries = loadCategoryEntries(type)
            _uiState.update { state ->
                if (state.transactionType.toCategoryType() == type) {
                    state.copy(categoryEntries = entries)
                } else {
                    state
                }
            }
        }
    }

    private suspend fun loadCategoryEntries(type: CategoryType): List<CategoryInfo> {
        return when (type) {
            CategoryType.EXPENSE -> categoryProvider.getExpenseEntries()
            CategoryType.INCOME -> categoryProvider.getIncomeEntries()
            CategoryType.TRANSFER -> categoryProvider.getTransferEntries()
        }
    }

    private fun defaultCategoryEntries(transactionType: TransactionType): List<CategoryInfo> {
        return when (transactionType) {
            TransactionType.EXPENSE -> Category.expenseEntries
            TransactionType.INCOME -> Category.incomeEntries
            TransactionType.TRANSFER -> Category.transferEntries
        }
    }

    private fun TransactionType.toCategoryType(): CategoryType {
        return when (this) {
            TransactionType.EXPENSE -> CategoryType.EXPENSE
            TransactionType.INCOME -> CategoryType.INCOME
            TransactionType.TRANSFER -> CategoryType.TRANSFER
        }
    }
}

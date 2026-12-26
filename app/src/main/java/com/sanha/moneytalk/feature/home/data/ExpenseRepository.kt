package com.sanha.moneytalk.feature.home.data

import com.sanha.moneytalk.core.database.dao.CategorySum
import com.sanha.moneytalk.core.database.dao.DailySum
import com.sanha.moneytalk.core.database.dao.ExpenseDao
import com.sanha.moneytalk.core.database.dao.ExpenseIngestionResult
import com.sanha.moneytalk.core.database.dao.MonthlySum
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.withIngestedTransferDirection
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.recurring.withRecurringRule
import com.sanha.moneytalk.core.sms.TransactionSemanticDedupe
import com.sanha.moneytalk.core.util.CardNameNormalizer
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 지출 데이터 Repository
 *
 * Room DB의 ExpenseDao를 감싸는 레이어로, 지출 관련 모든 데이터 작업을 처리합니다.
 * ViewModel에서 직접 DAO를 사용하지 않고 이 Repository를 통해 데이터에 접근합니다.
 *
 * 주요 기능:
 * - 지출 데이터 CRUD (생성, 조회, 수정, 삭제)
 * - 기간별/카테고리별/카드별 필터링 조회
 * - 통계 데이터 집계 (일별, 월별, 카테고리별 합계)
 * - 중복 데이터 관리
 */
@Singleton
class ExpenseRepository @Inject constructor(
    private val expenseDao: ExpenseDao,
    private val settings: SettingsDataStore? = null
) {
    /** 모든 지출 목록을 Flow로 조회 (실시간 관찰) */
    fun getAllExpenses(): Flow<List<ExpenseEntity>> = expenseDao.getAllExpenses()

    /**
     * 특정 기간의 지출 목록 조회 (Flow)
     * @param startTime 시작 시간 (밀리초)
     * @param endTime 종료 시간 (밀리초)
     */
    fun getExpensesByDateRange(startTime: Long, endTime: Long): Flow<List<ExpenseEntity>> =
        expenseDao.getExpensesByDateRange(startTime, endTime)

    /**
     * 특정 기간의 지출 목록 조회 (일회성, suspend)
     * Pull-to-Refresh나 즉시 데이터가 필요한 경우 사용
     */
    suspend fun getExpensesByDateRangeOnce(startTime: Long, endTime: Long): List<ExpenseEntity> =
        expenseDao.getExpensesByDateRangeOnce(startTime, endTime)

    /** 특정 카테고리의 지출 목록 조회 (Flow) */
    fun getExpensesByCategory(category: String): Flow<List<ExpenseEntity>> =
        expenseDao.getExpensesByCategory(category)

    /**
     * 다중 조건 필터 조회 (Flow)
     * 카드명, 카테고리가 null이면 해당 조건 무시
     */
    fun getExpensesFiltered(
        cardName: String?,
        category: String?,
        startTime: Long,
        endTime: Long
    ): Flow<List<ExpenseEntity>> =
        expenseDao.getExpensesFiltered(cardName, category, startTime, endTime)

    /** 대 카테고리 포함 필터링 (소 카테고리도 포함) */
    fun getExpensesFilteredByCategories(
        cardName: String?,
        categories: List<String>,
        startTime: Long,
        endTime: Long
    ): Flow<List<ExpenseEntity>> =
        expenseDao.getExpensesFilteredByCategories(cardName, categories, startTime, endTime)

    /** 지출 항목 삽입 (신규) */
    suspend fun insert(expense: ExpenseEntity): Long = expenseDao.insert(expense)

    /** 여러 지출 항목 일괄 삽입 */
    suspend fun insertAll(expenses: List<ExpenseEntity>) = expenseDao.insertAll(expenses)

    /** 자동 수집 전용. 수동 입력/백업 복원은 기존 insert 경로를 사용한다. */
    suspend fun insertIngested(
        expense: ExpenseEntity,
        reconcileExisting: Boolean = false,
        keepDuplicateCategory: Boolean = false
    ): ExpenseIngestionResult {
        val rules = settings?.recurring?.rulesForIngestion().orEmpty()
        val row = expense.withIngestedTransferDirection().withRecurringRule(rules)
        return expenseDao.insertIngested(row, reconcileExisting, keepDuplicateCategory)
    }

    suspend fun insertAllIngested(expenses: List<ExpenseEntity>): List<ExpenseIngestionResult> {
        val rules = settings?.recurring?.rulesForIngestion().orEmpty()
        val rows = expenses.map { it.withIngestedTransferDirection().withRecurringRule(rules) }
        return expenseDao.insertAllIngested(rows)
    }

    /** 지출 항목 수정 */
    suspend fun update(expense: ExpenseEntity) = expenseDao.update(expense)

    /** 지출 항목 삭제 (엔티티 기준) */
    suspend fun delete(expense: ExpenseEntity) = expenseDao.delete(expense)

    /** 지출 항목 삭제 (ID 기준) */
    suspend fun deleteById(id: Long) = expenseDao.deleteById(id)

    /** ID로 지출 항목 조회 */
    suspend fun getExpenseById(id: Long): ExpenseEntity? = expenseDao.getExpenseById(id)

    suspend fun getExpensesByIds(ids: Collection<Long>): List<ExpenseEntity> =
        ids.distinct().chunked(500).flatMap { expenseDao.getExpensesByIds(it) }
            .sortedWith(compareByDescending<ExpenseEntity> { it.dateTime }.thenByDescending { it.id })

    /** 메모 수정 */
    suspend fun updateMemo(expenseId: Long, memo: String?): Int =
        expenseDao.updateMemo(expenseId, memo)

    /** 가게명 수정 */
    suspend fun updateStoreName(expenseId: Long, newStoreName: String): Int =
        expenseDao.updateStoreName(expenseId, newStoreName)

    /** 금액 수정 */
    suspend fun updateAmount(expenseId: Long, newAmount: Int): Int =
        expenseDao.updateAmount(expenseId, newAmount)

    /** SMS ID로 지출 항목 조회 (중복 체크용) */
    suspend fun getExpenseBySmsId(smsId: String): ExpenseEntity? =
        expenseDao.getExpenseBySmsId(smsId)

    suspend fun getExpensesBySmsIds(smsIds: List<String>): List<ExpenseEntity> =
        if (smsIds.isEmpty()) emptyList() else expenseDao.getExpensesBySmsIds(smsIds)

    /** SMS ID 존재 여부 확인 (중복 방지) */
    suspend fun existsBySmsId(smsId: String): Boolean = expenseDao.existsBySmsId(smsId)

    /** 모든 SMS ID 조회 (배치 중복 체크용 인메모리 Set 구성) */
    suspend fun getAllSmsIds(): Set<String> = expenseDao.getAllSmsIds().toHashSet()

    /** 주어진 smsId 목록 중 이미 저장된 항목 조회 (중복 체크 최적화) */
    suspend fun getExistingSmsIds(smsIds: List<String>): Set<String> =
        expenseDao.getExistingSmsIds(smsIds).toHashSet()

    /** 전체 지출 건수 조회 */
    suspend fun getExpenseCount(): Int = expenseDao.getExpenseCount()

    // ========================
    // 통계 집계 메소드
    // ========================

    /** 기간 + 카테고리 목록으로 지출 조회 (일회성, 채팅 쿼리용) */
    suspend fun getExpensesByCategoriesAndDateRangeOnce(
        categories: List<String>,
        startTime: Long,
        endTime: Long
    ): List<ExpenseEntity> =
        expenseDao.getExpensesByCategoriesAndDateRangeOnce(categories, startTime, endTime)

    /** 기간 + 카테고리 목록으로 총 지출 합산 (채팅 쿼리용) */
    suspend fun getTotalExpenseByCategoriesAndDateRange(
        categories: List<String>,
        startTime: Long,
        endTime: Long
    ): Int =
        expenseDao.getTotalExpenseByCategoriesAndDateRange(categories, startTime, endTime) ?: 0

    /** 특정 기간의 총 지출 금액 합계 */
    suspend fun getTotalExpenseByDateRange(startTime: Long, endTime: Long): Int =
        expenseDao.getTotalExpenseByDateRange(startTime, endTime) ?: 0

    /** 특정 기간의 카테고리별 지출 합계 (차트/통계용) */
    suspend fun getExpenseSumByCategory(startTime: Long, endTime: Long): List<CategorySum> =
        expenseDao.getExpenseSumByCategory(startTime, endTime)

    /** 최근 지출 N건 조회 */
    suspend fun getRecentExpenses(limit: Int): List<ExpenseEntity> =
        expenseDao.getRecentExpenses(limit)

    /** 모든 카드명 목록 조회 (필터 드롭다운용) */
    suspend fun getAllCardNames(): List<String> =
        expenseDao.getAllCardNames()

    /** 저장된 카드명을 현재 정규화 규칙에 맞게 보정 */
    suspend fun normalizeStoredCardNames(): Int {
        var updatedCount = 0
        for (cardName in expenseDao.getAllCardNames()) {
            val normalized = CardNameNormalizer.normalize(cardName)
            if (normalized.isNotBlank() && normalized != cardName) {
                updatedCount += expenseDao.updateCardName(cardName, normalized)
            }
        }
        return updatedCount
    }

    /** 카드별 지출 건수 포함 카드명 목록 (OwnedCard seenCount 계산용) */
    suspend fun getAllCardNamesWithDuplicates(): List<String> =
        expenseDao.getAllCardNamesWithDuplicates()

    /** 모든 카테고리 목록 조회 (필터 드롭다운용) */
    suspend fun getAllCategories(): List<String> =
        expenseDao.getAllCategories()

    /** 일별 지출 합계 조회 (차트용) */
    suspend fun getDailyTotals(startTime: Long, endTime: Long): List<DailySum> =
        expenseDao.getDailyTotals(startTime, endTime)

    /** 월별 지출 합계 조회 (차트용) */
    suspend fun getMonthlyTotals(): List<MonthlySum> =
        expenseDao.getMonthlyTotals()

    // ========================
    // 백업/복원 관련 메소드
    // ========================

    /** 모든 지출 데이터 한번에 조회 (백업용) */
    suspend fun getAllExpensesOnce(): List<ExpenseEntity> =
        expenseDao.getAllExpensesOnce()

    /** 모든 지출 데이터 삭제 (복원 전 초기화용) */
    suspend fun deleteAll() = expenseDao.deleteAll()

    // ========================
    // 가게명 기반 조회/수정 메소드
    // ========================

    /** 가게명으로 지출 조회 */
    suspend fun getExpensesByStoreName(storeName: String): List<ExpenseEntity> =
        expenseDao.getExpensesByStoreName(storeName)

    /** 가게명에 키워드가 포함된 지출 조회 (LIKE 검색) */
    suspend fun getExpensesByStoreNameContaining(keyword: String): List<ExpenseEntity> =
        expenseDao.getExpensesByStoreNameContaining(keyword)

    // ========================
    // 카테고리 분류 관련 메소드
    // ========================

    /** 미분류("기타") 항목 조회 (Gemini 분류 대상) */
    suspend fun getUncategorizedExpenses(limit: Int): List<ExpenseEntity> =
        expenseDao.getUncategorizedExpenses(limit)

    suspend fun classifyUnclassifiedStore(storeName: String, newCategory: String): Int =
        expenseDao.classifyUnclassifiedStore(storeName, newCategory)

    /** 가게명으로 카테고리 일괄 변경 (학습 효과: 동일 가게 모두 변경) */
    suspend fun updateCategoryByStoreName(storeName: String, newCategory: String): Int =
        expenseDao.updateCategoryByStoreName(storeName, newCategory)

    /** 키워드 포함 가게명 카테고리 일괄 변경 */
    suspend fun updateCategoryByStoreNameContaining(keyword: String, newCategory: String): Int =
        expenseDao.updateCategoryByStoreNameContaining(keyword, newCategory)

    /** 특정 ID의 카테고리 변경 */
    suspend fun updateCategoryById(expenseId: Long, newCategory: String): Int =
        expenseDao.updateCategoryById(expenseId, newCategory)

    /** 가게명으로 고정지출 일괄 변경 (정확 일치) */
    suspend fun updateFixedByStoreName(storeName: String, isFixed: Boolean): Int =
        expenseDao.updateFixedByStoreName(storeName, isFixed)

    /** 키워드 포함 가게명의 고정지출 일괄 변경 */
    suspend fun updateFixedByStoreNameContaining(keyword: String, isFixed: Boolean): Int =
        expenseDao.updateFixedByStoreNameContaining(keyword, isFixed)

    /** 특정 ID의 고정지출 여부 변경 */
    suspend fun updateFixedById(expenseId: Long, isFixed: Boolean): Int =
        expenseDao.updateFixedById(expenseId, isFixed)

    /** 특정 ID의 통계 제외 여부 변경 */
    suspend fun updateStatsExcludedById(expenseId: Long, isExcluded: Boolean): Int =
        expenseDao.updateStatsExcludedById(expenseId, isExcluded)

    /** 특정 카테고리의 지출 조회 (일회성) */
    suspend fun getExpensesByCategoryOnce(category: String): List<ExpenseEntity> =
        expenseDao.getExpensesByCategoryOnce(category)

    /** 가게명 기준 이체 일괄 업데이트 (미분류 항목만) */
    suspend fun updateTransferByStoreName(
        storeName: String,
        category: String,
        transactionType: String,
        transferDirection: String
    ): Int = expenseDao.updateTransferByStoreName(storeName, category, transactionType, transferDirection)

    // ========================
    // 중복 데이터 관리 메소드
    // ========================

    /** 중복 데이터 조회 (정확 중복 + SMS/앱 알림 교차 소스 중복) */
    suspend fun getDuplicateExpenses(): List<ExpenseEntity> {
        val exactDuplicates = expenseDao.getDuplicateExpenses()
        val sourceDuplicates = findSourceDuplicates(expenseDao.getAllExpensesOnce())
            .map { it.second }.filterNot { it.split != null }
        return (exactDuplicates + sourceDuplicates).distinctBy { it.id }
    }

    /**
     * 중복 데이터 삭제
     * 정확 중복은 보존 우선순위에 따라 삭제하고, SMS/앱 알림 교차 소스 중복은 앱 알림 행을 삭제
     * @return 삭제된 항목 수
     */
    suspend fun deleteDuplicates(): Int {
        val exactDeleted = expenseDao.deleteDuplicates()
        val sourceDuplicates = findSourceDuplicates(expenseDao.getAllExpensesOnce())
        return exactDeleted + sourceDuplicates.count { (keep, remove) -> expenseDao.mergeSourceDuplicate(keep, remove) }
    }

    private suspend fun findSourceDuplicates(expenses: List<ExpenseEntity>): List<Pair<ExpenseEntity, ExpenseEntity>> {
        val duplicates = mutableMapOf<Long, Pair<ExpenseEntity, ExpenseEntity>>()
        val groupedExpenses = expenses
            .filter { it.id > 0L }
            .groupBy { expense ->
                val normalizedCard = CardNameNormalizer.normalize(expense.cardName)
                    .ifBlank { expense.cardName }
                expense.amount to normalizedCard
            }

        groupedExpenses.values.forEach { group ->
            val sortedGroup = group.sortedBy { it.dateTime }
            sortedGroup.forEachIndexed { index, current ->
                if (current.id in duplicates) return@forEachIndexed

                for (nextIndex in index + 1 until sortedGroup.size) {
                    val next = sortedGroup[nextIndex]
                    val timeDiff = next.dateTime - current.dateTime
                    if (timeDiff > TransactionSemanticDedupe.CROSS_SOURCE_WINDOW_MS) {
                        break
                    }
                    if (next.id in duplicates) continue
                    val (keep, remove) = when {
                        TransactionSemanticDedupe.isSameSmsRedelivery(current, next) -> {
                            if (current.memo.isNullOrBlank() && !next.memo.isNullOrBlank()) next to current else current to next
                        }
                        TransactionSemanticDedupe.isPotentialCrossSourceDuplicate(current, next) -> {
                            if (TransactionSemanticDedupe.isAppGenerated(current)) next to current else current to next
                        }
                        else -> continue
                    }
                    if (!remove.memo.isNullOrBlank() || remove.isFixed != keep.isFixed ||
                        remove.isExcludedFromStats != keep.isExcludedFromStats
                    ) continue
                    if (remove.split != null || remove.transferPeerSmsId != null || expenseDao.hasArchivedReference(remove.smsId)) continue
                    duplicates[remove.id] = keep to remove
                    if (remove.id == current.id) break
                }
            }
        }
        return duplicates.values.toList()
    }

    /**
     * 키워드 기반 일괄 삭제
     * 가게명, 카테고리, 카드명, 메모에 키워드가 포함된 항목 삭제
     * @return 삭제된 항목 수
     */
    suspend fun deleteByKeyword(keyword: String): Int =
        expenseDao.deleteByKeyword(keyword)

    // ========================
    // 검색 기능
    // ========================

    /**
     * 지출 검색
     * 가게명, 카테고리, 카드명, 메모에서 검색어 포함 여부 확인
     */
    suspend fun searchExpenses(query: String): List<ExpenseEntity> =
        expenseDao.searchExpenses(query)

    // ========================
    // OwnedCard 필터 메소드
    // ========================

    /** 내 카드 기준 기간별 지출 조회 (Flow) */
    fun getExpensesByOwnedCards(
        ownedCardNames: List<String>,
        startTime: Long,
        endTime: Long
    ): Flow<List<ExpenseEntity>> =
        expenseDao.getExpensesByOwnedCards(ownedCardNames, startTime, endTime)

    /** 내 카드 기준 총 지출 합계 */
    suspend fun getTotalExpenseByOwnedCards(
        ownedCardNames: List<String>,
        startTime: Long,
        endTime: Long
    ): Int =
        expenseDao.getTotalExpenseByOwnedCards(ownedCardNames, startTime, endTime) ?: 0

    /** 내 카드 기준 카테고리별 합계 */
    suspend fun getExpenseSumByCategoryOwned(
        ownedCardNames: List<String>,
        startTime: Long,
        endTime: Long
    ): List<CategorySum> =
        expenseDao.getExpenseSumByCategoryOwned(ownedCardNames, startTime, endTime)

}

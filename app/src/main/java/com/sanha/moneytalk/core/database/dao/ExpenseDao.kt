package com.sanha.moneytalk.core.database.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.sms.DeletedSmsTracker
import com.sanha.moneytalk.core.sms.KbCheckCardPayments
import com.sanha.moneytalk.core.sms.TransactionSemanticDedupe
import kotlinx.coroutines.flow.Flow

// ExpenseEntity.spendingAmount와 동일. 원금은 중복·문자 대조 및 원금 검색에 사용한다.
private const val SPENT = "(amount - COALESCE(split_target - split_mine, 0))"

/**
 * 지출 내역 DAO
 *
 * 카드 결제 SMS에서 파싱된 지출 데이터에 대한 CRUD 및 다양한 조회 쿼리를 제공합니다.
 *
 * 주요 기능:
 * - 기본 CRUD (삽입, 수정, 삭제)
 * - 기간별/카테고리별/카드사별 필터링 조회
 * - 통계 쿼리 (일별/월별 합계, 카테고리별 합계)
 * - 중복 데이터 관리 (중복 조회/삭제)
 * - 카테고리 일괄 변경 (가게명 기준)
 * - 검색 (가게명, 카테고리, 카드명)
 *
 * Flow 반환: 실시간 UI 업데이트용 (Compose에서 collectAsState)
 * suspend 반환: 일회성 조회/수정용
 *
 * @see ExpenseEntity
 */
@Dao
interface ExpenseDao {

    /** 단일 지출 삽입 (충돌 시 교체) */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(expense: ExpenseEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(expenses: List<ExpenseEntity>)

    /** SMS/앱 알림 중복 조회와 저장을 같은 트랜잭션에서 처리한다. */
    @Transaction
    suspend fun insertIngested(
        expense: ExpenseEntity,
        reconcileExisting: Boolean = false,
        keepDuplicateCategory: Boolean = false
    ): ExpenseIngestionResult {
        if (DeletedSmsTracker.isDeleted(expense.smsId) || isArchivedSource(expense.smsId) ||
            com.sanha.moneytalk.core.sms.CancellationNotice.matches(expense.originalSms)
        ) return ExpenseIngestionResult.Skipped
        val existing = getExpenseBySmsId(expense.smsId)
            ?: expense.id.takeIf { it > 0L }?.let { getExpenseById(it) }
        if (existing != null) {
            if (!reconcileExisting || hasArchivedReference(existing.smsId)) return ExpenseIngestionResult.Skipped
            if (DeletedSmsTracker.isDeleted(expense.smsId)) return ExpenseIngestionResult.Skipped
            // 정산 또는 이체가 적용된 거래는 재수집으로 덮어쓰지 않는다.
            val canonical = if (existing.split != null || existing.transferPeerSmsId != null) {
                existing.copy(
                    smsId = expense.smsId,
                    originalSms = expense.originalSms,
                    senderAddress = expense.senderAddress
                )
            } else {
                expense.copy(
                    id = existing.id,
                    memo = existing.memo,
                    isFixed = existing.isFixed,
                    isExcludedFromStats = existing.isExcludedFromStats,
                    createdAt = existing.createdAt
                )
            }
            update(canonical)
            return ExpenseIngestionResult.Updated(canonical)
        }

        // 같은 출금의 알림과 문자를 두 번 세지 않는다.
        if (KbCheckCardPayments.linkedIds(expense.smsId).any { getExpenseBySmsId(it) != null }) {
            return ExpenseIngestionResult.Skipped
        }
        val window = TransactionSemanticDedupe.CROSS_SOURCE_WINDOW_MS
        val candidates = getExpensesByDateRangeOnce(
            maxOf(0L, expense.dateTime - window),
            expense.dateTime + window
        )
        val redelivery = candidates.firstOrNull { TransactionSemanticDedupe.isSameSmsRedelivery(expense, it) }
            ?: KbCheckCardPayments.counterpart(expense, candidates)
        if (redelivery != null) {
            DeletedSmsTracker.linkSameTransaction(expense.smsId, redelivery.smsId)
            return ExpenseIngestionResult.Skipped
        }
        val duplicate = TransactionSemanticDedupe.findPotentialCrossSourceDuplicate(
            expense,
            candidates
        )
        if (duplicate != null) {
            // 출처의 동일성만 보존한다. Room rollback이 이 연결을 사용자 삭제로 만들지는 않는다.
            DeletedSmsTracker.linkSameTransaction(expense.smsId, duplicate.smsId)
            if (DeletedSmsTracker.isDeleted(expense.smsId)) return ExpenseIngestionResult.Skipped
            if (duplicate.split != null || duplicate.transferPeerSmsId != null ||
                TransactionSemanticDedupe.isAppGenerated(expense) || hasArchivedReference(duplicate.smsId)
            ) {
                return ExpenseIngestionResult.Skipped
            }
            // 앱 알림 행을 SMS 정본으로 갱신해 ID와 사용자 설정을 보존한다.
            // 실시간 상호 힌트는 처음 저장할 지출에만 적용한다. 기존 개별 분류에는 출처 표식이 없다.
            val classification = if (keepDuplicateCategory) duplicate else expense
            val canonical = expense.copy(
                id = duplicate.id,
                category = classification.category,
                transactionType = classification.transactionType,
                transferDirection = classification.transferDirection,
                memo = duplicate.memo ?: expense.memo,
                isFixed = duplicate.isFixed || expense.isFixed,
                isExcludedFromStats = duplicate.isExcludedFromStats || expense.isExcludedFromStats,
                createdAt = duplicate.createdAt
            )
            insert(canonical)
            return ExpenseIngestionResult.Updated(canonical)
        }

        if (DeletedSmsTracker.isDeleted(expense.smsId)) return ExpenseIngestionResult.Skipped
        return ExpenseIngestionResult.Inserted(insert(expense))
    }

    @Query("SELECT EXISTS(SELECT 1 FROM incomes WHERE smsId = :key AND (type = '환불' OR refundExpenseSmsId IS NOT NULL OR refundReviewDismissed = 1))")
    suspend fun isArchivedSource(key: String): Boolean

    // 자동 중복 정리가 구백업에서 참조하는 원결제 키를 없애지 않도록 보호한다.
    @Query("SELECT EXISTS(SELECT 1 FROM incomes WHERE refundExpenseSmsId = :key)")
    suspend fun hasArchivedReference(key: String): Boolean

    /** 배치도 동일한 판정을 사용하되 chunk를 하나의 transaction으로 저장한다. */
    @Transaction
    suspend fun insertAllIngested(expenses: List<ExpenseEntity>): List<ExpenseIngestionResult> {
        return expenses.map { expense ->
            insertIngested(expense, reconcileExisting = true)
        }
    }

    @Update
    suspend fun updateRow(expense: ExpenseEntity)

    @Query("UPDATE incomes SET transferPeerSmsId = NULL WHERE transferPeerSmsId = :withdrawal")
    suspend fun clearDepositLink(withdrawal: String)

    /** 수정 화면이 열려 있는 사이 묶기·해제가 일어나도 예전 키를 덮어쓰지 않는다. */
    @Transaction
    suspend fun update(expense: ExpenseEntity) {
        val current = getExpenseById(expense.id) ?: return
        val changed = expense.amount != current.amount || expense.dateTime != current.dateTime ||
            expense.transactionType != current.transactionType || expense.transferDirection != current.transferDirection
        if (current.transferPeerSmsId != null && changed) clearDepositLink(current.smsId)
        check(current.split == null || (expense.amount == current.amount && expense.transactionType == "EXPENSE")) {
            "Undo the split before changing the original payment"
        }
        updateRow(expense.copy(
            transferPeerSmsId = current.transferPeerSmsId.takeUnless { changed },
            split = current.split
        ))
    }

    @Delete
    suspend fun delete(expense: ExpenseEntity)

    @Query("DELETE FROM expenses WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM expenses ORDER BY dateTime DESC")
    fun getAllExpenses(): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expenses WHERE id = :id")
    suspend fun getExpenseById(id: Long): ExpenseEntity?

    @Query("SELECT * FROM expenses WHERE id IN (:ids) ORDER BY dateTime DESC, id DESC")
    suspend fun getExpensesByIds(ids: List<Long>): List<ExpenseEntity>

    @Query("SELECT id FROM expenses WHERE transferPeerSmsId IN (:depositKeys)")
    suspend fun withdrawalsLinkedToDeposits(depositKeys: List<String>): List<Long>

    @Query("SELECT * FROM expenses WHERE smsId = :smsId LIMIT 1")
    suspend fun getExpenseBySmsId(smsId: String): ExpenseEntity?

    @Query("SELECT * FROM expenses WHERE smsId IN (:smsIds)")
    suspend fun getExpensesBySmsIds(smsIds: List<String>): List<ExpenseEntity>

    @Query("SELECT * FROM expenses WHERE dateTime BETWEEN :startTime AND :endTime ORDER BY dateTime DESC")
    fun getExpensesByDateRange(startTime: Long, endTime: Long): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expenses WHERE dateTime BETWEEN :startTime AND :endTime ORDER BY dateTime DESC")
    suspend fun getExpensesByDateRangeOnce(startTime: Long, endTime: Long): List<ExpenseEntity>

    @Query("SELECT * FROM expenses WHERE category = :category ORDER BY dateTime DESC")
    fun getExpensesByCategory(category: String): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expenses WHERE category = :category ORDER BY dateTime DESC")
    suspend fun getExpensesByCategoryOnce(category: String): List<ExpenseEntity>

    @Query(
        """
        SELECT SUM($SPENT) FROM expenses
        WHERE dateTime BETWEEN :startTime AND :endTime
          AND is_excluded_from_stats = 0 AND transferPeerSmsId IS NULL
          AND (transaction_type != 'TRANSFER' OR transfer_direction != 'DEPOSIT')
    """
    )
    suspend fun getTotalExpenseByDateRange(startTime: Long, endTime: Long): Int?

    @Query(
        """
        SELECT category, SUM($SPENT) as total FROM expenses
        WHERE dateTime BETWEEN :startTime AND :endTime
          AND is_excluded_from_stats = 0 AND transferPeerSmsId IS NULL
          AND (transaction_type != 'TRANSFER' OR transfer_direction != 'DEPOSIT')
        GROUP BY category
    """
    )
    suspend fun getExpenseSumByCategory(startTime: Long, endTime: Long): List<CategorySum>

    @Query("SELECT * FROM expenses ORDER BY dateTime DESC LIMIT :limit")
    suspend fun getRecentExpenses(limit: Int): List<ExpenseEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM expenses WHERE smsId = :smsId)")
    suspend fun existsBySmsId(smsId: String): Boolean

    /** 모든 smsId 목록 조회 (배치 중복 체크용 인메모리 Set 구성) */
    @Query("SELECT smsId FROM expenses")
    suspend fun getAllSmsIds(): List<String>

    /** 저장된 카드명 정규화 */
    @Query("UPDATE expenses SET cardName = :newCardName WHERE cardName = :oldCardName")
    suspend fun updateCardName(oldCardName: String, newCardName: String): Int

    /** 주어진 smsId 목록 중 이미 저장된 항목만 조회 (중복 체크 최적화) */
    @Query("SELECT smsId FROM expenses WHERE smsId IN (:smsIds)")
    suspend fun getExistingSmsIds(smsIds: List<String>): List<String>

    /** 전체 지출 건수 조회 (Auto Backup 감지용) */
    @Query("SELECT COUNT(*) FROM expenses")
    suspend fun getExpenseCount(): Int

    // 모든 필터 적용 (카드사 + 카테고리 + 기간)
    @Query("SELECT * FROM expenses WHERE (:cardName IS NULL OR cardName = :cardName) AND (:category IS NULL OR category = :category) AND dateTime BETWEEN :startTime AND :endTime ORDER BY dateTime DESC")
    fun getExpensesFiltered(
        cardName: String?,
        category: String?,
        startTime: Long,
        endTime: Long
    ): Flow<List<ExpenseEntity>>

    // 카테고리 목록 필터 (다중 카테고리 선택 시 사용)
    @Query("SELECT * FROM expenses WHERE (:cardName IS NULL OR cardName = :cardName) AND category IN (:categories) AND dateTime BETWEEN :startTime AND :endTime ORDER BY dateTime DESC")
    fun getExpensesFilteredByCategories(
        cardName: String?,
        categories: List<String>,
        startTime: Long,
        endTime: Long
    ): Flow<List<ExpenseEntity>>

    /** 기간 + 카테고리 목록 필터링 조회 (일회성, 채팅 쿼리용) */
    @Query("SELECT * FROM expenses WHERE category IN (:categories) AND dateTime BETWEEN :startTime AND :endTime ORDER BY dateTime DESC")
    suspend fun getExpensesByCategoriesAndDateRangeOnce(
        categories: List<String>,
        startTime: Long,
        endTime: Long
    ): List<ExpenseEntity>

    /** 기간 + 카테고리 목록으로 총 지출 합산 (채팅 쿼리용) */
    @Query(
        """
        SELECT SUM($SPENT) FROM expenses
        WHERE category IN (:categories)
          AND dateTime BETWEEN :startTime AND :endTime
          AND is_excluded_from_stats = 0 AND transferPeerSmsId IS NULL
          AND (transaction_type != 'TRANSFER' OR transfer_direction != 'DEPOSIT')
    """
    )
    suspend fun getTotalExpenseByCategoriesAndDateRange(
        categories: List<String>,
        startTime: Long,
        endTime: Long
    ): Int?

    // 모든 카드사 목록 가져오기
    @Query("SELECT DISTINCT cardName FROM expenses ORDER BY cardName")
    suspend fun getAllCardNames(): List<String>

    // 카드별 지출 건수 (중복 포함, OwnedCard seenCount용)
    @Query("SELECT cardName FROM expenses")
    suspend fun getAllCardNamesWithDuplicates(): List<String>

    // 모든 카테고리 목록 가져오기
    @Query("SELECT DISTINCT category FROM expenses ORDER BY category")
    suspend fun getAllCategories(): List<String>

    // 날짜별 총액 (일별 합계)
    @Query(
        """
        SELECT date(dateTime/1000, 'unixepoch', 'localtime') as date, SUM($SPENT) as total
        FROM expenses
        WHERE dateTime BETWEEN :startTime AND :endTime
          AND is_excluded_from_stats = 0 AND transferPeerSmsId IS NULL
          AND (transaction_type != 'TRANSFER' OR transfer_direction != 'DEPOSIT')
        GROUP BY date
        ORDER BY date DESC
    """
    )
    suspend fun getDailyTotals(startTime: Long, endTime: Long): List<DailySum>

    // 월별 총액
    @Query(
        """
        SELECT strftime('%Y-%m', dateTime/1000, 'unixepoch', 'localtime') as month, SUM($SPENT) as total
        FROM expenses
        WHERE is_excluded_from_stats = 0 AND transferPeerSmsId IS NULL
          AND (transaction_type != 'TRANSFER' OR transfer_direction != 'DEPOSIT')
        GROUP BY month
        ORDER BY month DESC
    """
    )
    suspend fun getMonthlyTotals(): List<MonthlySum>

    // 백업용 - 모든 지출 한번에 가져오기
    @Query("SELECT * FROM expenses ORDER BY dateTime DESC")
    suspend fun getAllExpensesOnce(): List<ExpenseEntity>

    /** 분류 여부와 무관하게 지출 가게명만 읽고 이체로 묶은 거래는 제외한다. */
    @Query(
        """
        SELECT DISTINCT storeName FROM expenses
        WHERE transaction_type = 'EXPENSE' AND transferPeerSmsId IS NULL
          AND trim(storeName, char(9, 10, 11, 12, 13, 32, 160, 12288)) != ''
        ORDER BY storeName
        """
    )
    suspend fun getMerchantNamesForEmbedding(): List<String>

    // 모든 데이터 삭제 (초기화용)
    @Query("DELETE FROM expenses")
    suspend fun deleteAll()

    // 가게명으로 지출 조회 (정확히 일치)
    @Query(
        """
        SELECT * FROM expenses
        WHERE replace(lower(storeName), ' ', '') = replace(lower(:storeName), ' ', '')
        ORDER BY dateTime DESC
    """
    )
    suspend fun getExpensesByStoreName(storeName: String): List<ExpenseEntity>

    // 가게명에 키워드 포함된 지출 조회
    @Query(
        """
        SELECT * FROM expenses
        WHERE replace(lower(storeName), ' ', '') LIKE '%' || replace(lower(:keyword), ' ', '') || '%'
        ORDER BY dateTime DESC
    """
    )
    suspend fun getExpensesByStoreNameContaining(keyword: String): List<ExpenseEntity>

    // 미분류 항목 조회
    @Query("SELECT * FROM expenses WHERE transferPeerSmsId IS NULL AND category = '미분류' ORDER BY dateTime DESC LIMIT :limit")
    suspend fun getUncategorizedExpenses(limit: Int): List<ExpenseEntity>

    /** 자동 분류가 끝나기 전에 사용자가 직접 정리한 거래는 유지한다. */
    @Query(
        """
        UPDATE expenses SET category = :newCategory
        WHERE transaction_type = 'EXPENSE' AND transferPeerSmsId IS NULL AND category = '미분류' AND :newCategory != '미분류'
          AND replace(lower(storeName), ' ', '') = replace(lower(:storeName), ' ', '')
        """
    )
    suspend fun classifyUnclassifiedStore(storeName: String, newCategory: String): Int

    // 가게명으로 카테고리 일괄 변경
    @Query(
        """
        UPDATE expenses SET category = :newCategory
        WHERE transaction_type = 'EXPENSE'
          AND replace(lower(storeName), ' ', '') = replace(lower(:storeName), ' ', '')
    """
    )
    suspend fun updateCategoryByStoreName(storeName: String, newCategory: String): Int

    // 키워드 포함 가게명의 카테고리 일괄 변경
    @Query(
        """
        UPDATE expenses SET category = :newCategory
        WHERE transaction_type = 'EXPENSE'
          AND replace(lower(storeName), ' ', '') LIKE '%' || replace(lower(:keyword), ' ', '') || '%'
    """
    )
    suspend fun updateCategoryByStoreNameContaining(keyword: String, newCategory: String): Int

    // 특정 ID의 카테고리 변경
    @Query("UPDATE expenses SET category = :newCategory WHERE id = :expenseId")
    suspend fun updateCategoryById(expenseId: Long, newCategory: String): Int

    // 가게명으로 고정지출 일괄 변경 (정확 일치)
    @Query(
        """
        UPDATE expenses SET is_fixed = :isFixed
        WHERE transaction_type = 'EXPENSE'
          AND replace(lower(storeName), ' ', '') = replace(lower(:storeName), ' ', '')
    """
    )
    suspend fun updateFixedByStoreName(storeName: String, isFixed: Boolean): Int

    // 키워드 포함 가게명의 고정지출 일괄 변경
    @Query(
        """
        UPDATE expenses SET is_fixed = :isFixed
        WHERE transaction_type = 'EXPENSE'
          AND replace(lower(storeName), ' ', '') LIKE '%' || replace(lower(:keyword), ' ', '') || '%'
    """
    )
    suspend fun updateFixedByStoreNameContaining(keyword: String, isFixed: Boolean): Int

    /** 특정 ID의 고정지출 여부 변경 */
    @Query("UPDATE expenses SET is_fixed = :isFixed WHERE id = :expenseId")
    suspend fun updateFixedById(expenseId: Long, isFixed: Boolean): Int

    /** 특정 ID의 통계 제외 여부 변경 */
    @Query("UPDATE expenses SET is_excluded_from_stats = :isExcluded WHERE id = :expenseId")
    suspend fun updateStatsExcludedById(expenseId: Long, isExcluded: Boolean): Int

    // 중복 데이터 조회 (금액, 가게명, 카드, 날짜시간이 동일한 항목)
    @Query(
        """
        SELECT * FROM expenses
        WHERE EXISTS (
            SELECT 1 FROM expenses keep
            WHERE keep.amount = expenses.amount
              AND replace(lower(keep.storeName), ' ', '') = replace(lower(expenses.storeName), ' ', '')
              AND keep.cardName = expenses.cardName
              AND keep.dateTime = expenses.dateTime
              AND keep.transferPeerSmsId IS NULL AND expenses.transferPeerSmsId IS NULL
              AND expenses.split_target IS NULL
              AND NOT EXISTS (SELECT 1 FROM incomes WHERE refundExpenseSmsId = expenses.smsId)
              AND NOT (
                  keep.smsId GLOB '[0-9]*[_][0-9]*[_]*' AND expenses.smsId GLOB '[0-9]*[_][0-9]*[_]*'
              )
              AND (
                  keep.is_fixed > expenses.is_fixed
                  OR (
                      keep.is_fixed = expenses.is_fixed
                      AND keep.is_excluded_from_stats > expenses.is_excluded_from_stats
                  )
                  OR (
                      keep.is_fixed = expenses.is_fixed
                      AND keep.is_excluded_from_stats = expenses.is_excluded_from_stats
                      AND keep.memo IS NOT NULL
                      AND expenses.memo IS NULL
                  )
                  OR (
                      keep.is_fixed = expenses.is_fixed
                      AND keep.is_excluded_from_stats = expenses.is_excluded_from_stats
                      AND (keep.memo IS NOT NULL) = (expenses.memo IS NOT NULL)
                      AND keep.id < expenses.id
                  )
              )
        )
    """
    )
    suspend fun getDuplicateExpenses(): List<ExpenseEntity>

    // 중복 데이터 삭제 (동일 거래 중 규칙/메모가 보존된 항목을 우선 남김)
    @Query(
        """
        DELETE FROM expenses
        WHERE EXISTS (
            SELECT 1 FROM expenses keep
            WHERE keep.amount = expenses.amount
              AND replace(lower(keep.storeName), ' ', '') = replace(lower(expenses.storeName), ' ', '')
              AND keep.cardName = expenses.cardName
              AND keep.dateTime = expenses.dateTime
              AND keep.transferPeerSmsId IS NULL AND expenses.transferPeerSmsId IS NULL
              AND expenses.split_target IS NULL
              AND NOT EXISTS (SELECT 1 FROM incomes WHERE refundExpenseSmsId = expenses.smsId)
              AND NOT (
                  keep.smsId GLOB '[0-9]*[_][0-9]*[_]*' AND expenses.smsId GLOB '[0-9]*[_][0-9]*[_]*'
              )
              AND (
                  keep.is_fixed > expenses.is_fixed
                  OR (
                      keep.is_fixed = expenses.is_fixed
                      AND keep.is_excluded_from_stats > expenses.is_excluded_from_stats
                  )
                  OR (
                      keep.is_fixed = expenses.is_fixed
                      AND keep.is_excluded_from_stats = expenses.is_excluded_from_stats
                      AND keep.memo IS NOT NULL
                      AND expenses.memo IS NULL
                  )
                  OR (
                      keep.is_fixed = expenses.is_fixed
                      AND keep.is_excluded_from_stats = expenses.is_excluded_from_stats
                      AND (keep.memo IS NOT NULL) = (expenses.memo IS NOT NULL)
                      AND keep.id < expenses.id
                  )
              )
        )
    """
    )
    suspend fun deleteDuplicates(): Int

    /** 복원·정리 중에도 연결된 원결제와 후보 조회 뒤 수정된 거래는 보존한다. */
    @Transaction
    suspend fun mergeSourceDuplicate(keep: ExpenseEntity, remove: ExpenseEntity): Boolean {
        if (keep.id == remove.id || getExpenseById(keep.id) != keep || getExpenseById(remove.id) != remove) return false
        if (remove.split != null || remove.transferPeerSmsId != null || !remove.memo.isNullOrBlank() || hasArchivedReference(remove.smsId)) return false
        if (!TransactionSemanticDedupe.isSameSmsRedelivery(keep, remove) &&
            !TransactionSemanticDedupe.isPotentialCrossSourceDuplicate(keep, remove)
        ) return false
        DeletedSmsTracker.linkSameTransaction(keep.smsId, remove.smsId)
        deleteById(remove.id)
        return true
    }

    // 검색 (가게명, 카테고리, 카드명, 메모에서 검색)
    @Query(
        """
        SELECT * FROM expenses
        WHERE instr(replace(lower(storeName), ' ', ''), :text) > 0
           OR instr(replace(lower(cardName), ' ', ''), :text) > 0
           OR instr(replace(lower(category), ' ', ''), :text) > 0
           OR instr(replace(lower(memo), ' ', ''), :text) > 0
           OR (transferPeerSmsId IS NOT NULL AND :text IN ('내계좌이체', '이체'))
           OR amount = :amount OR $SPENT = :amount
           OR senderAddress IN (:senders)
        ORDER BY dateTime DESC
    """
    )
    suspend fun findExpenseEntries(text: String, amount: Int?, senders: List<String>): List<ExpenseEntity>

    suspend fun searchExpenses(query: String): List<ExpenseEntity> {
        val term = LedgerSearchTerm.parse(query)
        if (term.text.isEmpty()) return emptyList()
        return findExpenseEntries(term.text, term.amount, term.senders)
    }

    /** 키워드 기반 일괄 삭제 (가게명, 카테고리, 카드명, 메모에서 검색하여 삭제) */
    @Query(
        """
        DELETE FROM expenses
        WHERE replace(lower(storeName), ' ', '') LIKE '%' || replace(lower(:keyword), ' ', '') || '%'
           OR category LIKE '%' || :keyword || '%'
           OR cardName LIKE '%' || :keyword || '%'
           OR memo LIKE '%' || :keyword || '%'
    """
    )
    suspend fun deleteByKeyword(keyword: String): Int

    /** 메모 업데이트 */
    @Query("UPDATE expenses SET memo = :memo WHERE id = :expenseId")
    suspend fun updateMemo(expenseId: Long, memo: String?): Int

    /** 가게명 업데이트 */
    @Query("UPDATE expenses SET storeName = :newStoreName WHERE id = :expenseId")
    suspend fun updateStoreName(expenseId: Long, newStoreName: String): Int

    /** 금액 업데이트 */
    @Query("UPDATE expenses SET amount = :newAmount WHERE id = :expenseId AND transferPeerSmsId IS NULL AND split_target IS NULL")
    suspend fun updateAmount(expenseId: Long, newAmount: Int): Int

    /** 가게명 기준 이체 일괄 업데이트 (미분류 항목만) */
    @Query(
        """
        UPDATE expenses SET category = :category, transaction_type = :transactionType,
        transfer_direction = :transferDirection
        WHERE replace(lower(storeName), ' ', '') = replace(lower(:storeName), ' ', '')
          AND transferPeerSmsId IS NULL AND split_target IS NULL AND category = '미분류'
    """
    )
    suspend fun updateTransferByStoreName(
        storeName: String,
        category: String,
        transactionType: String,
        transferDirection: String
    ): Int

    // ========== OwnedCard 필터링 쿼리 ==========

    /** 내 카드 기준 기간별 지출 조회 (Flow) */
    @Query("SELECT * FROM expenses WHERE cardName IN (:ownedCardNames) AND dateTime BETWEEN :startTime AND :endTime ORDER BY dateTime DESC")
    fun getExpensesByOwnedCards(
        ownedCardNames: List<String>,
        startTime: Long,
        endTime: Long
    ): Flow<List<ExpenseEntity>>

    /** 내 카드 기준 총 지출 합계 */
    @Query(
        """
        SELECT SUM($SPENT) FROM expenses
        WHERE cardName IN (:ownedCardNames)
          AND dateTime BETWEEN :startTime AND :endTime
          AND is_excluded_from_stats = 0 AND transferPeerSmsId IS NULL
          AND (transaction_type != 'TRANSFER' OR transfer_direction != 'DEPOSIT')
    """
    )
    suspend fun getTotalExpenseByOwnedCards(
        ownedCardNames: List<String>,
        startTime: Long,
        endTime: Long
    ): Int?

    /** 내 카드 기준 카테고리별 합계 */
    @Query(
        """
        SELECT category, SUM($SPENT) as total FROM expenses
        WHERE cardName IN (:ownedCardNames)
          AND dateTime BETWEEN :startTime AND :endTime
          AND is_excluded_from_stats = 0 AND transferPeerSmsId IS NULL
          AND (transaction_type != 'TRANSFER' OR transfer_direction != 'DEPOSIT')
        GROUP BY category
    """
    )
    suspend fun getExpenseSumByCategoryOwned(
        ownedCardNames: List<String>,
        startTime: Long,
        endTime: Long
    ): List<CategorySum>

}

data class CategorySum(
    val category: String,
    val total: Long
)

data class DailySum(
    val date: String,
    val total: Int
)

data class MonthlySum(
    val month: String,
    val total: Int
)

data class CardExpenseSum(
    val cardName: String,
    val total: Int
)

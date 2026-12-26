package com.sanha.moneytalk.core.database.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.sms.DeletedSmsTracker
import com.sanha.moneytalk.core.sms.DepositDedupe
import com.sanha.moneytalk.core.sms.RefundIncomeSemanticDedupe
import com.sanha.moneytalk.core.sms.TransactionSemanticDedupe
import kotlinx.coroutines.flow.Flow

/**
 * 수입 내역 DAO
 *
 * 입금 SMS에서 자동 파싱된 수입 및 수동 입력 수입에 대한 CRUD를 제공합니다.
 *
 * 주요 기능:
 * - 기본 CRUD (삽입, 수정, 삭제)
 * - 기간별 수입 조회 및 합계
 * - 고정 수입 조회 (isRecurring = true)
 * - SMS ID 기반 중복 방지
 *
 * @see IncomeEntity
 */
@Dao
interface IncomeDao {

    /** 단일 수입 삽입 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(income: IncomeEntity): Long

    /** 자동 수집은 DB 쓰기 차례를 얻은 뒤 삭제 기록과 사용자가 방금 변경한 연결을 다시 확인한다. */
    @Transaction
    suspend fun insertIngested(income: IncomeEntity): Long? = reconcileIngested(income, null)

    @Transaction
    suspend fun reconcileIngested(income: IncomeEntity, duplicateId: Long?): Long? {
        val key = income.smsId
        if (key?.let(DeletedSmsTracker::isDeleted) == true) return null
        val current = if (income.id > 0) getIncomeById(income.id) ?: return null else null
        val existingId = key?.let { getIncomeBySmsId(it)?.id }
        if (existingId != null && existingId != current?.id) return null
        // 실시간 수신과 배치가 동시에 같은 입금을 읽어도 DB 쓰기 순서에서 한 번만 저장한다.
        if (current == null && key != null && DepositDedupe.isDeposit(income)) {
            if (DepositDedupe.linkedOppositeSources(key).any { getIncomeBySmsId(it) != null }) return null
            val window = TransactionSemanticDedupe.CROSS_SOURCE_WINDOW_MS
            val nearby = getIncomesByDateRangeOnce(income.dateTime - window, income.dateTime + window)
            val duplicate = DepositDedupe.find(income, nearby)
            if (duplicate != null) {
                DeletedSmsTracker.linkSameTransaction(key, duplicate.smsId)
                return null
            }
            if (DeletedSmsTracker.isDeleted(key)) return null
        }
        if (current == null) return insert(
            income.copy(refundExpenseSmsId = null, transferPeerSmsId = null, refundReviewDismissed = false)
        )

        val other = duplicateId?.takeIf { it != current.id }?.let { getIncomeById(it) ?: return null }
        if (current.transferPeerSmsId != null || other?.transferPeerSmsId != null) return null
        if (other != null && !RefundIncomeSemanticDedupe.isPotentialDuplicate(income, other)) return null
        val links = listOfNotNull(current.refundExpenseSmsId, other?.refundExpenseSmsId).distinct()
        if (links.size > 1) return null
        val hasRefund = current.type == "환불" || income.type == "환불" || other?.type == "환불"
        val sameMessage = current.smsId == key && current.originalSms == income.originalSms
        // 동일 원문의 재수집으로 수정 금액·날짜·메모를 되돌리거나 해제한 연결을 복원하지 않는다.
        val updated = (if (sameMessage) current else income).copy(
            type = if (hasRefund) "환불" else current.type,
            amount = current.amount,
            dateTime = if (links.isNotEmpty() || sameMessage) current.dateTime else income.dateTime,
            refundExpenseSmsId = links.singleOrNull().takeIf { hasRefund },
            refundReviewDismissed = hasRefund && links.isEmpty() &&
                (current.refundReviewDismissed || other?.refundReviewDismissed == true),
            transferPeerSmsId = null,
            memo = current.memo ?: other?.memo,
            category = current.category,
            isRecurring = current.isRecurring,
            recurringDay = current.recurringDay,
            createdAt = current.createdAt
        )
        updateRow(updated)
        other?.let { deleteById(it.id) }
        return updated.id
    }

    /** 중복 정리 후보 선정 이후 연결 또는 사용자 편집이 생기면 그대로 둔다. */
    @Transaction
    suspend fun mergeRefundDuplicate(keep: IncomeEntity, remove: IncomeEntity): Boolean {
        if (keep.transferPeerSmsId != null || remove.transferPeerSmsId != null ||
            keep.refundExpenseSmsId != null || remove.refundExpenseSmsId != null ||
            !keep.memo.isNullOrBlank() || !remove.memo.isNullOrBlank()
        ) return false
        if (getIncomeById(keep.id) != keep || getIncomeById(remove.id) != remove) return false
        if (!RefundIncomeSemanticDedupe.isPotentialDuplicate(keep, remove)) return false
        if (keep.type == "입금" || remove.refundReviewDismissed) {
            updateRow(keep.copy(type = "환불", refundReviewDismissed = keep.refundReviewDismissed || remove.refundReviewDismissed))
        }
        DeletedSmsTracker.linkSameTransaction(keep.smsId, remove.smsId)
        deleteById(remove.id)
        return true
    }

    @Update
    suspend fun updateRow(income: IncomeEntity)

    @Query("UPDATE expenses SET transferPeerSmsId = NULL WHERE transferPeerSmsId = :deposit")
    suspend fun clearWithdrawalLink(deposit: String)

    @Transaction
    suspend fun update(income: IncomeEntity) {
        val current = getIncomeById(income.id) ?: return
        val changed = income.amount != current.amount || income.dateTime != current.dateTime || income.type != current.type
        if (current.transferPeerSmsId != null && changed) current.smsId?.let { clearWithdrawalLink(it) }
        // 편집 화면을 연 뒤 변경한 확인 상태도 유지한다.
        updateRow(
            income.copy(
                transferPeerSmsId = current.transferPeerSmsId.takeUnless { changed },
                refundReviewDismissed = current.refundReviewDismissed && income.type == "환불" &&
                    income.refundExpenseSmsId == null
            )
        )
    }

    @Delete
    suspend fun delete(income: IncomeEntity)

    @Query("DELETE FROM incomes WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM incomes ORDER BY dateTime DESC")
    fun getAllIncomes(): Flow<List<IncomeEntity>>

    @Query("SELECT * FROM incomes WHERE id = :id")
    suspend fun getIncomeById(id: Long): IncomeEntity?

    @Query("SELECT * FROM incomes WHERE id IN (:ids)")
    suspend fun getIncomesByIds(ids: List<Long>): List<IncomeEntity>

    @Query("SELECT id FROM incomes WHERE transferPeerSmsId IN (:purchaseKeys) OR refundExpenseSmsId IN (:purchaseKeys)")
    suspend fun dependentsOfExpenses(purchaseKeys: List<String>): List<Long>

    @Query("SELECT * FROM incomes WHERE smsId = :smsId LIMIT 1")
    suspend fun getIncomeBySmsId(smsId: String): IncomeEntity?

    @Query("SELECT * FROM incomes WHERE smsId IN (:smsIds)")
    suspend fun getIncomesBySmsIds(smsIds: List<String>): List<IncomeEntity>

    /** SMS ID 존재 여부 확인 (전체 행 로드 대신 EXISTS로 효율적 확인) */
    @Query("SELECT EXISTS(SELECT 1 FROM incomes WHERE smsId = :smsId)")
    suspend fun existsBySmsId(smsId: String): Boolean

    @Query("SELECT smsId FROM incomes WHERE smsId IS NOT NULL")
    suspend fun getAllSmsIds(): List<String>

    /** 주어진 smsId 목록 중 이미 저장된 항목만 조회 (중복 체크 최적화) */
    @Query("SELECT smsId FROM incomes WHERE smsId IN (:smsIds)")
    suspend fun getExistingSmsIds(smsIds: List<String>): List<String>

    /** 전체 수입 건수 조회 (Auto Backup 감지용) */
    @Query("SELECT COUNT(*) FROM incomes")
    suspend fun getIncomeCount(): Int

    @Query("SELECT * FROM incomes WHERE transferPeerSmsId IS NULL AND isRecurring = 1")
    fun getRecurringIncomes(): Flow<List<IncomeEntity>>

    @Query("SELECT SUM(amount) FROM incomes WHERE transferPeerSmsId IS NULL AND type != '환불' AND dateTime BETWEEN :startTime AND :endTime")
    suspend fun getTotalIncomeByDateRange(startTime: Long, endTime: Long): Int?

    /** 날짜별 수입 합계 (달력 셀 표시용) - ExpenseDao.getDailyTotals()와 동일 패턴 */
    @Query("SELECT date(dateTime/1000, 'unixepoch', 'localtime') as date, SUM(amount) as total FROM incomes WHERE transferPeerSmsId IS NULL AND type != '환불' AND dateTime BETWEEN :startTime AND :endTime GROUP BY date ORDER BY date DESC")
    suspend fun getDailyTotals(startTime: Long, endTime: Long): List<DailySum>

    /** 월별 수입 합계 (6개월 바 차트용) */
    @Query("SELECT strftime('%Y-%m', dateTime/1000, 'unixepoch', 'localtime') as month, SUM(amount) as total FROM incomes WHERE transferPeerSmsId IS NULL AND type != '환불' GROUP BY month ORDER BY month DESC")
    suspend fun getMonthlyTotals(): List<MonthlySum>

    @Query("SELECT * FROM incomes WHERE dateTime BETWEEN :startTime AND :endTime ORDER BY dateTime DESC")
    fun getIncomesByDateRange(startTime: Long, endTime: Long): Flow<List<IncomeEntity>>

    /** 기간별 수입 일회성 조회 (채팅 쿼리용) */
    @Query("SELECT * FROM incomes WHERE dateTime BETWEEN :startTime AND :endTime ORDER BY dateTime DESC")
    suspend fun getIncomesByDateRangeOnce(startTime: Long, endTime: Long): List<IncomeEntity>

    // 백업용 - 모든 수입 한번에 가져오기
    @Query("SELECT * FROM incomes ORDER BY dateTime DESC")
    suspend fun getIncomesForBackup(): List<IncomeEntity>

    @Query("SELECT * FROM incomes ORDER BY dateTime DESC")
    suspend fun getAllIncomesOnce(): List<IncomeEntity>

    // 여러 건 삽입
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(incomes: List<IncomeEntity>)

    // 모든 데이터 삭제 (초기화용)
    @Query("DELETE FROM incomes")
    suspend fun deleteAll()

    // 중복 수입 삭제 (동일 SMS 원문 중 smsId가 있는 항목을 우선 남김)
    @Query(
        """
        DELETE FROM incomes
        WHERE COALESCE(originalSms, '') != ''
          AND refundExpenseSmsId IS NULL
          AND transferPeerSmsId IS NULL
          AND COALESCE(memo, '') = ''
          AND EXISTS (
            SELECT 1 FROM incomes keep
            WHERE keep.amount = incomes.amount
              AND keep.dateTime = incomes.dateTime
              AND replace(lower(keep.senderAddress), ' ', '') =
                  replace(lower(incomes.senderAddress), ' ', '')
              AND COALESCE(keep.originalSms, '') = COALESCE(incomes.originalSms, '')
              AND NOT (
                  (incomes.type = '환불' OR keep.type = '환불') AND incomes.smsId IS NOT NULL
                  AND keep.smsId IS NOT NULL AND incomes.smsId != keep.smsId
              )
              AND (
                  (keep.smsId IS NOT NULL AND incomes.smsId IS NULL)
                  OR (
                      (keep.smsId IS NOT NULL) = (incomes.smsId IS NOT NULL)
                      AND keep.category != '미분류'
                      AND incomes.category = '미분류'
                  )
                  OR (
                      (keep.smsId IS NOT NULL) = (incomes.smsId IS NOT NULL)
                      AND keep.category = incomes.category
                      AND keep.memo IS NOT NULL
                      AND incomes.memo IS NULL
                  )
                  OR (
                      (keep.smsId IS NOT NULL) = (incomes.smsId IS NOT NULL)
                      AND keep.category = incomes.category
                      AND (keep.memo IS NOT NULL) = (incomes.memo IS NOT NULL)
                      AND keep.id < incomes.id
                  )
              )
          )
    """
    )
    suspend fun deleteDuplicates(): Int

    @Query("UPDATE incomes SET type = '환불' WHERE id = :id AND transferPeerSmsId IS NULL AND type = '입금'")
    suspend fun markRefundDeposit(id: Long)

    @Query("UPDATE incomes SET refundExpenseSmsId = :key WHERE id = :id AND transferPeerSmsId IS NULL AND type = '환불' AND refundReviewDismissed = 0")
    suspend fun setRefundLink(id: Long, key: String?): Int

    @Query("SELECT * FROM expenses WHERE smsId IN (:keys)")
    suspend fun refundPurchases(keys: List<String>): List<ExpenseEntity>

    @Query("SELECT * FROM incomes WHERE type = '환불' AND refundExpenseSmsId IN (:keys)")
    suspend fun refundsForExpenses(keys: List<String>): List<IncomeEntity>

    @Query("SELECT * FROM incomes WHERE type = '환불' AND dateTime BETWEEN :start AND :end ORDER BY dateTime DESC")
    suspend fun refundsInPeriod(start: Long, end: Long): List<IncomeEntity>

    /** 메모 업데이트 */
    @Query("UPDATE incomes SET memo = :memo WHERE id = :incomeId")
    suspend fun updateMemo(incomeId: Long, memo: String?)

    /** 카테고리 업데이트 */
    @Query("UPDATE incomes SET category = :category WHERE id = :incomeId")
    suspend fun updateCategory(incomeId: Long, category: String)

    /** 같은 출처·유형·설명의 과거 분류가 모두 일치할 때만 기존 카테고리를 제공한다. */
    @Query(
        """
        SELECT i.id, i.source, i.type, i.description, history.category AS previousCategory
        FROM incomes AS i
        LEFT JOIN (
            SELECT source, type, description, MIN(category) AS category
            FROM incomes
            WHERE transferPeerSmsId IS NULL AND type != '환불'
              AND category != '미분류' AND source != ''
            GROUP BY source, type, description
            HAVING COUNT(DISTINCT category) = 1 AND (
                MIN(category) IN (:incomeCategories)
                OR MIN(category) IN (SELECT displayName FROM custom_categories WHERE categoryType = 'INCOME')
            )
        ) AS history
        ON i.source = history.source AND i.type = history.type AND i.description = history.description
        WHERE i.transferPeerSmsId IS NULL AND i.type != '환불' AND i.category = '미분류'
        ORDER BY i.dateTime DESC
        """
    )
    suspend fun getPendingClassifications(incomeCategories: List<String>): List<PendingIncomeClassification>

    /** 미분류 수입 수 조회 */
    @Query("SELECT COUNT(*) FROM incomes WHERE transferPeerSmsId IS NULL AND type != '환불' AND category = '미분류'")
    suspend fun getUnclassifiedIncomeCount(): Int

    /** 조회 이후 직접 분류하거나 내용을 바꾼 수입, 새로 연결한 이체는 유지한다. */
    @Query(
        """
        UPDATE incomes SET category = :newCategory
        WHERE id IN (:ids) AND source = :source AND type = :type AND description = :description
          AND transferPeerSmsId IS NULL AND type != '환불' AND category = '미분류'
        """
    )
    suspend fun classifyPendingIncomes(
        ids: List<Long>,
        source: String,
        type: String,
        description: String,
        newCategory: String
    ): Int

    /** 설명/출처 키워드 기준 카테고리 일괄 변경 */
    @Query(
        """
        UPDATE incomes
        SET category = :newCategory
        WHERE description LIKE '%' || :keyword || '%'
           OR source LIKE '%' || :keyword || '%'
        """
    )
    suspend fun updateCategoryByKeyword(keyword: String, newCategory: String): Int

    /** 설명/출처 키워드 기준 고정 수입 일괄 변경 */
    @Query(
        """
        UPDATE incomes
        SET isRecurring = :isRecurring
        WHERE description LIKE '%' || :keyword || '%'
           OR source LIKE '%' || :keyword || '%'
        """
    )
    suspend fun updateRecurringByKeyword(keyword: String, isRecurring: Boolean): Int

    /** 검색 (설명, 유형, 출처, 카테고리, 메모에서 검색) */
    @Query(
        """
        SELECT * FROM incomes
        WHERE instr(replace(lower(description), ' ', ''), :text) > 0
           OR instr(replace(lower(type), ' ', ''), :text) > 0
           OR instr(replace(lower(source), ' ', ''), :text) > 0
           OR instr(replace(lower(category), ' ', ''), :text) > 0
           OR instr(replace(lower(memo), ' ', ''), :text) > 0
           OR (transferPeerSmsId IS NOT NULL AND :text IN ('내계좌이체', '이체'))
           OR amount = :amount
           OR senderAddress IN (:senders)
        ORDER BY dateTime DESC
    """
    )
    suspend fun findIncomeEntries(text: String, amount: Int?, senders: List<String>): List<IncomeEntity>

    suspend fun searchIncomes(query: String): List<IncomeEntity> {
        val term = LedgerSearchTerm.parse(query)
        if (term.text.isEmpty()) return emptyList()
        return findIncomeEntries(term.text, term.amount, term.senders)
    }

}

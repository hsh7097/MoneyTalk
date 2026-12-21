package com.sanha.moneytalk.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.sanha.moneytalk.core.database.entity.CategoryMappingEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.util.StoreNameNormalizer
import kotlinx.coroutines.flow.Flow

@Dao
interface CategoryMappingDao {

    suspend fun getCategoryByStoreName(storeName: String): CategoryMappingEntity? {
        val key = StoreNameNormalizer.normalizeForComparison(storeName)
        if (key.isEmpty()) return null
        return findExactMapping(key, Category.UNCLASSIFIED.displayName)
    }

    /** 백업에 같은 가게의 여러 표기가 남은 경우 사용자 수정, 최신 수정 순으로 선택한다. */
    @Query(
        """
        SELECT * FROM category_mappings
        WHERE replace(replace(replace(replace(replace(replace(lower(storeName),
              ' ', ''), char(9), ''), char(10), ''), char(13), ''), char(160), ''), char(12288), '') = :key
          AND trim(category) != '' AND category != :unclassified
        ORDER BY (source = 'user') DESC, updatedAt DESC, id DESC
        LIMIT 1
    """
    )
    suspend fun findExactMapping(key: String, unclassified: String): CategoryMappingEntity?

    /**
     * 모든 매핑 조회
     */
    @Query("SELECT * FROM category_mappings ORDER BY updatedAt DESC")
    fun getAllMappings(): Flow<List<CategoryMappingEntity>>

    /**
     * 모든 매핑 조회 (한 번)
     */
    @Query("SELECT * FROM category_mappings ORDER BY updatedAt DESC")
    suspend fun getAllMappingsOnce(): List<CategoryMappingEntity>

    /**
     * 매핑 개수
     */
    @Query("SELECT COUNT(*) FROM category_mappings")
    suspend fun getMappingCount(): Int

    /**
     * 새 매핑 추가 (충돌 시 무시)
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(mapping: CategoryMappingEntity): Long

    /**
     * 새 매핑 추가 (충돌 시 교체)
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrReplace(mapping: CategoryMappingEntity): Long

    /**
     * 여러 매핑 추가
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(mappings: List<CategoryMappingEntity>)

    @Query("SELECT storeName FROM category_mappings WHERE source = 'user'")
    suspend fun userStoreNames(): List<String>

    /** 원격 결과가 돌아올 때까지 생긴 사용자 매핑도 조회와 같은 기준으로 보호한다. */
    @Transaction
    suspend fun insertAutomatic(mappings: List<CategoryMappingEntity>) {
        if (mappings.isEmpty()) return
        val manual = userStoreNames().mapTo(mutableSetOf(), StoreNameNormalizer::normalizeForComparison)
        insertAll(mappings.filterNot { StoreNameNormalizer.normalizeForComparison(it.storeName) in manual })
    }

    /**
     * 매핑 업데이트
     */
    @Update
    suspend fun update(mapping: CategoryMappingEntity)

    /**
     * 가게명으로 카테고리 업데이트
     */
    @Query(
        """
        UPDATE category_mappings
        SET category = :category, source = :source, updatedAt = :updatedAt
        WHERE replace(lower(storeName), ' ', '') = replace(lower(:storeName), ' ', '')
    """
    )
    suspend fun updateCategoryByStoreName(
        storeName: String,
        category: String,
        source: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    /**
     * 매핑 삭제
     */
    @Query("DELETE FROM category_mappings WHERE id = :id")
    suspend fun deleteById(id: Long)

    /**
     * 모든 매핑 삭제
     */
    @Query("DELETE FROM category_mappings")
    suspend fun deleteAll()

    /**
     * 특정 출처의 매핑만 삭제
     */
    @Query("DELETE FROM category_mappings WHERE source = :source")
    suspend fun deleteBySource(source: String)
}

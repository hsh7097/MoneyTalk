package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.dao.CategoryMappingDao
import com.sanha.moneytalk.core.database.dao.StoreRuleDao
import com.sanha.moneytalk.core.database.entity.CategoryMappingEntity
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.StoreRuleEntity
import com.sanha.moneytalk.core.database.entity.isIncludedInExpenseStats
import com.sanha.moneytalk.core.database.entity.isIncludedInTransferIncomeStats
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.TransferDirection
import com.sanha.moneytalk.core.util.CategoryReferenceProvider
import com.sanha.moneytalk.core.util.StoreNameGrouper
import com.sanha.moneytalk.feature.home.data.CategoryClassifierServiceImpl
import com.sanha.moneytalk.feature.home.data.CategoryRepository
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.home.data.StoreRuleRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferIngestionTest {
    private val dao = RecordingExpenses()
    private val repository = ExpenseRepository(dao)
    private val transfer = Category.TRANSFER_GENERAL.displayName
    private val name = "김*현"
    private val mappings = object : CategoryMappingDao by unusedQueries<CategoryMappingDao>() {
        val saved = mutableMapOf<String, CategoryMappingEntity>()
        override suspend fun getAllMappingsOnce() = saved.values.toList()
        override suspend fun userStoreNames() = saved.values.filter { it.source == "user" }.map { it.storeName }
        override suspend fun insertAutomatic(mappings: List<CategoryMappingEntity>) =
            super<CategoryMappingDao>.insertAutomatic(mappings)
        override suspend fun insertAll(mappings: List<CategoryMappingEntity>) {
            mappings.forEach { saved[it.storeName] = it }
        }
    }
    private val rules = mutableListOf<StoreRuleEntity>()
    private val categories = CategoryRepository(mappings)
    private val service = CategoryClassifierServiceImpl(
        categories, unusedQueries(), repository, IncomeRepository(RecordingIncomeDao()), unusedQueries(),
        StoreNameGrouper(SmsEmbeddingService()), CategoryReferenceProvider(mappings),
        StoreRuleRepository(object : StoreRuleDao by unusedQueries<StoreRuleDao>() {
            override suspend fun getAllOnce() = rules.toList()
        })
    )

    @Test
    fun firstBatchAndReusedMappingHaveSameDirectionAndStats() = runBlocking {
        val first = withdrawal(1)
        service.initCategoryCache()
        assertEquals("미분류", service.getCategory(name, first.originalSms))
        val classified = service.classifyStoreNamesInMemory(listOf(name), allowRemote = false).getValue(name)
        assertEquals(transfer, classified)
        repository.insertAllIngested(listOf(first.copy(category = classified)))
        service.flushPendingMappings()
        service.clearCategoryCache()
        service.initCategoryCache()
        val saved = service.getCategory(name, withdrawal(2).originalSms)
        assertEquals(transfer, saved)
        repository.insertAllIngested(listOf(withdrawal(2).copy(category = saved)))
        repository.insertIngested(withdrawal(3).copy(category = saved))
        assertEquals(3, dao.rows.size)
        for (row in dao.rows) {
            assertEquals(transfer, row.category)
            assertEquals("TRANSFER", row.transactionType)
            assertEquals(TransferDirection.WITHDRAWAL.dbValue, row.transferDirection)
            assertTrue(row.isIncludedInExpenseStats())
            assertFalse(row.isIncludedInTransferIncomeStats())
        }
        assertEquals(90_000, dao.rows.filter { it.isIncludedInExpenseStats() }.sumOf { it.amount })
    }

    @Test
    fun explicitExclusionAndExistingTransferDirectionArePreserved() = runBlocking {
        val excluded = withdrawal(1).copy(isExcludedFromStats = true)
        val paired = withdrawal(2).copy(transferPeerSmsId = "paired")
        val incoming = withdrawal(3).copy(transactionType = "TRANSFER", transferDirection = "DEPOSIT")
        repository.insertAllIngested(listOf(excluded, paired, incoming))
        assertEquals("WITHDRAWAL", dao.rows[0].transferDirection)
        assertTrue(dao.rows[0].isExcludedFromStats)
        assertEquals(paired, dao.rows[1])
        assertEquals(incoming, dao.rows[2])
        assertTrue(dao.rows[2].isIncludedInTransferIncomeStats())
        assertTrue(dao.rows.none { it.isIncludedInExpenseStats() })
    }

    @Test
    fun cachedKeywordsManualChoiceAndExplicitRuleKeepTheirPriorityAcrossBatches() = runBlocking {
        val store = "스마트약국"
        service.initCategoryCache()
        assertEquals("의료/건강", service.getCategory(store, "신한카드 승인 12,300원"))
        service.flushPendingMappings()
        service.clearCategoryCache()
        service.initCategoryCache()
        assertEquals("의료/건강", service.getCategory("스마트 약국", parsedCategory = "식비"))
        categories.saveMapping(store, "생활", "user")
        categories.saveMapping("스마트 약국", "식비", "local")
        service.clearCategoryCache()
        service.initCategoryCache()
        assertEquals("생활", service.getCategory(store, parsedCategory = "식비"))
        rules += StoreRuleEntity(keyword = store, category = "교육/학습")
        val classified = service.classifyStoreNamesInMemory(listOf(store), allowRemote = false)
        assertEquals("교육/학습", classified[store])
        assertEquals("생활", mappings.getAllMappingsOnce().single().category)
        assertEquals("user", mappings.getAllMappingsOnce().single().source)
    }

    @Test
    fun userCategoryOtherMerchantsAndManualInsertAreUnchanged() = runBlocking {
        categories.saveMapping(name, "생활", "user")
        val savedCategory = service.classifyStoreNamesInMemory(listOf(name), allowRemote = false).getValue(name)
        assertEquals("생활", savedCategory)
        val user = withdrawal(1).copy(category = savedCategory)
        val pharmacy = withdrawal(2).copy(storeName = "동네약국", category = "의료/건강")
        val manual = withdrawal(3)
        repository.insertAllIngested(listOf(user, pharmacy))
        repository.insert(manual)
        assertEquals(listOf(user, pharmacy, manual), dao.rows)
    }

    private fun withdrawal(index: Int): ExpenseEntity {
        val time = 1_798_000_000_000L + index * 3_600_000L
        val body = "[신한은행] 12/22 0$index:00 $name 출금 30,000원"
        return ExpenseEntity(
            amount = 30_000, storeName = name, cardName = "신한은행", dateTime = time,
            originalSms = body, smsId = SmsInput.key("15998000", body, time), category = transfer
        )
    }
}

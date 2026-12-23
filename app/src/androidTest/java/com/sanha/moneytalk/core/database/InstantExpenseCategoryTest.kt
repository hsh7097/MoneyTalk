package com.sanha.moneytalk.core.database

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.os.Build
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.core.sms.submitFallbackJob
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.StoreRuleEntity
import com.sanha.moneytalk.feature.home.data.CategoryRepository
import com.sanha.moneytalk.feature.home.data.GeminiCategoryRepository
import com.sanha.moneytalk.feature.home.data.InstantExpenseCategoryProcessor
import com.sanha.moneytalk.feature.home.data.InstantExpenseCategoryProcessor.Outcome
import com.sanha.moneytalk.feature.home.data.ReceiptCategoryPolicy
import com.sanha.moneytalk.feature.home.data.ReceiptClassifier
import com.sanha.moneytalk.feature.home.data.StoreRuleRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InstantExpenseCategoryTest {
    private lateinit var db: AppDatabase
    private lateinit var worker: InstantExpenseCategoryProcessor
    private lateinit var rules: StoreRuleRepository
    private lateinit var mappings: CategoryRepository
    private val fake = FakeCategoryAi()

    @Before fun start() {
        db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
        mappings = CategoryRepository(db.categoryMappingDao())
        rules = StoreRuleRepository(db.storeRuleDao())
        worker = InstantExpenseCategoryProcessor(db, mappings, rules, fake)
    }

    @After fun close() = db.close()

    private suspend fun receipt(name: String = "가상오솔길") : ExpenseEntity {
        val row = ExpenseEntity(amount = 18_721, storeName = name, category = "미분류", cardName = "가상카드",
            dateTime = 1234, originalSms = "합성 전용 원문", smsId = "test-instant-$name", senderAddress = "15880000")
        return row.copy(id = db.expenseDao().insert(row))
    }

    @Test fun immediateSchedulingUsesAvailableOsModeAndFallsBackOnceOnQuotaFailure() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val jobs = mutableListOf<JobInfo>()
        assertTrue(submitFallbackJob(context, true) { job ->
            jobs += job
            if (Build.VERSION.SDK_INT >= 31 && job.isExpedited) JobScheduler.RESULT_FAILURE else JobScheduler.RESULT_SUCCESS
        })
        if (Build.VERSION.SDK_INT >= 31) {
            assertEquals(listOf(true, false), jobs.map { it.isExpedited })
        } else assertEquals(1, jobs.size)
        assertTrue(jobs.all { it.isPersisted && it.networkType == JobInfo.NETWORK_TYPE_ANY })
        jobs.clear()
        assertTrue(submitFallbackJob(context, false) { jobs += it; JobScheduler.RESULT_SUCCESS })
        assertEquals(1, jobs.size)
        if (Build.VERSION.SDK_INT >= 31) assertFalse(jobs.single().isExpedited)
    }

    @Test fun sendsOnlyMerchantThenUpdatesOneRowAndReusesConfirmedMapping() = runBlocking(Dispatchers.IO) {
        val row = receipt()
        val task = checkNotNull(ReceiptCategoryPolicy.task(row))
        val twin = row.copy(id = 0, smsId = "test-another-same-name")
        val twinId = db.expenseDao().insert(twin)
        assertEquals(Outcome.APPLIED, worker.classify(task))
        assertEquals(listOf(row.storeName), fake.requests)
        assertEquals("식비", db.expenseDao().getExpenseById(row.id)?.category)
        assertEquals("미분류", db.expenseDao().getExpenseById(twinId)?.category)
        assertEquals(Outcome.DONE, worker.classify(task))
        assertEquals(Outcome.APPLIED, worker.classify(checkNotNull(ReceiptCategoryPolicy.task(twin.copy(id = twinId)))))
        assertEquals(1, fake.requests.size)
        assertEquals(1, fake.checks)
        assertEquals("식비", mappings.getCategoryByStoreName(row.storeName))
    }

    @Test fun userEditDuringRequestWinsWithoutCachingLateAnswer() = runBlocking(Dispatchers.IO) {
        val row = receipt()
        fake.afterSend = { db.expenseDao().updateCategoryById(row.id, "직접 지정") }
        assertEquals(Outcome.DONE, worker.classify(checkNotNull(ReceiptCategoryPolicy.task(row))))
        assertEquals("직접 지정", db.expenseDao().getExpenseById(row.id)?.category)
        assertEquals(0, mappings.getMappingCount())
    }

    @Test fun newRuleDuringRequestWinsAndOriginalEtcNeverSent() = runBlocking(Dispatchers.IO) {
        val row = receipt()
        fake.afterSend = { rules.upsert(StoreRuleEntity(keyword = row.storeName, category = "기타")) }
        assertEquals(Outcome.APPLIED, worker.classify(checkNotNull(ReceiptCategoryPolicy.task(row))))
        assertEquals("기타", db.expenseDao().getExpenseById(row.id)?.category)
        assertNull(ReceiptCategoryPolicy.task(row.copy(category = "기타")))
        assertNull(ReceiptCategoryPolicy.task(row.copy(storeName = "정산 계좌 123456")))
        assertNull(ReceiptCategoryPolicy.task(row.copy(senderAddress = "app:sample")))
        assertNull(ReceiptCategoryPolicy.task(row.copy(transactionType = "TRANSFER")))
        assertEquals(0, mappings.getMappingCount())
    }

    @Test fun noOutboundCallWhileUnavailableAndNoImmediateReplayOfAmbiguousFailure() = runBlocking(Dispatchers.IO) {
        val row = receipt()
        val task = checkNotNull(ReceiptCategoryPolicy.task(row))
        fake.ready = false
        assertEquals(Outcome.RETRY, worker.classify(task))
        assertTrue(fake.requests.isEmpty())
        fake.ready = true
        fake.answer = null
        assertEquals(Outcome.DONE, worker.classify(task))
        assertEquals(listOf(row.storeName), fake.requests)
        assertEquals("미분류", db.expenseDao().getExpenseById(row.id)?.category)
    }

    private class FakeCategoryAi : GeminiCategoryRepository {
        var ready = true
        var answer: String? = "식비"
        val requests = mutableListOf<String>()
        var afterSend: suspend () -> Unit = {}
        var checks = 0
        override suspend fun canAttemptClassification(): Boolean {
            checks++
            return ready
        }
        override suspend fun hasApiKey() = error("unexpected general availability query")
        override suspend fun prepareReceiptClassifier(): ReceiptClassifier? {
            if (!canAttemptClassification()) return null
            return ReceiptClassifier { storeName, approved ->
                if (!approved()) return@ReceiptClassifier null
                requests += storeName
                afterSend()
                answer
            }
        }
        override suspend fun classifySingleStore(storeName: String): String? = error("unexpected batch prompt")
        override suspend fun classifyStoreNames(storeNames: List<String>): Map<String,String> = error("unexpected batch")
        override suspend fun classifyIncomeSources(incomeDescriptions: Map<String,String>): Map<String,String> = error("unexpected income")
    }
}

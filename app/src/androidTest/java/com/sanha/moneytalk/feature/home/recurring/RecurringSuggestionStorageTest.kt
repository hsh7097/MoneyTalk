package com.sanha.moneytalk.feature.home.recurring

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.recurring.RecurringOptions
import com.sanha.moneytalk.core.recurring.RecurringSettings
import com.sanha.moneytalk.core.recurring.RecurringSuggestions
import com.sanha.moneytalk.core.recurring.withRecurringRule
import com.sanha.moneytalk.core.refund.VisibleTransactions
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 테스트마다 격리한 인메모리 장부와 설정을 쓴다. 네트워크 호출은 모의 처리한다. */
class RecurringSuggestionStorageTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val repo = RecurringSuggestionRepository(db)
    private val job = SupervisorJob()
    private val file = File(context.cacheDir, "${UUID.randomUUID()}.preferences_pb")
    private val store = PreferenceDataStoreFactory.create(
        scope = CoroutineScope(job + Dispatchers.IO), produceFile = { file }
    )
    private val settings = RecurringSettings(store)
    private val visible = VisibleTransactions(emptySet(), emptySet())
    private val zone = ZoneId.systemDefault()
    private val now = LocalDate.of(2026, 12, 16).atTime(12, 0).atZone(zone).toInstant()

    private fun bills(name: String, offset: Long = 0L) = (10..12).map { month ->
        ExpenseEntity(
            id = offset + month, storeName = name, cardName = "테스트카드", amount = 12_000,
            category = Category.ETC.displayName, smsId = "fixture-$offset-$month",
            dateTime = LocalDate.of(2026, month, 8).atTime(9, 0).atZone(zone).toInstant().toEpochMilli(),
            originalSms = "검사용 원문", memo = "보관할 메모"
        )
    }

    @After
    fun close() {
        db.close()
        runBlocking(Dispatchers.IO) { job.cancelAndJoin() }
        file.delete()
    }

    @Test
    fun selectedIdsOnlyAndReingestionPreservesBothUserChoices() = runBlocking(Dispatchers.IO) {
        val rows = bills("삼성화12345") + bills("삼성화45678", 100).map { it.copy(amount = 40_000) }
        val dao = db.expenseDao()
        dao.insertAll(rows)
        val candidate = repo.candidates(rows, now, zone).single { it.rule.amount == 12_000 }
        assertFalse(repo.save(candidate, setOf(112L), visible, now, zone))
        assertFalse(repo.save(candidate, emptySet(), visible, now, zone))
        assertFalse(repo.save(candidate, setOf(12L), VisibleTransactions(setOf("검사용"), emptySet()), now, zone))
        assertTrue(repo.save(candidate, setOf(12L), visible, now, zone))
        assertFalse(repo.save(candidate, setOf(11L), visible, now, zone))
        dao.insertAllIngested(listOf(rows[2], rows[1].copy(isFixed = true)))
        rows.forEach { row ->
            assertEquals(row.copy(isFixed = row.id == 12L), dao.getExpenseById(row.id))
        }
    }

    @Test
    fun refundOrChangedAmountInvalidatesTheWholeSelection() = runBlocking(Dispatchers.IO) {
        val rows = bills("검증관리비")
        val dao = db.expenseDao()
        dao.insertAll(rows)
        val candidate = repo.candidates(rows, now, zone).single()
        dao.update(rows[0].copy(amount = 15_000))
        assertFalse(repo.save(candidate, candidate.pendingIds, visible, now, zone))
        dao.update(rows[0])
        db.incomeDao().insert(
            IncomeEntity(
                amount = 1500, type = "환불", description = "", isRecurring = false,
                dateTime = now.toEpochMilli(), refundExpenseSmsId = rows[1].smsId
            )
        )
        assertTrue(repo.candidates(rows, now, zone).isEmpty())
        assertFalse(repo.save(candidate, candidate.pendingIds, visible, now, zone))
        rows.forEach { assertEquals(it, dao.getExpenseById(it.id)) }
    }

    @Test
    fun optInRulesApplyOnlyToNewPaymentsOnSameLineAndCanBeStopped() = runBlocking(Dispatchers.IO) {
        val rows = bills("KT01000001111").map { it.copy(storeName = it.storeName + it.id + "월") }
        val item = RecurringSuggestions.find(rows, now, zone).single()
        settings.dismiss(item.rule.id)
        assertTrue(settings.options.first().visible(listOf(item)).isEmpty())
        settings.dismiss(null)
        assertEquals(1, settings.options.first().visible(listOf(item)).size)
        assertTrue(settings.rulesForIngestion().isEmpty())
        settings.activate(item.rule, now.toEpochMilli())
        assertFalse(store.data.first().toString().contains("01000001111"))
        val rules = RecurringSettings(store).rulesForIngestion()
        assertFalse(rows.last().withRecurringRule(rules).isFixed)
        val next = rows.last().copy(
            id = 0L, storeName = "KT0100000111101월", amount = 55_500,
            dateTime = LocalDate.of(2027, 1, 8).atStartOfDay(zone).toInstant().toEpochMilli()
        )
        assertTrue(next.withRecurringRule(rules).isFixed)
        assertFalse(next.copy(storeName = "KT0100000222201월").withRecurringRule(rules).isFixed)
        assertFalse(next.copy(cardName = "다른카드").withRecurringRule(rules).isFixed)
        assertFalse(next.copy(isExcludedFromStats = true).withRecurringRule(rules).isFixed)
        settings.deactivate(item.rule.id)
        assertFalse(next.withRecurringRule(settings.rulesForIngestion()).isFixed)
    }

    @Test
    fun oncePerSafeUncertainStoreEvenAcrossConcurrentScreensAndReopening() = runBlocking(Dispatchers.IO) {
        val rows = bills("한빛온라인") + bills("한빛온라인", 100).map { it.copy(cardName = "다른카드") } +
            bills("예시관리비", 200) + bills("이름상점1234", 300) + bills("이미분류한곳", 400)
        val items = RecurringSuggestions.find(rows, now, zone)
        val calls = AtomicInteger()
        suspend fun checkOnce() {
            reviewRecurringOnce(
                items, RecurringSettings(store),
                { if (it == "이미분류한곳") Category.SUBSCRIPTION.displayName else null },
                { true }
            ) { names, approved ->
                assertTrue(approved())
                assertEquals(listOf("한빛온라인"), names)
                calls.incrementAndGet()
                mapOf("한빛온라인" to Category.SUBSCRIPTION.displayName)
            }
        }
        checkOnce()
        assertEquals(0, calls.get())
        settings.approveAi(true)
        coroutineScope { repeat(4) { launch { checkOnce() } } }
        checkOnce()
        assertEquals(1, calls.get())
        val options = settings.options.first()
        assertEquals(Category.SUBSCRIPTION.displayName, options.decision(items.first { it.reviewName == "한빛온라인" }))
        assertFalse(store.data.first().toString().contains("한빛온라인"))
        settings.clear()
        assertEquals(RecurringOptions(), settings.options.first())
    }

    @Test
    fun responseLossDoesNotRetryAndRevokedConsentPreventsSubmission() = runBlocking(Dispatchers.IO) {
        val items = RecurringSuggestions.find(bills("한빛온라인"), now, zone)
        settings.approveAi(true)
        reviewRecurringOnce(items, settings, { null }, { settings.approveAi(false); true }) { _, _ ->
            error("동의 철회 후 요청")
        }
        settings.approveAi(true)
        var calls = 0
        repeat(2) {
            reviewRecurringOnce(items, settings, { null }, { true }) { _, _ ->
                calls++
                emptyMap()
            }
        }
        assertEquals(1, calls)
        assertEquals("", settings.options.first().decision(items.single()))
    }
}

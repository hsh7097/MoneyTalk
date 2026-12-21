package com.sanha.moneytalk.core.database

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.sanha.moneytalk.core.util.BackupData
import com.sanha.moneytalk.core.util.DataBackupManager
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.refund.RefundLinkService
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RefundLinkInstrumentedTest {
    private lateinit var db: AppDatabase
    private lateinit var incomes: IncomeRepository
    private lateinit var service: RefundLinkService
    private val time = 1_796_000_000_000L
    private val purchase = ExpenseEntity(
        id = 8, amount = 19_800, storeName = "푸른서점", category = "교육", cardName = "KB",
        dateTime = time - 7L * 86_400_000, originalSms = "체크카드출금", smsId = "purchase",
        senderAddress = "16449999", memo = "보존할 메모"
    )
    private val refund = IncomeEntity(
        id = 9, amount = 19_800, type = "환불", source = "푸른서점", description = "출금취소", isRecurring = false,
        dateTime = time, originalSms = "KB 출금취소 19,800원", smsId = "cancel",
        senderAddress = "16449999"
    )

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java
        ).build()
        incomes = IncomeRepository(db.incomeDao())
        service = RefundLinkService(db, incomes)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun linkAffectsOnlyRefundPeriodCanUndoAndKeepsOriginal() = runBlocking(Dispatchers.IO) {
        db.expenseDao().insert(purchase)
        incomes.insert(refund)
        incomes.insert(refund.copy(id = 10, type = "급여", amount = 40_000, originalSms = null, smsId = null))
        assertEquals(40_000, incomes.getTotalIncomeByDateRange(time, time))
        assertEquals(1, incomes.refundLedger(incomes.getAllIncomesOnce()).reviewCount)
        val choice = service.choices(refund, listOf(purchase)).single()
        assertTrue(service.link(refund, choice))
        assertFalse(service.link(refund, choice))
        val ledger = incomes.refundLedger(incomes.refundsInPeriod(time, time))
        assertEquals(19_800, ledger.linkedAmount)
        assertEquals(-19_800, ledger.adjustments().single().amount)
        assertEquals(time, ledger.adjustments().single().dateTime)
        assertEquals(0, incomes.refundLedger(incomes.refundsInPeriod(0, time - 1)).linkedAmount)
        assertEquals(0, incomes.refundLedger(incomes.getAllIncomesOnce()) { emptyList() }.linkedAmount)
        assertTrue(service.unlink(ledger.records.single().refund))
        assertEquals(0, incomes.refundLedger(incomes.getAllIncomesOnce()).linkedAmount)
        assertEquals(purchase, db.expenseDao().getExpenseById(purchase.id))
    }

    @Test
    fun exactStoreAndPaymentMethodAreRequiredEvenWhenSavingAChangedChoice() = runBlocking(Dispatchers.IO) {
        val row = refund.copy(source = "㈜쿠팡", amount = 5_000, originalSms = "KB국민체크1234 부분취소 5,000원")
        val same = purchase.copy(storeName = "쿠팡(주)", originalSms = "KB국민체크1234 승인")
        val eats = same.copy(id = 21, smsId = "eats", storeName = "쿠팡이츠")
        val other = same.copy(id = 22, smsId = "shop", storeName = "다른 가게")
        val otherBank = same.copy(
            id = 23, smsId = "kakao", cardName = "카카오뱅크", originalSms = "", senderAddress = "15993333"
        )
        val otherCard = same.copy(id = 24, smsId = "card", originalSms = "KB국민체크4321 승인")
        val list = listOf(other, eats, otherCard, otherBank, same)
        for (payment in list) db.expenseDao().insert(payment)
        incomes.insert(row)

        val choice = service.choices(row, list).single()
        assertEquals(same, choice.purchase)
        assertEquals(listOf(choice), service.choices(row, list, "쿠팡이츠"))
        for (invalid in list.dropLast(1)) {
            assertFalse(service.link(row, choice.copy(purchase = invalid, manualStore = invalid.storeName)))
        }
        assertTrue(service.link(row, choice))
        assertEquals(same.smsId, incomes.getIncomeById(row.id)?.refundExpenseSmsId)
    }

    @Test
    fun missingStoreRequiresExplicitExactNameAndRetainsUneditedRefund() = runBlocking(Dispatchers.IO) {
        val row = refund.copy(source = "")
        val branch = purchase.copy(id = 20, smsId = "other", storeName = "푸른서점 강남점")
        db.expenseDao().insert(purchase)
        db.expenseDao().insert(branch)
        incomes.insert(row)
        val list = listOf(purchase, branch)
        for (name in listOf(null, "", "푸른", "19,800원", "국민은행")) {
            assertTrue(service.choices(row, list, name).isEmpty())
        }
        val found = service.choices(row, list, "푸른 서점").single()
        assertEquals(purchase, found.purchase)
        assertFalse(service.link(row, found.copy(manualStore = null)))
        assertFalse(service.link(row, found.copy(purchase = branch)))
        assertTrue(service.link(row, found))
        val linked = row.copy(refundExpenseSmsId = purchase.smsId)
        assertEquals(linked, incomes.getIncomeById(row.id))
        assertTrue(service.choices(linked, list, "푸른서점 강남점").isEmpty())
        assertTrue(service.unlink(linked))
        assertEquals(row, incomes.getIncomeById(row.id))
    }

    @Test
    fun partialRefundAcrossMonthsPromotesExactBalanceAndPreventsExcess() = runBlocking(Dispatchers.IO) {
        val base = purchase.copy(amount = 50_000, storeName = "쿠팡")
        val later = base.copy(id = 24, dateTime = time - 1, smsId = "later")
        val recent = later.copy(id = 25, dateTime = time, smsId = "recent")
        val first = refund.copy(amount = 20_000, source = "쿠팡")
        val second = first.copy(id = 20, amount = 30_000, dateTime = time + 35L * 86_400_000, smsId = "second")
        val extra = second.copy(id = 21, amount = 1, smsId = "extra")
        val rows = listOf(base, later, recent)
        for (payment in rows) db.expenseDao().insert(payment)
        incomes.insertAll(listOf(first, second, extra))
        val stale = service.choices(second, listOf(base)).single()
        assertTrue(service.link(first, service.choices(first, listOf(base)).single()))
        assertFalse(service.link(second, stale))
        val choices = service.choices(second, rows)
        assertEquals(listOf(base, recent, later), choices.map { it.purchase })
        assertEquals(30_000, choices.first().remaining)
        assertTrue(service.choices(second.copy(amount = 30_001), listOf(base)).isEmpty())
        assertTrue(service.link(second, choices.first()))
        assertTrue(service.choices(extra, listOf(base)).isEmpty())
        assertEquals(50_000, incomes.refundLedger(incomes.getAllIncomesOnce()).linkedAmount)
        assertEquals(base, db.expenseDao().getExpenseById(base.id))
    }

    @Test
    fun concurrentPartialRefundsCannotExceedPurchaseAndOrphansDoNotCount() = runBlocking(Dispatchers.IO) {
        db.expenseDao().insert(purchase)
        val a = refund.copy(amount = 11_000)
        val b = a.copy(id = 10, smsId = "other")
        incomes.insertAll(listOf(a, b))
        val choice = service.choices(a, listOf(purchase)).single()
        val result = listOf(a, b).map { row -> async { service.link(row, choice) } }.awaitAll()
        assertEquals(1, result.count { it })
        assertEquals(11_000, incomes.refundLedger(incomes.getAllIncomesOnce()).linkedAmount)
        val c = refund.copy(id = 11, amount = 8_800, dateTime = time + 45L * 86_400_000, smsId = "later")
        incomes.insert(c)
        assertTrue(service.link(c, service.choices(c, listOf(purchase)).single()))
        assertEquals(19_800, incomes.refundLedger(incomes.getAllIncomesOnce()).linkedAmount)
        db.expenseDao().deleteById(purchase.id)
        val orphans = incomes.refundLedger(incomes.getAllIncomesOnce())
        assertEquals(0, orphans.linkedAmount)
        assertEquals(3, orphans.reviewCount)
    }

    @Test
    fun rejectedPendingFutureAndExcludedTransactionsCannotBeLinked() = runBlocking(Dispatchers.IO) {
        listOf("승인 취소 거절", "환불 예정", "취소 접수").forEach {
            assertTrue(service.choices(refund.copy(originalSms = it), listOf(purchase)).isEmpty())
        }
        assertTrue(service.choices(refund, listOf(
            purchase.copy(dateTime = time + 1000),
            purchase.copy(isExcludedFromStats = true),
            purchase.copy(transactionType = "TRANSFER"),
            purchase.copy(amount = 19_799)
        )).isEmpty())
    }

    @Test
    fun dismissOnlyPendingRefundAndRestoreAfterReingestAndBackup() = runBlocking(Dispatchers.IO) {
        db.expenseDao().insert(purchase)
        incomes.insert(refund)
        val choice = service.choices(refund, listOf(purchase)).single()
        assertTrue(service.setReviewDismissed(refund, true))
        assertFalse(service.link(refund, choice))
        assertFalse(service.setReviewDismissed(refund, true))
        val hidden = refund.copy(refundReviewDismissed = true)
        assertTrue(service.choices(hidden, listOf(purchase)).isEmpty())
        incomes.reconcileIngested(refund, null)
        assertEquals(hidden, incomes.getIncomeById(refund.id))
        val ledger = incomes.refundLedger(incomes.getAllIncomesOnce())
        assertEquals(0, ledger.reviewCount)
        assertEquals(1, ledger.dismissedCount)
        assertEquals(0, ledger.linkedAmount)
        assertEquals(0, incomes.getTotalIncomeByDateRange(time, time))
        val json = DataBackupManager.createBackupJson(listOf(purchase), listOf(hidden), 0, 1)
        fun read(value: String) = DataBackupManager.convertToIncomeEntities(
            Gson().fromJson(value, BackupData::class.java).incomes
        ).single()
        assertTrue(read(json).refundReviewDismissed)
        val old = Gson().fromJson(json, com.google.gson.JsonObject::class.java)
        old.getAsJsonArray("incomes")[0].asJsonObject.remove("refundReviewDismissed")
        assertFalse(read(old.toString()).refundReviewDismissed)
        assertTrue(service.setReviewDismissed(hidden, false))
        assertEquals(refund, incomes.getIncomeById(refund.id))
        assertTrue(service.link(refund, choice))
        assertFalse(service.setReviewDismissed(requireNotNull(incomes.getIncomeById(refund.id)), true))
        assertEquals(19_800, incomes.refundLedger(incomes.getAllIncomesOnce()).linkedAmount)
    }

    @Test
    fun staleEditsAndCompetingLinkCannotUndoDismissal() = runBlocking(Dispatchers.IO) {
        db.expenseDao().insert(purchase)
        incomes.insert(refund)
        val choice = service.choices(refund, listOf(purchase)).single()
        val results = listOf(
            async { service.setReviewDismissed(refund, true) },
            async { service.link(refund, choice) }
        ).awaitAll()
        assertEquals(1, results.count { it })
        val row = requireNotNull(incomes.getIncomeById(refund.id))
        assertTrue(row.refundReviewDismissed xor (row.refundExpenseSmsId != null))
        if (row.refundExpenseSmsId != null) {
            assertTrue(service.unlink(row))
            assertTrue(service.setReviewDismissed(refund, true))
        }
        incomes.update(refund.copy(memo = "새 메모"))
        assertTrue(requireNotNull(incomes.getIncomeById(refund.id)).refundReviewDismissed)
        assertFalse(service.setReviewDismissed(refund.copy(refundReviewDismissed = true), false))
    }

    @Test
    fun regularIncomeAndUnconfirmedRefundsCannotBeDismissed() = runBlocking(Dispatchers.IO) {
        listOf(
            refund.copy(type = "입금"), refund.copy(originalSms = "환불 예정"),
            refund.copy(originalSms = "승인 취소 거절")
        ).forEach { row ->
            incomes.insert(row)
            assertFalse(service.setReviewDismissed(row, true))
            assertEquals(row, incomes.getIncomeById(row.id))
        }
    }
}

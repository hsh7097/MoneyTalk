package com.sanha.moneytalk.feature.splitbill

import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.refund.RefundLedger
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.feature.history.ui.HistoryTransactionListMapper
import com.sanha.moneytalk.feature.history.ui.SortOrder
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.splitbill.data.SplitBillLedger
import com.sanha.moneytalk.feature.splitbill.data.SplitBillSourceCheck
import com.sanha.moneytalk.feature.splitbill.model.SplitBillExpense
import com.sanha.moneytalk.feature.splitbill.model.SplitBillLine
import com.sanha.moneytalk.feature.splitbill.model.SplitBillMember
import com.sanha.moneytalk.feature.splitbill.model.calculateSplitBill
import com.sanha.moneytalk.feature.splitbill.model.toSplitBillExpense
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SplitBillSourceCheckTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: AppDatabase
    private lateinit var expenses: ExpenseRepository
    private lateinit var incomes: IncomeRepository
    private lateinit var cards: OwnedCardRepository
    private lateinit var check: SplitBillSourceCheck
    private val merchant = "합성 식당"
    private val first = ExpenseEntity(
        id = 1, amount = 80_000, storeName = merchant, category = "식비", cardName = "합성카드A",
        dateTime = 100, originalSms = "합성 결제 하나", smsId = "fixture-one", createdAt = 1
    )
    private val second = first.copy(
        id = 2, amount = 20_000, cardName = "합성카드B", dateTime = 200,
        originalSms = "합성 결제 둘", smsId = "fixture-two"
    )
    private val ids = setOf(first.id, second.id)

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        expenses = ExpenseRepository(db.expenseDao())
        incomes = IncomeRepository(db.incomeDao())
        cards = OwnedCardRepository(db.ownedCardDao())
        check = SplitBillSourceCheck(expenses, incomes, SmsExclusionRepository(db.smsExclusionKeywordDao()), cards)
        runBlocking { expenses.insertAll(listOf(first, second)) }
    }

    @After fun tearDown() { db.close() }

    @Test fun perPaymentSharesDriveSearchAndTotalsWithoutCompoundingOrAddingIncome() = runBlocking {
        val ledger = SplitBillLedger(db, incomes, DataRefreshEvent())
        val rows = listOf(first, second)
        val result = requireNotNull(calculateSplitBill(List(4) { SplitBillMember(it) }, listOf(
            SplitBillLine(requireNotNull(first.toSplitBillExpense(0))),
            SplitBillLine(requireNotNull(second.toSplitBillExpense(0)), setOf(0, 1, 2))
        )))
        assertTrue(ledger.apply(rows, result))
        val applied = db.expenseDao().getAllExpensesOnce().sortedBy { it.id }
        assertEquals(rows, applied.map { it.copy(split = null) })
        assertEquals(listOf(20_000, 6_667), applied.map { it.spendingAmount })
        assertEquals(listOf(4, 3), applied.map { it.split?.people })
        assertEquals(26_667, expenses.getTotalExpenseByDateRange(0, 500))
        assertEquals(26_667, expenses.getExpenseSumByCategory(0, 500).single().total)
        assertEquals(listOf(applied.last()), expenses.searchExpenses("6667"))
        assertTrue(db.incomeDao().getAllIncomesOnce().isEmpty())
        assertFalse(ledger.apply(rows, result))
        assertTrue(ledger.apply(applied, result))
        assertEquals(26_667, expenses.getTotalExpenseByDateRange(0, 500))
        assertTrue(ledger.undo(applied.first()))
        assertFalse(ledger.undo(applied.first()))
        assertEquals(86_667, expenses.getTotalExpenseByDateRange(0, 500))
    }

    @Test fun resplitReplacesPriorShareAndUndoRestoresFullPayment() = runBlocking {
        val ledger = SplitBillLedger(db, incomes, DataRefreshEvent())
        val purchase = first.copy(amount = 60_000)
        val dao = db.expenseDao()
        dao.update(purchase)
        suspend fun read() = requireNotNull(dao.getExpenseById(purchase.id))
        for ((count, cost) in listOf(2 to 30_000, 3 to 20_000)) {
            val row = read()
            val result = requireNotNull(calculateSplitBill(
                List(count) { SplitBillMember(it) },
                listOf(SplitBillLine(requireNotNull(row.toSplitBillExpense(0))))
            ))
            assertEquals(cost.toLong(), result.spendingAfterSplit)
            assertTrue(ledger.apply(listOf(row), result))
            assertEquals(cost, read().spendingAmount)
            assertEquals(purchase.amount, read().amount)
        }
        assertTrue(ledger.undo(read()))
        assertEquals(purchase, read())
        assertTrue(db.incomeDao().getAllIncomesOnce().isEmpty())
    }

    @Test fun changedRowBlocksWholeSelectionAndPartialSplitSurvivesReparsing() = runBlocking {
        val ledger = SplitBillLedger(db, incomes, DataRefreshEvent())
        val rows = listOf(first, second)
        val result = requireNotNull(calculateSplitBill(List(2) { SplitBillMember(it) },
            rows.map { SplitBillLine(requireNotNull(it.toSplitBillExpense(0)), amountOverride = 12_000) }))
        expenses.updateMemo(second.id, "수정 메모")
        assertFalse(ledger.apply(rows, result))
        assertEquals(first, db.expenseDao().getExpenseById(first.id))
        assertTrue(ledger.apply(db.expenseDao().getAllExpensesOnce(), result))
        db.expenseDao().insertIngested(second.copy(amount = 50_000), reconcileExisting = true)
        val row = requireNotNull(db.expenseDao().getExpenseById(second.id))
        assertEquals(20_000, row.amount)
        assertEquals(14_000, row.spendingAmount)
        assertEquals("수정 메모", row.memo)
        assertEquals(12_000, row.split?.target)
        assertEquals(6_000, row.split?.mine)
    }

    @Test fun linkedRefundIsSubtractedExactlyOnceAndLateRefundBlocksStalePreview() = runBlocking {
        val ledger = SplitBillLedger(db, incomes, DataRefreshEvent())
        fun result(returned: Int) = requireNotNull(calculateSplitBill(List(2) { SplitBillMember(it) },
            listOf(SplitBillLine(requireNotNull(second.toSplitBillExpense(returned))))))
        val refund = IncomeEntity(
            amount = 2_000, type = "환불", description = "합성 부분 환불", isRecurring = false, dateTime = 400,
            smsId = "fixture-refund", refundExpenseSmsId = second.smsId
        )
        incomes.insert(refund)
        assertFalse(ledger.apply(listOf(second), result(0)))
        assertTrue(ledger.apply(listOf(second), result(2_000)))
        val applied = requireNotNull(db.expenseDao().getExpenseById(second.id))
        assertEquals(11_000, applied.spendingAmount)
        val adjustment = RefundLedger.reconcile(listOf(refund), listOf(applied), listOf(refund)).adjustments().single()
        assertEquals(9_000, applied.spendingAmount + adjustment.spendingAmount)
        assertEquals(1, db.incomeDao().getAllIncomesOnce().size)
    }

    @Test fun upgradingAnExistingLedgerKeepsAllOriginalFieldsAndDoesNotInventASplit() = runBlocking {
        // Use a private fixture and the production Room validator. DROP COLUMN requires SQLite >= 3.35.
        org.junit.Assume.assumeTrue(Build.VERSION.SDK_INT >= 35)
        val name = "split-migration-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_11_12).build()
        try {
            val fixture = open()
            try {
                fixture.expenseDao().insert(first)
            } finally {
                fixture.close()
            }
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
                for (column in listOf("split_target", "split_mine", "split_people")) {
                    it.execSQL("ALTER TABLE expenses DROP COLUMN $column")
                }
                it.version = 11
            }
            val upgraded = open()
            try {
                assertEquals(first, upgraded.expenseDao().getExpenseById(first.id))
                assertEquals(first.amount, upgraded.expenseDao().getTotalExpenseByDateRange(0, 500))
            } finally {
                upgraded.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun reorderedSearchAndDateRangeRetainBothSameMerchantIdsAndOnlyCurrentPageRows() = runBlocking {
        val search = expenses.searchExpenses(merchant)
        val month = expenses.getExpensesByDateRangeOnce(0, 300)
        val sorted = HistoryTransactionListMapper(context).sortExpenses(month, SortOrder.AMOUNT_DESC)
        assertEquals(listOf(second, first), search)
        assertEquals(listOf(first, second), sorted)
        val expected = mapOf(
            first.id to SplitBillExpense(first.id, merchant, 80_000),
            second.id to SplitBillExpense(second.id, merchant, 20_000)
        )
        var showingSearch = true
        assertEquals(expected, check.read(ids) {
            (if (showingSearch) search else sorted).also { showingSearch = false }.asSequence()
        })
        val narrowerPeriod = expenses.getExpensesByDateRangeOnce(150, 300)
        assertEquals(expected.filterKeys { it == second.id }, check.read(ids) { narrowerPeriod.asSequence() })
    }

    @Test fun staleSearchRowsWithChangedAmountOrMetadataWaitForFreshDataAndApplyLinkedRefunds() = runBlocking {
        val cached = expenses.searchExpenses(merchant)
        expenses.updateAmount(first.id, 70_000)
        expenses.updateMemo(second.id, "새 합성 메모")
        assertEquals(emptyMap<Long, SplitBillExpense>(), check.read(ids) { cached.asSequence() })

        incomes.insert(IncomeEntity(
            amount = 2_000, type = "환불", description = "합성 부분 환불", isRecurring = false, dateTime = 400,
            smsId = "fixture-refund", refundExpenseSmsId = second.smsId
        ))
        val fresh = expenses.searchExpenses(merchant)
        assertEquals(mapOf(
            first.id to SplitBillExpense(first.id, merchant, 70_000),
            second.id to SplitBillExpense(second.id, merchant, 18_000, 20_000)
        ), check.read(ids) { fresh.asSequence() })
    }

    @Test fun hiddenCardAndDeletedExpenseAreExcludedWhilePageStillContainsBoth() = runBlocking {
        val cached = expenses.searchExpenses(merchant)
        cards.addManualCard(first.cardName, isOwned = false)
        val visible = check.read(ids) { cached.asSequence() }
        assertEquals(setOf(second.id), visible?.keys)
        expenses.deleteById(second.id)
        assertEquals(emptyMap<Long, SplitBillExpense>(), check.read(ids) { cached.asSequence() })
    }

    @Test fun loadingBeforeOrAfterDbReadBlocksSharingAndAChangedPageDropsDepartedIds() = runBlocking {
        val cached = expenses.searchExpenses(merchant)
        assertNull(check.read(ids) { null })
        var reads = 0
        assertNull(check.read(ids) { if (reads++ == 0) cached.asSequence() else null })
        reads = 0
        val verified = check.read(ids) {
            if (reads++ == 0) cached.asSequence() else sequenceOf(first)
        }
        assertEquals(setOf(first.id), verified?.keys)
    }
}

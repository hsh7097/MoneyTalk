package com.sanha.moneytalk.feature.splitbill

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.feature.history.ui.HistoryTransactionListMapper
import com.sanha.moneytalk.feature.history.ui.SortOrder
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.splitbill.data.SplitBillSourceCheck
import com.sanha.moneytalk.feature.splitbill.model.SplitBillExpense
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
            second.id to SplitBillExpense(second.id, merchant, 18_000)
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

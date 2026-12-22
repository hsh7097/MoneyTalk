package com.sanha.moneytalk.feature.transactionedit

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.CustomCategoryRepository
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.model.CategoryProvider
import com.sanha.moneytalk.core.ui.AppSnackbarBus
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.feature.home.data.CategoryClassifierService
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.home.data.StoreRuleRepository
import com.sanha.moneytalk.feature.home.data.StoreRuleSyncService
import com.sanha.moneytalk.feature.splitbill.model.SplitBillExpense
import com.sanha.moneytalk.feature.transactionactions.data.TransactionQuickActionService
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditArgs
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditViewModel
import com.sanha.moneytalk.feature.transactionedit.ui.model.TransactionType
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TransactionEditSplitBillTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scopes = mutableListOf<Job>()
    private val store = ViewModelStore()
    private lateinit var db: AppDatabase
    private lateinit var expenses: ExpenseRepository
    private lateinit var incomes: IncomeRepository
    private lateinit var cards: OwnedCardRepository
    private val purchase = ExpenseEntity(
        id = 21, amount = 80_000, storeName = "합성 식당", category = "식비", cardName = "합성 카드",
        dateTime = 100, originalSms = "합성 원문", smsId = "test-21", memo = "합성 메모"
    )

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        expenses = ExpenseRepository(db.expenseDao())
        incomes = IncomeRepository(db.incomeDao())
        cards = OwnedCardRepository(db.ownedCardDao())
        runBlocking { expenses.insert(purchase) }
    }

    @After fun tearDown() = runBlocking {
        withContext(Dispatchers.Main) { store.clear() }
        scopes.joinAll()
        db.close()
    }

    @Test fun unsavedChangesCannotEnterOrAuthorizeSharingAndRevertingRestoresSavedSnapshot() = runBlocking {
        val model = open(expenseId = purchase.id)
        val original = model.readSplitBillExpense()
        assertEquals(SplitBillExpense(21, "합성 식당", 80_000), original)
        withContext(Dispatchers.Main) { model.updateMemo("화면에서만 수정") }
        assertTrue(model.isSplitBillCandidate(model.uiState.value))
        assertFalse(model.canStartSplitBill(model.uiState.value))
        assertNull(model.readSplitBillExpense())
        withContext(Dispatchers.Main) { model.updateMemo(purchase.memo!!) }
        assertEquals(original, model.readSplitBillExpense())
        withContext(Dispatchers.Main) { model.setTransactionType(TransactionType.TRANSFER) }
        assertFalse(model.isSplitBillCandidate(model.uiState.value))
        assertNull(model.readSplitBillExpense())
        assertEquals(purchase, expenses.getExpenseById(purchase.id))
        assertTrue(db.incomeDao().getAllIncomesOnce().isEmpty())
    }

    @Test fun newIncomeTransferZeroAndFullyRefundedRowsNeverOfferAnOriginalPayment() = runBlocking {
        incomes.insert(refund(purchase.amount).copy(id = purchase.id))
        val transfer = purchase.copy(id = 22, smsId = "test-22", transactionType = "TRANSFER")
        val zero = purchase.copy(id = 23, smsId = "test-23", amount = 0)
        expenses.insertAll(listOf(transfer, zero))
        for (model in listOf(open(), open(incomeId = purchase.id), open(expenseId = transfer.id),
            open(expenseId = zero.id), open(expenseId = purchase.id))) {
            withContext(Dispatchers.Main) { model.setTransactionType(TransactionType.EXPENSE) }
            assertFalse(model.isSplitBillCandidate(model.uiState.value))
            assertNull(model.readSplitBillExpense())
        }
    }

    @Test fun refreshUsesCurrentRefundAndVisibilityAndRejectsMetadataChangesAndDeletion() = runBlocking {
        val model = open(expenseId = purchase.id)
        val displayed = requireNotNull(model.readSplitBillExpense())
        incomes.insert(refund(15_000))
        assertEquals(displayed.copy(amount = 65_000), model.readSplitBillExpense())
        assertNotEquals(displayed, model.readSplitBillExpense())
        cards.addManualCard(purchase.cardName, isOwned = false)
        assertNull(model.readSplitBillExpense())
        assertFalse(open(expenseId = purchase.id).let { it.isSplitBillCandidate(it.uiState.value) })
        cards.addManualCard(purchase.cardName, isOwned = true)
        expenses.updateMemo(purchase.id, "원장에서 변경")
        assertNull(model.readSplitBillExpense())
        val reopened = open(expenseId = purchase.id)
        assertEquals(65_000L, reopened.readSplitBillExpense()?.amount)
        expenses.deleteById(purchase.id)
        expenses.insert(purchase.copy(id = 24, smsId = "test-24"))
        assertNull(reopened.readSplitBillExpense())
    }

    private fun refund(amount: Int) = IncomeEntity(
        amount = amount, type = "환불", description = "합성 환불", isRecurring = false, dateTime = 200,
        smsId = "test-refund", refundExpenseSmsId = purchase.smsId
    )

    private suspend fun open(expenseId: Long = -1, incomeId: Long = -1): TransactionEditViewModel {
        val categories = CustomCategoryRepository(db.customCategoryDao())
        val provider = CategoryProvider(categories)
        val events = DataRefreshEvent()
        val rules = StoreRuleRepository(db.storeRuleDao())
        val classifier = Proxy.newProxyInstance(CategoryClassifierService::class.java.classLoader,
            arrayOf(CategoryClassifierService::class.java)) { _, method, _ ->
            error("A split-bill read must not classify transactions: ${method.name}")
        } as CategoryClassifierService
        val model = withContext(Dispatchers.Main) {
            TransactionEditViewModel(
                SavedStateHandle(mapOf(TransactionEditArgs.EXPENSE_ID to expenseId, TransactionEditArgs.INCOME_ID to incomeId)),
                db, expenses, incomes, TransactionQuickActionService(db, expenses, incomes, provider, categories, events),
                events, AppSnackbarBus(), rules, StoreRuleSyncService(rules, expenses, classifier), categories, provider,
                SettingsDataStore(context), SmsExclusionRepository(db.smsExclusionKeywordDao()), cards, context
            ).also {
                store.put("detail-${scopes.size}", it)
                scopes += it.viewModelScope.coroutineContext[Job]!!
            }
        }
        withTimeout(5_000) { model.uiState.first { !it.isLoading } }
        return model
    }
}

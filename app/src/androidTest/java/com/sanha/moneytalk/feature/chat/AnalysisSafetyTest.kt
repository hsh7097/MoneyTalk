package com.sanha.moneytalk.feature.chat

import android.content.Context
import android.os.Build
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.entity.ChatSessionEntity
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.util.ActionType
import com.sanha.moneytalk.core.util.CategoryReferenceProvider
import com.sanha.moneytalk.core.util.DataAction
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.core.util.LocalChatQueryRouter
import com.sanha.moneytalk.feature.chat.analysis.SpendingAnalysis
import com.sanha.moneytalk.feature.chat.data.ChatActionExecutor
import com.sanha.moneytalk.feature.chat.data.ChatAnalyticsCalculator
import com.sanha.moneytalk.feature.chat.data.ChatQueryExecutor
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AnalysisSafetyTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var expenses: ExpenseRepository
    private lateinit var incomes: IncomeRepository
    private lateinit var actions: ChatActionExecutor
    private lateinit var queries: ChatQueryExecutor
    private val date = LocalDate.of(2026, 11, 10).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val payment = ExpenseEntity(
        id = 1, storeName = "예시가게", amount = 19_800, category = "식비", cardName = "KB국민체크",
        senderAddress = "15881688", originalSms = "", smsId = "qa-action-1", dateTime = date
    )
    private val second = payment.copy(id = 2, smsId = "qa-action-2", amount = 9_000, storeName = "예시가게 2")
    private val refund = IncomeEntity(
        id = 1, smsId = "qa-credit", amount = 5_000, dateTime = date + 1, isRecurring = false,
        type = "환불", description = "부분환불", refundExpenseSmsId = payment.smsId
    )

    @Before
    fun setup() {
        check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone"))
        context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        expenses = ExpenseRepository(db.expenseDao())
        incomes = IncomeRepository(db.incomeDao())
        val cards = OwnedCardRepository(db.ownedCardDao())
        val exclusions = SmsExclusionRepository(db.smsExclusionKeywordDao())
        actions = ChatActionExecutor(
            db, expenses, exclusions, cards, CategoryReferenceProvider(db.categoryMappingDao()),
            DataRefreshEvent(), db.budgetDao()
        )
        queries = ChatQueryExecutor(
            expenses, incomes, cards, SettingsDataStore(context), exclusions,
            db.budgetDao(), ChatAnalyticsCalculator(), context
        )
    }

    @After
    fun close() = db.close()

    @Test
    fun previewIsReadOnlyAndOnlySelectedRowsChange() = runBlocking<Unit>(Dispatchers.IO) {
        expenses.insertAll(listOf(payment, second))
        val action = DataAction(type = ActionType.UPDATE_CATEGORY_BY_KEYWORD, searchKeyword = "예시", newCategory = "도서")
        val plan = requireNotNull(actions.preview(listOf(action)))
        assertEquals(2, plan.changes.size)
        assertFalse(actions.applyConfirmed(plan, emptySet()))
        assertEquals(payment, expenses.getExpenseById(1))
        assertTrue(actions.applyConfirmed(plan, setOf(1)))
        assertEquals(payment, expenses.getExpenseById(1))
        assertEquals("도서", expenses.getExpenseById(2)?.category)
        assertFalse(actions.applyConfirmed(plan, setOf(0)))
    }

    @Test
    fun changedTargetsBlockEntireBatchAndLinkedPurchaseIsProtected() = runBlocking<Unit>(Dispatchers.IO) {
        expenses.insert(payment)
        val action = DataAction(type = ActionType.DELETE_BY_KEYWORD, searchKeyword = "예시")
        val preview = requireNotNull(actions.preview(listOf(action)))
        expenses.insert(second)
        assertFalse(actions.applyConfirmed(preview, setOf(0)))
        assertEquals(2, expenses.getAllExpensesOnce().size)
        assertNull(actions.preview(listOf(action.copy(searchKeyword = "%"))))
        incomes.insert(refund)
        assertNull(actions.preview(listOf(action)))
        assertEquals(2, expenses.getAllExpensesOnce().size)
    }

    @Test
    fun directEditsRejectOutdatedRowsAndInvalidAmounts() = runBlocking<Unit>(Dispatchers.IO) {
        expenses.insert(payment)
        val edit = DataAction(type = ActionType.UPDATE_AMOUNT, expenseId = 1, newAmount = 12_000)
        assertNull(actions.preview(listOf(edit.copy(newAmount = -1))))
        val plan = requireNotNull(actions.preview(listOf(edit)))
        expenses.update(payment.copy(memo = "사용자 편집"))
        assertFalse(actions.applyConfirmed(plan, setOf(0)))
        assertEquals(payment.amount, expenses.getExpenseById(1)?.amount)
    }

    @Test
    fun monthlyIssuerAndNetRefundScopeAreAppliedBeforeDisplay() = runBlocking<Unit>(Dispatchers.IO) {
        expenses.insertAll(listOf(
            payment, second.copy(senderAddress = "15993333", cardName = "카카오뱅크"),
            payment.copy(id = 3, smsId = "qa-dec", dateTime = date + 32L * 86_400_000, amount = 387_000)
        ))
        incomes.insert(refund)
        suspend fun answer(question: String): String {
            val route = requireNotNull(LocalChatQueryRouter.tryRoute(question, LocalDate.of(2026, 12, 14)))
            return requireNotNull(queries.execute(route.queries.single())).data
        }
        val kb = answer("11월 국민카드 지출 얼마야?")
        assertTrue(kb, kb.contains("14,800") && kb.contains("2026-11-01") && kb.contains("국민카드"))
        val kakao = answer("11월 카카오뱅크 지출 내역 보여줘")
        assertTrue(kakao, kakao.contains("9,000") && !kakao.contains("19,800") && !kakao.contains("387,000"))
        val whole = answer("11월 총 지출 얼마야?")
        assertTrue(whole, whole.contains("23,800"))
    }

    @Test
    fun localRefundSummaryShowsLinkedAndOpenWithoutPendingNoticesOrIncome() = runBlocking<Unit>(Dispatchers.IO) {
        expenses.insert(payment)
        incomes.insert(refund)
        incomes.insert(refund.copy(id = 2, smsId = "refund-2", senderAddress = "15881688",
            amount = 3_750, refundExpenseSmsId = null))
        incomes.insert(refund.copy(id = 3, smsId = "refund-3", senderAddress = "15993333",
            amount = 7_100, refundExpenseSmsId = null))
        incomes.insert(refund.copy(id = 4, smsId = "refund-4", senderAddress = "15881688",
            amount = 7_600, refundExpenseSmsId = null, originalSms = "승인취소 예정"))
        val route = requireNotNull(LocalChatQueryRouter.tryRoute("11월 국민카드 환불 얼마야?", LocalDate.of(2026, 12, 14)))
        val answer = queries.refundSummary(requireNotNull(route.refundScope))
        assertTrue(answer, answer.contains("8,750") && answer.contains("5,000") && answer.contains("3,750"))
        assertFalse(answer, answer.contains("7,600") || answer.contains("7,100"))
    }

    @Test
    fun crossMonthRefundReducesOnlyCurrentPeriodAndDashboardSumHasEvidence() = runBlocking<Unit>(Dispatchers.IO) {
        expenses.insertAll(listOf(payment, second.copy(dateTime = date + 10)))
        incomes.insert(refund)
        val model = SpendingAnalysis.build(
            expenses.getAllExpensesOnce(), listOf(refund), incomes.refundLedger(listOf(refund)),
            (date + 1)..(date + 20), (date - 10)..date
        )
        assertEquals(4_000L, model.total)
        assertEquals(19_800L, model.previousTotal)
        assertEquals(model.total, model.categories.sumOf { it.total })
        assertEquals(0L, model.income)
        assertEquals(2, model.current.size)
    }

    @Test
    fun historyHidesEmptySessionsWithoutDeletingOldData() = runBlocking<Unit>(Dispatchers.IO) {
        val dao = db.chatDao()
        dao.insertSession(ChatSessionEntity(id = 1, title = "기존", currentSummary = "요약"))
        dao.insertSession(ChatSessionEntity(id = 2))
        assertEquals(listOf(1L), dao.getConversationHistory().first().map { it.id })
        assertEquals(2, dao.getAllSessionsOnce().size)
    }
}

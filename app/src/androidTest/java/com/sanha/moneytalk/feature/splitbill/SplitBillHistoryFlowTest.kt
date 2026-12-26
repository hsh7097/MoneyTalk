package com.sanha.moneytalk.feature.splitbill

import android.accessibilityservice.AccessibilityService
import android.app.Instrumentation
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.CustomCategoryRepository
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.CategoryProvider
import com.sanha.moneytalk.core.theme.MoneyTalkTheme
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.feature.history.ui.HistoryPageData
import com.sanha.moneytalk.feature.history.ui.HistoryPaymentSelectionMenu
import com.sanha.moneytalk.feature.history.ui.selectedRows
import com.sanha.moneytalk.feature.history.ui.TransactionListItem
import com.sanha.moneytalk.feature.history.ui.TransactionListView
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.splitbill.data.SplitBillSourceCheck
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillListHost
import com.sanha.moneytalk.feature.splitbill.ui.SplitBillSelection
import com.sanha.moneytalk.feature.transactionactions.data.TransactionQuickActionService
import com.sanha.moneytalk.feature.transactionactions.ui.BulkTransactionMenu
import com.sanha.moneytalk.feature.transactionactions.ui.TransactionQuickActionViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The second tab's production list, menu and editor, backed only by an isolated synthetic ledger. */
@RunWith(AndroidJUnit4::class)
class SplitBillHistoryFlowTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private val rows = listOf(payment(1, "테스트 식당", 80_000), payment(2, "테스트 카페", 60_000))
    private var page by mutableStateOf<HistoryPageData?>(pageOf(rows))
    private lateinit var database: AppDatabase
    private lateinit var actions: TransactionQuickActionViewModel
    private lateinit var source: SplitBillSourceCheck
    private val selection = SplitBillSelection()
    private val restoration = StateRestorationTester(compose)
    private var beforeRead: suspend () -> Unit = {}
    private var afterRead: (Boolean) -> Unit = {}

    @Before fun showHistoryList() {
        check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone")) {
            "Launch the system chooser only on a disposable emulator"
        }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val categories = CustomCategoryRepository(database.customCategoryDao())
        val expenses = ExpenseRepository(database.expenseDao())
        val incomes = IncomeRepository(database.incomeDao())
        actions = TransactionQuickActionViewModel(TransactionQuickActionService(
            database, expenses, incomes, CategoryProvider(categories), categories, DataRefreshEvent()
        ))
        source = SplitBillSourceCheck(expenses, incomes, SmsExclusionRepository(database.smsExclusionKeywordDao()),
            OwnedCardRepository(database.ownedCardDao()))
        runBlocking { rows.forEach { database.expenseDao().insert(it) } }
        restoration.setContent {
            MoneyTalkTheme {
                HistoryPaymentSelectionMenu(actions, selection, page)
                SplitBillListHost(selection, validateForShare = {
                    beforeRead()
                    selection.applyShareCheck(source.read(selection.expenses.keys) {
                        page?.takeUnless { it.isLoading }?.expenses?.asSequence()
                    }).also(afterRead)
                }, applySplit = {
                    actions.applySplit(selection, it, page.selectedRows(selection.rows.keys), onReload = {})
                }, selectionBar = {
                    BulkTransactionMenu(selection, actions, visibleRows = { keys -> page.selectedRows(keys) }, onReload = {})
                }) {
                    TransactionListView(
                        items = page?.transactionListItems.orEmpty(), isLoading = page?.isLoading != false,
                        isMonthSynced = true, splitBillSelection = selection, onTransactionLongClick = actions::open
                    )
                }
            }
        }
    }

    @After fun closeSyntheticLedger() {
        if (::actions.isInitialized) instrumentation.runOnMainSync { actions.viewModelScope.cancel() }
        if (::database.isInitialized) database.close()
    }

    @Test fun longPressToChooserRestoresDraftAndKeepsTheLedgerUnchanged() {
        selectFromMenu(rows.first().storeName)
        compose.onNodeWithText(rows.first().storeName).performClick()
        compose.onNodeWithText(label(R.string.split_bill_title)).assertIsNotEnabled()
        compose.onNodeWithText(rows.first().storeName).performClick()
        compose.onNodeWithText(rows.last().storeName).performClick()
        compose.onNodeWithText(context.getString(R.string.split_selection_summary, 2, "140,000")).assertIsDisplayed()
        click(R.string.split_bill_title)
        repeat(2) { compose.onNodeWithContentDescription(label(R.string.split_bill_more)).performClick() }
        click(R.string.split_options)
        click(R.string.split_bill_edit_names)
        compose.onNodeWithTag("split_bill_name_1").performTextReplacement("A")
        click(R.string.common_apply)
        val cafe = hasTestTag("split_bill_line_2")
        compose.onNode(hasScrollAction() and hasAnyAncestor(hasTestTag("split_bill_editor"))).performScrollToNode(cafe)
        compose.onNode(hasText(label(R.string.split_bill_edit_participants)) and hasAnyAncestor(cafe)).performClick()
        compose.onNodeWithTag("split_bill_person_3").performClick()
        click(R.string.common_apply)
        click(R.string.split_bill_preview)
        assertFalse(previewText().contains("받을 금액"))
        assertTrue(previewText().contains("A 40,000원"))
        click(R.string.split_bill_edit_amounts)
        compose.onNodeWithTag("split_bill_amount_2").performTextReplacement("30000")
        click(R.string.common_apply)
        restoration.emulateSavedInstanceStateRestore()
        val message = previewText()
        assertTrue(message.contains("테스트 카페 30,000원 (3명)"))
        assertTrue(message.contains("정산 대상 합계 110,000원 / 정산 내 몫 30,000원"))
        assertTrue(message.contains("A 30,000원"))
        assertFalse(message.contains("PRIVATE"))
        shareAndDismissChooser(message)

        compose.onNodeWithContentDescription(label(R.string.action_back)).performClick()
        val totals = context.getString(R.string.split_partial_cost, "30,000원", "30,000원")
        compose.onNode(hasScrollAction() and hasAnyAncestor(hasTestTag("split_bill_editor"))).performScrollToNode(hasText(totals))
        compose.onNodeWithText(totals).assertIsDisplayed()
        compose.onNode(hasText("60,000원") and hasAnyAncestor(hasTestTag("split_spending"))).assertExists()
        compose.onNodeWithContentDescription(label(R.string.action_back)).performClick()
        compose.onNodeWithContentDescription(label(R.string.common_cancel)).performClick()
        compose.onNodeWithText(label(R.string.split_bill_title)).assertDoesNotExist()
        selectFromMenu(rows.first().storeName)
        compose.onNodeWithText(context.getString(R.string.split_selection_summary, 1, "80,000")).assertIsDisplayed()
        runBlocking {
            assertEquals(rows, database.expenseDao().getAllExpensesOnce().sortedBy { it.id })
            assertTrue(database.incomeDao().getAllIncomesOnce().isEmpty())
        }
    }

    @Test fun twoSelectedPaymentsApplyOnlyAfterConfirmationAndKeepOriginalReceipts() {
        selectFromMenu(rows.first().storeName)
        click(R.string.bulk_select_all)
        click(R.string.split_bill_title)
        compose.onNodeWithTag("split_bill_preview").assertDoesNotExist()
        compose.onNode(hasText("70,000원") and hasAnyAncestor(hasTestTag("split_spending"))).assertIsDisplayed()
        compose.onNodeWithTag("split_apply").assertIsEnabled().performClick()
        assertEquals(rows, runBlocking { database.expenseDao().getAllExpensesOnce().sortedBy { it.id } })
        compose.onNodeWithTag("split_confirm").performClick()
        compose.waitUntil(15_000) { !selection.isActive }
        val saved = runBlocking { database.expenseDao().getAllExpensesOnce().sortedBy { it.id } }
        assertEquals(rows, saved.map { it.copy(split = null) })
        assertEquals(listOf(40_000, 30_000), saved.map { it.spendingAmount })
        assertTrue(runBlocking { database.incomeDao().getAllIncomesOnce().isEmpty() })
        compose.runOnIdle { page = pageOf(saved) }
        compose.onNodeWithText(context.getString(R.string.split_card_original, "80,000")).assertIsDisplayed()
        selectFromMenu(saved.first().storeName)
        click(R.string.bulk_select_all)
        compose.onNodeWithText(context.getString(R.string.split_selection_summary, 2, "70,000")).assertIsDisplayed()
        click(R.string.split_bill_title)
        click(R.string.split_bill_preview)
        assertTrue(previewText().endsWith("각 70,000원"))
    }

    @Test fun changingAPaymentWhileConfirmingDoesNotApplyAnySplit() {
        selectFromMenu(rows.first().storeName)
        click(R.string.bulk_select_all)
        click(R.string.split_bill_title)
        compose.onNodeWithTag("split_apply").performClick()
        val changed = rows.last().copy(amount = 12_000)
        runBlocking { database.expenseDao().update(changed) }
        compose.onNodeWithTag("split_confirm").performClick()
        waitForText(R.string.split_selection_changed)
        assertEquals(listOf(rows.first(), changed), runBlocking {
            database.expenseDao().getAllExpensesOnce().sortedBy { it.id }
        })
    }

    @Test fun liveChangesDiscardDraftPreserveIdsAndBlockSharingWhileLoading() {
        selectFromMenu(rows.first().storeName)
        compose.onNodeWithText(rows.last().storeName).performClick()
        click(R.string.split_bill_title)
        click(R.string.split_bill_preview)
        compose.runOnIdle { page = pageOf(rows.reversed()) }
        compose.onNodeWithTag("split_bill_preview").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(1L, 2L), selection.expenses.keys.toList()) }

        click(R.string.split_bill_edit_amounts)
        compose.onNodeWithTag("split_bill_amount_2").performTextReplacement("100")
        val smaller = rows.last().copy(amount = 40_000)
        runBlocking { database.expenseDao().update(smaller) }
        compose.runOnIdle { page = pageOf(listOf(rows.first(), smaller)) }
        compose.onNodeWithText(label(R.string.split_selection_changed)).assertIsDisplayed()
        compose.onNodeWithTag("split_bill_amount_2").assertDoesNotExist()
        compose.onNodeWithTag("split_bill_preview").assertDoesNotExist()
        click(R.string.split_bill_title)
        click(R.string.split_bill_preview)
        assertTrue(previewText().contains("테스트 카페 40,000원"))

        compose.runOnIdle { page = null }
        compose.onNodeWithText(label(R.string.split_bill_title)).assertIsNotEnabled()
        compose.onNodeWithText(context.getString(R.string.split_selection_loading, 2)).assertIsDisplayed()
        compose.runOnIdle { page = pageOf(listOf(smaller)) }
        compose.onNodeWithText(context.getString(R.string.split_selection_summary, 1, "40,000")).assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(2L), selection.expenses.keys.toList()) }
    }

    @Test fun sheetShowsCurrentValuesAndClosingItKeepsSelectionWithoutApplyingChanges() {
        selectFromMenu(rows.first().storeName)
        click(R.string.bulk_select_all)
        click(R.string.bulk_actions)
        compose.onNodeWithContentDescription(label(R.string.bulk_fixed_off)).assertIsSelected().assertIsNotEnabled()
        compose.onNodeWithContentDescription(label(R.string.bulk_stats_in)).assertIsSelected().assertIsNotEnabled()
        compose.onNodeWithContentDescription(label(R.string.bulk_stats_out)).assertIsNotSelected().assertIsEnabled()
        compose.onNodeWithContentDescription(label(R.string.common_close)).performClick()
        compose.onNodeWithText(label(R.string.bulk_category)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.split_selection_summary, 2, "140,000")).assertIsDisplayed()
        click(R.string.bulk_actions)
        compose.onNodeWithContentDescription(label(R.string.bulk_stats_out)).performClick()
        compose.onNodeWithText(context.getString(R.string.bulk_confirm_apply, 2)).assertIsDisplayed()
        compose.onNode(hasText(label(R.string.common_cancel)) and hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle { assertEquals(2, selection.rows.size) }
        assertEquals(rows, runBlocking { database.expenseDao().getAllExpensesOnce().sortedBy { it.id } })
    }

    @Test fun mixedSelectionDoesNotCopyFirstValueAndRequiresConfirmationToChangeStatistics() {
        val second = rows.last().copy(
            isFixed = true, isExcludedFromStats = true, category = Category.CAFE_SNACK.displayName
        )
        runBlocking { database.expenseDao().update(second) }
        val original = listOf(rows.first(), second)
        compose.runOnIdle { page = pageOf(original) }
        selectFromMenu(rows.first().storeName)
        click(R.string.bulk_select_all)
        click(R.string.bulk_actions)
        compose.onAllNodesWithText(label(R.string.bulk_mixed)).assertCountEquals(3)
        listOf(R.string.bulk_fixed_on, R.string.bulk_fixed_off, R.string.bulk_stats_in, R.string.bulk_stats_out)
            .forEach { compose.onNodeWithContentDescription(label(it)).assertIsNotSelected().assertIsEnabled() }
        compose.onNodeWithContentDescription(label(R.string.bulk_stats_in)).performClick()
        compose.onNodeWithText(context.getString(R.string.bulk_confirm_apply, 2)).assertIsDisplayed()
        fun persisted() = runBlocking { database.expenseDao().getAllExpensesOnce().sortedBy { it.id } }
        assertEquals(original, persisted())
        click(R.string.common_apply)
        compose.waitUntil(10_000) { !selection.isActive }
        assertEquals(listOf(rows.first(), second.copy(isExcludedFromStats = false)), persisted())
    }

    @Test fun confirmationExpiresWhenSearchHidesOnePaymentBeforeBulkModification() {
        selectFromMenu(rows.first().storeName)
        click(R.string.bulk_clear_all)
        compose.onNodeWithText(label(R.string.split_bill_title)).assertIsNotEnabled()
        compose.onNodeWithText(label(R.string.bulk_actions)).assertIsNotEnabled()
        click(R.string.bulk_select_all)
        click(R.string.bulk_actions)
        compose.onNodeWithContentDescription(label(R.string.bulk_fixed_on)).performClick()
        compose.onNodeWithText(context.getString(R.string.bulk_confirm_apply, 2)).assertIsDisplayed()
        compose.runOnIdle { page = pageOf(listOf(rows.last())) }
        waitForText(R.string.split_selection_changed)
        compose.onNodeWithText(label(R.string.common_apply)).assertDoesNotExist()
        assertEquals(rows, runBlocking { database.expenseDao().getAllExpensesOnce().sortedBy { it.id } })

        click(R.string.bulk_actions)
        compose.onNodeWithContentDescription(label(R.string.bulk_fixed_on)).performClick()
        click(R.string.common_apply)
        compose.waitUntil(10_000) { runBlocking { database.expenseDao().getExpenseById(rows.last().id)?.isFixed == true } }
        assertEquals(rows.first(), runBlocking { database.expenseDao().getExpenseById(rows.first().id) })
    }

    @Test fun delayedShareAfterDeletionCannotLaunchAnyIntent() {
        selectFromMenu(rows.first().storeName)
        click(R.string.split_bill_title)
        click(R.string.split_bill_preview)
        val attempts = AtomicInteger(0)
        val monitor = recordAndBlockAllShares(attempts)
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        try {
            compose.runOnIdle { beforeRead = { started.complete(Unit); resume.await() } }
            click(R.string.split_bill_share_kakao)
            compose.waitUntil(10_000) { started.isCompleted }
            // A one-shot search still has the old visible row while the real ledger no longer does.
            runBlocking { database.expenseDao().deleteById(rows.first().id) }
            resume.complete(Unit)
            waitForText(R.string.split_selection_changed)
            compose.onNodeWithTag("split_bill_preview").assertDoesNotExist()
            compose.onNodeWithText(label(R.string.split_bill_title)).assertIsNotEnabled()
            assertEquals(0, attempts.get())
        } finally {
            resume.complete(Unit)
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test fun validCheckThatFinishesAfterActivityPausesCannotLaunchOrReplayShare() {
        selectFromMenu(rows.first().storeName)
        click(R.string.split_bill_title)
        click(R.string.split_bill_preview)
        val attempts = AtomicInteger(0)
        val monitor = recordAndBlockAllShares(attempts)
        val started = CompletableDeferred<Unit>()
        val resumeRead = CompletableDeferred<Unit>()
        val checked = CompletableDeferred<Boolean>()
        try {
            compose.runOnIdle {
                beforeRead = { started.complete(Unit); resumeRead.await() }
                afterRead = { checked.complete(it) }
            }
            click(R.string.split_bill_share_kakao)
            compose.waitUntil(10_000) { started.isCompleted }
            compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
            resumeRead.complete(Unit)
            assertTrue(runBlocking { withTimeout(10_000) { checked.await() } })
            instrumentation.waitForIdleSync()
            assertEquals(0, attempts.get())
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            compose.onNodeWithTag("split_bill_preview").assertIsDisplayed()
            assertEquals(0, attempts.get())
        } finally {
            resumeRead.complete(Unit)
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun recordAndBlockAllShares(attempts: AtomicInteger): Instrumentation.ActivityMonitor {
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_CHOOSER) {
                    attempts.incrementAndGet()
                    return Instrumentation.ActivityResult(0, null)
                }
                return null
            }
        }
        instrumentation.addMonitor(monitor)
        return monitor
    }

    private fun pageOf(rows: List<ExpenseEntity>) = HistoryPageData(
        isLoading = false, expenses = rows,
        transactionListItems = listOf(TransactionListItem.Header("테스트", rows.sumOf { it.spendingAmount })) +
            rows.map { TransactionListItem.ExpenseItem(it) }
    )

    private fun waitForText(id: Int) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label(id)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun previewText(): String = compose.onNodeWithTag("split_bill_message").assertIsDisplayed()
        .fetchSemanticsNode().config[SemanticsProperties.Text].single().text

    private fun selectFromMenu(merchant: String) {
        compose.onNodeWithText(merchant).performTouchInput { longClick() }
        val label = label(R.string.split_selection_action)
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(label) and hasAnyAncestor(isDialog())).performClick()
    }

    private fun shareAndDismissChooser(expectedMessage: String) {
        val chooserIntent = AtomicReference<Intent?>()
        // Simulate an unavailable KakaoTalk target and observe the real Android chooser launch.
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action == Intent.ACTION_SEND && intent.`package` == "com.kakao.talk") {
                    throw ActivityNotFoundException("Synthetic KakaoTalk-unavailable fixture")
                }
                if (intent.action == Intent.ACTION_CHOOSER) chooserIntent.set(Intent(intent))
                return null
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            click(R.string.split_bill_share_kakao)
            waitForText(R.string.split_bill_kakao_unavailable)
            compose.onNodeWithText(label(R.string.split_bill_kakao_unavailable)).assertIsDisplayed()
            click(R.string.split_bill_other_app)
            compose.waitUntil(10_000) { chooserIntent.get() != null }
            val chooser = requireNotNull(chooserIntent.get())
            @Suppress("DEPRECATION") val target = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
            assertEquals(Intent.ACTION_SEND, target.action)
            assertEquals("text/plain", target.type)
            assertEquals(expectedMessage, target.getStringExtra(Intent.EXTRA_TEXT))
            assertEquals(setOf(Intent.EXTRA_TEXT), target.extras?.keySet())
            val resolver = chooser.resolveActivity(context.packageManager)?.packageName
            val deadline = SystemClock.elapsedRealtime() + 10_000
            var visible = false
            while (!visible && SystemClock.elapsedRealtime() < deadline) {
                val active = instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString()
                visible = active != null && (active == resolver || active == "android" || active.endsWith(".intentresolver"))
                if (!visible) SystemClock.sleep(100)
            }
            assertTrue("Android share sheet did not become visible", visible)
            assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
            compose.onNodeWithTag("split_bill_preview").assertIsDisplayed()
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun click(id: Int) = compose.onNodeWithText(label(id)).performClick()
    private fun label(id: Int) = context.getString(id)

    private fun payment(id: Long, merchant: String, amount: Int) = ExpenseEntity(
        id = id, amount = amount, storeName = merchant, category = Category.FOOD.displayName,
        cardName = "PRIVATE card", dateTime = id, originalSms = "PRIVATE body",
        smsId = "synthetic-$id", senderAddress = "PRIVATE sender"
    )
}

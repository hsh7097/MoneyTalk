package com.sanha.moneytalk.feature.spendingalert

import android.app.Activity
import android.app.ActivityManager
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.widget.TextView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.sanha.moneytalk.MainActivity
import com.sanha.moneytalk.MoneyTalkApplication
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.notification.NotificationTestDependencies
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditActivity
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditArgs
import com.sanha.moneytalk.feature.transactionlist.ui.TransactionDetailListActivity
import com.sanha.moneytalk.feature.transactionlist.ui.TransactionDetailListItem
import com.sanha.moneytalk.feature.transactionlist.ui.TransactionDetailListViewModel
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Run on a disposable, unlocked emulator with SYSTEM_ALERT_WINDOW granted to the target. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class SpendingAlertNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val tasks get() = context.getSystemService(ActivityManager::class.java).appTasks
    private val dependencies by lazy {
        EntryPointAccessors.fromApplication(context, NotificationTestDependencies::class.java)
    }
    private val dao get() = dependencies.database().expenseDao()
    private val alerts get() = dependencies.settings().spendingAlerts
    private val controller get() = (context.applicationContext as MoneyTalkApplication).spendingAlerts
    private val inserted = mutableListOf<Long>()
    private var original: SpendingAlertOptions? = null

    @Before fun prepare() = runBlocking<Unit> {
        check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone")) {
            "Navigation fixtures require a disposable emulator"
        }
        check(Settings.canDrawOverlays(context)) { "Grant SYSTEM_ALERT_WINDOW to the target on the emulator" }
        original = alerts.read()
        dependencies.settings().apply {
            setOnboardingCompleted(alertsIntroduced = true)
            listOf("home", "history", "settings", "transaction_edit").forEach { setScreenOnboardingSeen(it) }
        }
        alerts.save(SpendingAlertOptions(enabled = true, animated = false))
        tasks.forEach { it.finishAndRemoveTask() }
        await("old tasks removed") { tasks.none { it.taskInfo.numActivities > 0 } }
    }

    @After fun cleanUp() {
        val previous = original ?: return
        instrumentation.runOnMainSync { controller.window.dismiss() }
        tasks.forEach { it.finishAndRemoveTask() }
        runBlocking {
            alerts.remove(inserted.toSet())
            alerts.save(previous)
            inserted.forEach { dao.deleteById(it) }
        }
    }

    @Test fun coldPopupOpensItsExpenseAndSystemBackShowsOneHome() {
        val id = expense("Cold popup")
        val popupTask = openPopup(id)
        val detailTask = editing(id).taskId
        assertNotEquals(popupTask, detailTask)
        back()
        assertHome(detailTask)
    }

    @Test fun popupExpenseSplitsOnlyTheChosenAmountAndReturnsThroughDetailToHome() {
        val id = expense("Partial split QA", 80_000)
        val original = runBlocking { dao.getExpenseById(id) }
        openPopup(id)
        val detail = editing(id)
        val taskId = detail.taskId
        fun waitForTag(tag: String) = compose.waitUntil(60_000) {
            compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        waitForTag("detail_split_bill")
        compose.onNodeWithTag("detail_split_bill").performScrollTo().performClick()
        waitForTag("split_bill_editor")
        compose.onNodeWithText(context.getString(R.string.split_bill_preview)).performClick()
        waitForTag("split_bill_message")
        compose.onNodeWithText(context.getString(R.string.split_bill_edit_amounts)).performClick()
        compose.onNodeWithTag("split_bill_amount_$id").performTextReplacement("30000")
        // 금액 창을 닫기 전에 IME를 내려 편집 화면의 뒤로 가기를 키보드가 가로채지 않게 한다.
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText(context.getString(R.string.common_apply)).performClick()
        val message = compose.onNodeWithTag("split_bill_message").fetchSemanticsNode()
            .config[SemanticsProperties.Text].single().text
        assertTrue(message.contains("Partial split QA"))
        assertTrue(message.contains("정산 대상 합계 30,000원 / 정산 내 몫 15,000원"))
        compose.onNodeWithContentDescription(context.getString(R.string.action_back)).performClick()
        waitForTag("split_bill_editor")
        back()
        waitForTag("detail_split_bill")
        assertSame(detail, editing(id))
        assertEquals(original, runBlocking { dao.getExpenseById(id) })
        back()
        assertHome(taskId)
    }

    @Test fun foregroundHistoryPopupResetsTheTabAndCloseReturnsToSameHome() {
        val id = expense("Foreground popup")
        val main = openTab(R.string.nav_history)
        openPopup(id)
        assertEquals(main.taskId, editing(id).taskId)
        compose.onNodeWithContentDescription(context.getString(R.string.common_close)).performClick()
        assertHome(main.taskId, main)
    }

    @Test fun backgroundDetailAndRepeatedPopupLeaveOnlyLatestDetailAboveOriginalHome() {
        val oldId = expense("Previous detail")
        val newId = expense("Repeated popup")
        val main = openTab(R.string.nav_history)
        openHistoryRow("Previous detail")
        val old = editing(oldId)
        instrumentation.runOnMainSync { assertTrue(old.moveTaskToBack(true)) }
        await("previous detail stopped in background") { old in activities(Stage.STOPPED) }
        repeat(2) {
            openPopup(newId)
            val detail = editing(newId)
            assertEquals(main.taskId, detail.taskId)
            await("only latest detail above home") {
                tasks.any { it.taskInfo.taskId == main.taskId && it.taskInfo.numActivities == 2 }
            }
        }
        back()
        assertHome(main.taskId, main)
    }

    @Test fun replayingTheSamePopupIntentDoesNotReopenTheExpense() {
        val id = expense("Redelivered popup")
        val request = AtomicReference<Intent>()
        val detailLaunches = AtomicInteger()
        val observer = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                when (intent.component?.className) {
                    MainActivity::class.java.name -> request.compareAndSet(null, Intent(intent))
                    TransactionEditActivity::class.java.name -> detailLaunches.incrementAndGet()
                }
                return null
            }
        }
        instrumentation.addMonitor(observer)
        try {
            openPopup(id)
            val taskId = editing(id).taskId
            back()
            assertHome(taskId)
            val main = resumed<MainActivity>()
            val consumed = main.intent
            context.startActivity(requireNotNull(request.get()))
            // Main replaces the consumed intent even when it recognizes a previously handled request.
            await("duplicate intent delivered to the original home") {
                var delivered = false
                instrumentation.runOnMainSync { delivered = main.intent !== consumed }
                delivered
            }
            assertHome(taskId, main)
            assertEquals(1, detailLaunches.get())
        } finally {
            instrumentation.removeMonitor(observer)
        }
    }

    @Test fun groupedPopupKeepsBothIdsAndReturnsToHome() {
        val ids = listOf(expense("Group one"), expense("Group two"))
        openPopup(*ids.toLongArray())
        val list = resumed<TransactionDetailListActivity>()
        assertEquals(ids.toSet(), list.intent.getLongArrayExtra(TransactionDetailListActivity.EXTRA_SPENDING_IDS)?.toSet())
        val listTask = list.taskId
        back()
        assertHome(listTask)
    }

    @Test fun monthlyHistoryFromSettingsKeepsMerchantScopeAndReturnsToOriginalHome() {
        val merchant = "QA Clinic"
        val earlier = expense(merchant, 4000)
        expense("Other QA clinic", 9000)
        val purchase = expense(merchant, 30000)
        runBlocking {
            alerts.save(alerts.read().copy(basis = SpendingBasis.MERCHANT, minimumAmount = 10000))
        }
        val main = openTab(R.string.nav_settings)
        val popup = showPopup(purchase)
        instrumentation.runOnMainSync {
            assertTrue(popup.findViewById<TextView>(R.id.tv_spending_total).text.contains("34,000"))
            val history = popup.findViewById<TextView>(R.id.btn_spending_history)
            assertTrue(history.isShown)
            assertTrue(history.performClick())
        }
        val screen = resumed<TransactionDetailListActivity>()
        assertEquals(main.taskId, screen.taskId)
        lateinit var model: TransactionDetailListViewModel
        instrumentation.runOnMainSync { model = ViewModelProvider(screen)[TransactionDetailListViewModel::class.java] }
        await("monthly list populated") { !model.uiState.value.isLoading }
        val state = model.uiState.value
        assertEquals(merchant, state.spendingGroup)
        val rows = state.items.filterIsInstance<TransactionDetailListItem.Expense>().map { it.expense }
        assertEquals(listOf(purchase, earlier), rows.map { it.id })
        assertEquals(34000, rows.sumOf { it.amount })
        await("monthly popup acknowledged") { runBlocking { purchase !in alerts.waitingIds() } }
        back()
        assertHome(main.taskId, main)
        instrumentation.runOnMainSync { assertTrue(!controller.window.isShowing()) }
    }

    @Test fun ordinaryHistoryExpenseStillReturnsToHistory() {
        val id = expense("History expense")
        val main = openTab(R.string.nav_history)
        openHistoryRow("History expense")
        editing(id)
        back()
        assertSame(main, resumed<MainActivity>())
        assertTab(R.string.nav_history)
    }

    private fun expense(merchant: String, amount: Int = 8100) = runBlocking {
        dao.insert(ExpenseEntity(
            amount = amount, storeName = merchant, category = "식비", cardName = "테스트카드",
            dateTime = System.currentTimeMillis(), originalSms = "", smsId = "qa_popup_${System.nanoTime()}"
        )).also { inserted += it }
    }

    private fun openTab(tab: Int): MainActivity {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val main = resumed<MainActivity>()
        assertTab(R.string.nav_home)
        compose.onNodeWithText(context.getString(tab)).performClick()
        assertTab(tab)
        return main
    }

    private fun openHistoryRow(merchant: String) {
        compose.waitUntil(60_000) {
            compose.onAllNodes(hasText(merchant)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(merchant).performClick()
    }

    private fun showPopup(vararg ids: Long): SpendingAlertActivity {
        runBlocking { ids.forEach { alerts.queue(it) } }
        controller.restorePending()
        return resumed<SpendingAlertActivity>()
    }

    private fun openPopup(vararg ids: Long): Int {
        val popup = showPopup(*ids)
        val taskId = popup.taskId
        instrumentation.runOnMainSync {
            val open = popup.findViewById<TextView>(R.id.btn_spending_secondary)
            assertTrue(open.isShown)
            assertEquals(context.getString(R.string.spending_alert_open), open.text.toString())
            assertTrue(open.performClick())
        }
        await("popup acknowledged") { runBlocking { alerts.waitingIds().intersect(ids.toSet()).isEmpty() } }
        return taskId
    }

    private fun editing(id: Long): TransactionEditActivity {
        val detail = resumed<TransactionEditActivity>()
        assertEquals(id, detail.intent.getLongExtra(TransactionEditArgs.EXPENSE_ID, -1L))
        return detail
    }

    private fun back() = instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

    private fun assertHome(taskId: Int, existing: MainActivity? = null) {
        val main = resumed<MainActivity>()
        assertEquals(taskId, main.taskId)
        if (existing != null) assertSame(existing, main)
        assertTab(R.string.nav_home)
        val mainTasks = tasks.map { it.taskInfo }.filter { it.baseActivity?.className == MainActivity::class.java.name }
        assertEquals(listOf(taskId), mainTasks.map { it.taskId })
        assertEquals(1, mainTasks.single().numActivities)
    }

    private fun assertTab(label: Int) {
        val selected = hasText(context.getString(label)) and isSelected()
        compose.waitUntil(60_000) {
            compose.onAllNodes(selected).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
        }
    }

    private fun activities(stage: Stage): List<Activity> {
        var current = emptyList<Activity>()
        instrumentation.runOnMainSync {
            current = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage).toList()
        }
        return current
    }

    private inline fun <reified T : Activity> resumed(): T {
        var current: T? = null
        await("resumed ${T::class.java.simpleName}") {
            current = activities(Stage.RESUMED).filterIsInstance<T>().singleOrNull()
            current != null
        }
        return requireNotNull(current)
    }

    private fun await(state: String, ready: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + 60_000
        while (SystemClock.elapsedRealtime() < until) {
            if (ready()) return
            // Activity transitions triggered by a Compose effect need frames on the test clock.
            compose.mainClock.advanceTimeByFrame()
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out waiting for $state")
    }
}

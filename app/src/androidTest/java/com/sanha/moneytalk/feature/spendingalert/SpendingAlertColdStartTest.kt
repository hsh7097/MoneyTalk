package com.sanha.moneytalk.feature.spendingalert

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.view.KeyEvent
import android.widget.TextView
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.sanha.moneytalk.MainActivity
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.notification.NotificationTestDependencies
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditActivity
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditArgs
import com.sanha.moneytalk.feature.transactionedit.ui.TransactionEditViewModel
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * On a disposable, unlocked AVD, run this class with `-e coldAlertQaPhase prepare`. Force-stop the
 * target and confirm its PID is gone before a second instrumentation run with `-e coldAlertQaPhase verify`.
 * Keep app data across both runs. Only the production Application starts the popup in phase two.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class SpendingAlertColdStartTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val context get() = runner.targetContext
    private val fixture by lazy { context.getSharedPreferences("qa_cold_alert_fixture", Context.MODE_PRIVATE) }
    private val dependencies by lazy { EntryPointAccessors.fromApplication(context, NotificationTestDependencies::class.java) }
    private val alerts get() = dependencies.settings().spendingAlerts
    private val expenses get() = dependencies.database().expenseDao()
    private val tasks get() = context.getSystemService(ActivityManager::class.java).appTasks

    @Test fun restoredPaymentOpensItsDetailAndReturnsToHome() = runBlocking<Unit> {
        val phase = InstrumentationRegistry.getArguments().getString("coldAlertQaPhase")
        assumeTrue(phase in setOf("prepare", "verify"))
        check(Build.HARDWARE in setOf("ranchu", "goldfish")) { "Use a disposable emulator" }
        if (phase == "prepare") prepare() else verify()
    }

    private suspend fun prepare() {
        check(Settings.canDrawOverlays(context)) { "Grant overlay access before preparing" }
        check(!fixture.contains("token")) { "Finish the previous verify run first" }
        check(alerts.waitingIds().isEmpty()) { "Start with an empty synthetic popup queue" }
        check(tasks.none { it.taskInfo.numActivities > 0 }) { "Force-stop the target before preparing" }

        val options = alerts.read()
        val token = UUID.randomUUID().toString()
        val id = expenses.insert(ExpenseEntity(
            category = "식비", storeName = merchant(token), amount = 6831, cardName = "테스트카드",
            dateTime = System.currentTimeMillis(), smsId = "qa_cold_$token", originalSms = ""
        ))
        val persisted = fixture.edit()
            .putString("token", token).putInt("pid", Process.myPid()).putLong("expenseId", id)
            .putBoolean("enabled", options.enabled).putString("basis", options.basis.name)
            .putStringSet("categories", options.categories).putInt("minimum", options.minimumAmount)
            .commit()
        if (!persisted) {
            expenses.deleteById(id)
            error("Cold-start fixture could not be persisted")
        }
        try {
            alerts.save(options.copy(enabled = true, basis = SpendingBasis.CATEGORY, categories = setOf("식비"), minimumAmount = 0))
            alerts.queue(id)
            assertEquals(setOf(id), alerts.waitingIds())
            report("prepared_pid=${Process.myPid()} fixture_id=$id")
        } catch (failure: Throwable) {
            clean(id, token)
            throw failure
        }
    }

    private suspend fun verify() {
        val token = requireNotNull(fixture.getString("token", null)) { "Run prepare first, preserving app data" }
        val id = fixture.getLong("expenseId", -1L)
        val ownedTasks = mutableSetOf<Int>()
        try {
            assertNotEquals("Verification must run in a new process", fixture.getInt("pid", -1), Process.myPid())
            assertEquals("qa_cold_$token", expenses.getExpenseById(id)?.smsId)
            val popup = resumed<SpendingAlertActivity>()
            val popupTask = popup.taskId
            ownedTasks += popupTask
            assertTrue("Home must start cold", tasks.none { it.taskInfo.baseActivity?.className == MainActivity::class.java.name })
            runner.runOnMainSync {
                assertEquals(
                    popup.getString(R.string.spending_alert_payment_at, merchant(token)),
                    popup.findViewById<TextView>(R.id.tv_spending_store).text.toString()
                )
                val open = popup.findViewById<TextView>(R.id.btn_spending_secondary)
                assertTrue(open.isShown)
                assertTrue(open.performClick())
            }
            val detail = resumed<TransactionEditActivity>()
            val detailTask = detail.taskId
            ownedTasks += detailTask
            assertNotEquals(popupTask, detailTask)
            assertEquals(id, detail.intent.getLongExtra(TransactionEditArgs.EXPENSE_ID, -1L))
            lateinit var viewModel: TransactionEditViewModel
            runner.runOnMainSync { viewModel = ViewModelProvider(detail)[TransactionEditViewModel::class.java] }
            compose.waitUntil(60_000) { !viewModel.uiState.value.isLoading && viewModel.uiState.value.storeName == merchant(token) }
            runner.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

            val main = resumed<MainActivity>()
            assertEquals(detailTask, main.taskId)
            val home = hasText(context.getString(R.string.nav_home)) and isSelected()
            compose.waitUntil(60_000) {
                compose.onAllNodes(home).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
            }
            val stack = tasks.map { it.taskInfo }.filter { it.numActivities > 0 }
            assertEquals(listOf(main.taskId), stack.map { it.taskId })
            assertEquals(MainActivity::class.java.name, stack.single().baseActivity?.className)
            assertEquals(1, stack.single().numActivities)
            withTimeout(5_000) { while (id in alerts.waitingIds()) delay(50) }
            report("prepared_pid=${fixture.getInt("pid", -1)} verified_pid=${Process.myPid()} " +
                "fixture_id=$id popup_task=$popupTask detail_and_home_task=$detailTask")
        } finally {
            tasks.filter { it.taskInfo.taskId in ownedTasks }.forEach { it.finishAndRemoveTask() }
            clean(id, token)
        }
    }

    private suspend fun clean(id: Long, token: String) {
        alerts.remove(setOf(id))
        alerts.save(alerts.read().copy(
            enabled = fixture.getBoolean("enabled", false),
            basis = SpendingBasis.valueOf(requireNotNull(fixture.getString("basis", null))),
            categories = fixture.getStringSet("categories", emptySet()).orEmpty(),
            minimumAmount = fixture.getInt("minimum", 0)
        ))
        if (expenses.getExpenseById(id)?.smsId == "qa_cold_$token") expenses.deleteById(id)
        check(fixture.edit().clear().commit())
    }

    private inline fun <reified T : Activity> resumed(): T {
        var result: T? = null
        compose.waitUntil(60_000) {
            runner.runOnMainSync {
                result = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<T>().singleOrNull()
            }
            result != null
        }
        return requireNotNull(result)
    }

    private fun report(status: String) = runner.sendStatus(0, Bundle().apply { putString("stream", status) })

    private fun merchant(token: String) = "합성콜드결제-${token.take(8)}"
}
